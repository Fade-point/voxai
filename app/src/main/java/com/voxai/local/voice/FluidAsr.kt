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

    /** Open the microphone and load [files] if the path set changed. False when audio or the models fail. */
    fun start(files: FluidFiles, listener: SpeechController.Listener): Boolean {
        if (!ensure(files)) return false
        if (running) return true
        val min = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (min <= 0) return false
        val audio = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                min * 2,
            )
        } catch (_: SecurityException) {
            return false
        }
        if (audio.state != AudioRecord.STATE_INITIALIZED) {
            audio.release()
            return false
        }
        record = audio
        running = true
        try {
            audio.startRecording()
        } catch (_: IllegalStateException) {
            running = false
            audio.release()
            record = null
            return false
        }
        thread = Thread({ pump(audio, listener) }, "vox-fluid").also { it.start() }
        return true
    }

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
            running = false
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
            val samples = FloatArray(count) { index -> shorts[index] / 32768f }
            try {
                localVad.acceptWaveform(samples)
                drain(localVad, localRecognizer, listener)
            } catch (_: RuntimeException) {
                SafeLog.code("fluid.audio")
                running = false
            }
        }
        try {
            localVad.flush()
            drain(localVad, localRecognizer, listener)
        } catch (_: RuntimeException) {
            SafeLog.code("fluid.flush")
        }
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
                        windowSize = 512,
                        maxSpeechDuration = 8f,
                    ),
                    sampleRate = SAMPLE_RATE,
                    numThreads = 1,
                    provider = "cpu",
                    debug = false,
                ),
            )
            loadedKey = key
            true
        } catch (_: Throwable) {
            SafeLog.code("fluid.load")
            releaseModels()
            false
        }
    }

    private fun releaseModels() {
        recognizer?.release()
        vad?.release()
        recognizer = null
        vad = null
        loadedKey = ""
    }

    companion object {
        private const val SAMPLE_RATE = 16000
    }
}
