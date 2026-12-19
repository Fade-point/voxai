package com.voxai.local.voice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.voxai.local.util.SafeLog
import java.io.File

/**
 * Offline Fluid Speech Pro capture.
 *
 * Silero VAD (`silero_vad.onnx` in assets) segments 16 kHz mono PCM.
 * A NeMo transducer (`nemo_transducer`, greedy, CPU, two threads) transcribes
 * each segment. Callbacks are posted to the main looper. The pump thread is `vox-fluid`.
 */
class FluidAsr(context: Context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: OfflineRecognizer? = null
    private var vad: Vad? = null
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    private var loadedKey = ""

    @Volatile
    private var running = false

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    var vadSpeech: Boolean = false
        private set

    val modelsReady: Boolean get() = recognizer != null && vad != null

    /** Open the microphone and load [files] if the path set changed. False when audio or the models fail. */
    fun start(files: FluidFiles, listener: SpeechController.Listener): Boolean {
        if (!ensure(files)) return false
        if (running) return true
        val min = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (min <= 0) {
            lastError = "AudioRecord buffer size is invalid ($min)."
            return false
        }
        val audio = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                min * 2,
            )
        } catch (error: SecurityException) {
            lastError = "Microphone permission was denied for Fluid capture."
            return false
        } catch (error: RuntimeException) {
            lastError = "AudioRecord could not open: ${safeReason(error)}"
            return false
        }
        if (audio.state != AudioRecord.STATE_INITIALIZED) {
            audio.release()
            lastError = "AudioRecord did not initialize. The microphone may already be held."
            return false
        }
        record = audio
        running = true
        try {
            audio.startRecording()
        } catch (error: IllegalStateException) {
            running = false
            audio.release()
            record = null
            lastError = "AudioRecord start failed: ${safeReason(error)}"
            return false
        }
        lastError = ""
        thread = Thread({ pump(audio, listener) }, "vox-fluid").also { it.start() }
        return true
    }

    /** Load models without opening the microphone. Used by Diagnostics self-test. */
    fun probe(files: FluidFiles): Boolean = ensure(files)

    /**
     * Stop the pump and release `AudioRecord`. Models stay loaded.
     *
     * [AudioRecord.stop] runs before the join so a blocking `read` returns
     * and the OS can drop the microphone indicator.
     */
    fun pause() {
        running = false
        val audio = record
        if (audio != null) {
            try {
                audio.stop()
            } catch (_: IllegalStateException) {
                // Already stopped.
            }
        }
        val worker = thread
        if (worker != null && Thread.currentThread() !== worker) worker.join(800)
        thread = null
        record = null
        vadSpeech = false
        if (audio != null) {
            try {
                audio.release()
            } catch (_: RuntimeException) {
                // Already released.
            }
        }
    }

    /** [pause] plus release of the recognizer and VAD. */
    fun release() {
        pause()
        releaseModels()
    }

    private fun pump(audio: AudioRecord, listener: SpeechController.Listener) {
        val shorts = ShortArray(1600)
        val localVad = vad
        val localRecognizer = recognizer
        if (localVad == null || localRecognizer == null) {
            failRuntime(listener, "Fluid models were not loaded when capture started.")
            return
        }
        while (running) {
            val count = audio.read(shorts, 0, shorts.size)
            if (count <= 0) continue
            val frame = if (count == shorts.size) shorts else shorts.copyOf(count)
            val level = com.voxai.local.core.overlay.MicLevel.fromRms(
                com.voxai.local.core.voice.EnergyVad.rms(frame),
            )
            main.post { listener.onMicLevel(level) }
            try {
                var offset = 0
                while (offset < count) {
                    val take = minOf(VAD_WINDOW, count - offset)
                    val samples = FloatArray(take) { index -> shorts[offset + index] / 32768f }
                    localVad.acceptWaveform(samples)
                    offset += take
                }
                val speaking = localVad.isSpeechDetected()
                if (speaking != vadSpeech) {
                    vadSpeech = speaking
                    main.post { listener.onVadSpeech(speaking) }
                }
                drain(localVad, localRecognizer, listener)
            } catch (error: Throwable) {
                failRuntime(listener, "Fluid capture failed: ${safeReason(error)}")
                return
            }
        }
        try {
            localVad.flush()
            drain(localVad, localRecognizer, listener)
        } catch (error: Throwable) {
            SafeLog.code("fluid.flush")
            lastError = "Fluid flush failed: ${safeReason(error)}"
        }
    }

    private fun failRuntime(listener: SpeechController.Listener, reason: String) {
        lastError = reason
        running = false
        SafeLog.code("fluid.audio")
        main.post { listener.onFluidFailed(reason) }
    }

    private fun drain(vad: Vad, recognizer: OfflineRecognizer, listener: SpeechController.Listener) {
        while (!vad.empty()) {
            val segment = vad.front()
            vad.pop()
            val text = transcribe(recognizer, segment.samples)
            if (text.isNotEmpty()) main.post { listener.onFinal(text) }
        }
    }

    private fun transcribe(recognizer: OfflineRecognizer, samples: FloatArray): String {
        if (samples.size < 160) return ""
        val stream = recognizer.createStream()
        return try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            recognizer.decode(stream)
            recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    private fun ensure(files: FluidFiles): Boolean {
        val missing = missingFile(files)
        if (missing != null) {
            lastError = missing
            return false
        }
        val key = listOf(files.encoder, files.decoder, files.joiner, files.tokens).joinToString("|")
        if (recognizer != null && vad != null && key == loadedKey) return true
        releaseModels()
        return try {
            recognizer = OfflineRecognizer(
                assetManager = null,
                config = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                    modelConfig = OfflineModelConfig(
                        transducer = OfflineTransducerModelConfig(
                            encoder = files.encoder,
                            decoder = files.decoder,
                            joiner = files.joiner,
                        ),
                        tokens = files.tokens,
                        numThreads = 2,
                        debug = false,
                        provider = "cpu",
                        modelType = "nemo_transducer",
                    ),
                    decodingMethod = "greedy_search",
                ),
            )
            vad = Vad(
                assetManager = appContext.assets,
                config = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = "silero_vad.onnx",
                        threshold = 0.5f,
                        minSilenceDuration = 0.5f,
                        minSpeechDuration = 0.2f,
                        windowSize = VAD_WINDOW,
                        maxSpeechDuration = 8f,
                    ),
                    sampleRate = SAMPLE_RATE,
                    numThreads = 1,
                    provider = "cpu",
                    debug = false,
                ),
            )
            loadedKey = key
            lastError = ""
            true
        } catch (error: Throwable) {
            lastError = "Fluid Speech Pro failed to load: ${safeReason(error)}"
            SafeLog.code("fluid.load")
            releaseModels()
            false
        }
    }

    private fun missingFile(files: FluidFiles): String? {
        val slots = listOf(
            "encoder" to files.encoder,
            "decoder" to files.decoder,
            "joiner" to files.joiner,
            "tokens" to files.tokens,
        )
        for ((label, path) in slots) {
            val file = File(path)
            if (!file.isFile || file.length() <= 0L) return "Fluid $label file is missing."
        }
        val dir = File(files.encoder).parentFile
        val weights = listOf(
            "encoder-model.int8.onnx.data",
            "decoder.int8.onnx.data",
            "joiner.int8.onnx.data",
        )
        for (name in weights) {
            val file = File(dir, name)
            if (!file.isFile || file.length() <= 0L) return "Fluid weight file $name is missing."
        }
        return null
    }

    private fun releaseModels() {
        recognizer?.release()
        vad?.release()
        recognizer = null
        vad = null
        loadedKey = ""
    }

    private fun safeReason(error: Throwable): String {
        val type = error.javaClass.simpleName.ifBlank { "Error" }
        val message = error.message?.replace('\n', ' ')?.take(160).orEmpty()
        return if (message.isBlank()) type else "$type: $message"
    }

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val VAD_WINDOW = 512
    }
}
