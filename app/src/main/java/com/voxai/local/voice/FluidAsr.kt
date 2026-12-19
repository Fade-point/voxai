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
import com.voxai.local.core.voice.FluidAsrConfig
import com.voxai.local.core.voice.FluidFailureStage
import com.voxai.local.core.voice.FluidListenPhase
import com.voxai.local.util.SafeLog
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Offline Fluid Speech Pro capture.
 *
 * Models load off the main thread. Silero VAD segments 16 kHz mono PCM on the
 * capture thread. Decode runs on a dedicated single-thread worker so
 * `AudioRecord.read` never stalls during the 0.63B transducer.
 */
class FluidAsr(context: Context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: OfflineRecognizer? = null
    private var vad: Vad? = null
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    private var loader: Thread? = null
    private var decodeExec: ExecutorService? = null
    private val decodeQueue = ArrayBlockingQueue<FloatArray>(FluidAsrConfig.DECODE_QUEUE_LIMIT)
    private var loadedKey = ""
    private val loadGeneration = AtomicInteger(0)

    @Volatile
    private var running = false

    @Volatile
    private var loading = false

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    var vadSpeech: Boolean = false
        private set

    @Volatile
    var phase: FluidListenPhase = FluidListenPhase.IDLE
        private set

    val modelsReady: Boolean get() = recognizer != null && vad != null

    /**
     * Start Fluid capture. Model load runs off the main thread.
     * Returns false only when files are missing before load starts.
     */
    fun start(files: FluidFiles, listener: SpeechController.Listener): Boolean {
        val missing = missingFile(files)
        if (missing != null) {
            lastError = FluidFailureStage.notice(FluidFailureStage.LOAD, "MissingFile", missing)
            return false
        }
        if (running || loading) return true
        val generation = loadGeneration.incrementAndGet()
        loading = true
        setPhase(listener, FluidListenPhase.LOADING)
        loader = Thread({
            val loaded = ensure(files)
            if (generation != loadGeneration.get()) {
                loading = false
                return@Thread
            }
            loading = false
            if (!loaded) {
                main.post { listener.onFluidFailed(lastError) }
                return@Thread
            }
            main.post {
                if (generation != loadGeneration.get()) return@post
                if (!openMic(listener)) {
                    listener.onFluidFailed(lastError)
                }
            }
        }, "vox-fluid-load").also { it.start() }
        return true
    }

    /** Load models without opening the microphone. Used by Diagnostics self-test. */
    fun probe(files: FluidFiles): Boolean = ensure(files)

    /**
     * Stop the pump and release `AudioRecord`. Models stay loaded.
     * An in-flight load is cancelled so pause/stop cannot start the mic later.
     */
    fun pause() {
        loadGeneration.incrementAndGet()
        loading = false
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
        phase = FluidListenPhase.IDLE
        stopDecodeWorker()
        releaseAudio(audio)
        val loadThread = loader
        if (loadThread != null && Thread.currentThread() !== loadThread) loadThread.join(200)
        loader = null
    }

    /** [pause] plus release of the recognizer and VAD. */
    fun release() {
        pause()
        releaseModels()
    }

    private fun openMic(listener: SpeechController.Listener): Boolean {
        if (running) return true
        val min = AudioRecord.getMinBufferSize(
            FluidAsrConfig.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (min <= 0) {
            lastError = FluidFailureStage.notice(FluidFailureStage.AUDIO, "IllegalState", "buffer size $min")
            return false
        }
        val audio = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                FluidAsrConfig.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                min * 2,
            )
        } catch (error: SecurityException) {
            lastError = FluidFailureStage.notice(FluidFailureStage.AUDIO, error.javaClass.simpleName, error.message.orEmpty())
            return false
        } catch (error: RuntimeException) {
            lastError = FluidFailureStage.notice(FluidFailureStage.AUDIO, error.javaClass.simpleName, error.message.orEmpty())
            return false
        }
        if (audio.state != AudioRecord.STATE_INITIALIZED) {
            audio.release()
            lastError = FluidFailureStage.notice(
                FluidFailureStage.AUDIO,
                "IllegalState",
                "AudioRecord did not initialize. The microphone may already be held.",
            )
            return false
        }
        record = audio
        running = true
        try {
            audio.startRecording()
        } catch (error: IllegalStateException) {
            running = false
            releaseAudio(audio)
            record = null
            lastError = FluidFailureStage.notice(FluidFailureStage.AUDIO, error.javaClass.simpleName, error.message.orEmpty())
            return false
        }
        lastError = ""
        startDecodeWorker(listener)
        setPhase(listener, FluidListenPhase.LISTENING)
        thread = Thread({ pump(audio, listener) }, "vox-fluid").also { it.start() }
        return true
    }

    private fun pump(audio: AudioRecord, listener: SpeechController.Listener) {
        val shorts = ShortArray(1600)
        val localVad = vad
        if (localVad == null || recognizer == null) {
            failRuntime(listener, FluidFailureStage.LOAD, "IllegalState", "Fluid models were not loaded when capture started.")
            releaseAudio(audio)
            return
        }
        try {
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
                        val take = minOf(FluidAsrConfig.VAD_WINDOW, count - offset)
                        val samples = FloatArray(take) { index -> shorts[offset + index] / 32768f }
                        localVad.acceptWaveform(samples)
                        offset += take
                    }
                    val speaking = localVad.isSpeechDetected()
                    if (speaking != vadSpeech) {
                        vadSpeech = speaking
                        main.post { listener.onVadSpeech(speaking) }
                        if (speaking) setPhase(listener, FluidListenPhase.HEARING)
                    }
                    enqueueSegments(localVad, listener)
                } catch (error: Throwable) {
                    failRuntime(listener, FluidFailureStage.VAD, error.javaClass.simpleName, error.message.orEmpty())
                    return
                }
            }
            try {
                localVad.flush()
                enqueueSegments(localVad, listener)
            } catch (error: Throwable) {
                SafeLog.code("fluid.flush")
                lastError = FluidFailureStage.notice(FluidFailureStage.VAD, error.javaClass.simpleName, error.message.orEmpty())
            }
        } catch (error: Throwable) {
            failRuntime(listener, FluidFailureStage.AUDIO, error.javaClass.simpleName, error.message.orEmpty())
        } finally {
            running = false
            try {
                audio.stop()
            } catch (_: Throwable) {
                // Already stopped.
            }
            releaseAudio(audio)
            if (record === audio) record = null
        }
    }

    private fun enqueueSegments(vad: Vad, listener: SpeechController.Listener) {
        while (!vad.empty()) {
            val segment = vad.front()
            vad.pop()
            if (segment.samples.size < 160) continue
            val copy = segment.samples.copyOf()
            if (!decodeQueue.offer(copy)) {
                decodeQueue.poll()
                decodeQueue.offer(copy)
            }
            setPhase(listener, FluidListenPhase.TRANSCRIBING)
        }
    }

    private fun startDecodeWorker(listener: SpeechController.Listener) {
        stopDecodeWorker()
        decodeQueue.clear()
        decodeExec = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "vox-fluid-decode")
        }.also { exec ->
            exec.execute {
                while (running || decodeQueue.isNotEmpty()) {
                    val samples = try {
                        decodeQueue.poll(50, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        break
                    } ?: continue
                    val localRecognizer = recognizer ?: break
                    try {
                        val text = transcribe(localRecognizer, samples)
                        if (text.isEmpty()) {
                            val notice = FluidFailureStage.emptyDecodeNotice()
                            lastError = notice
                            main.post { listener.onEngineNotice(notice) }
                        } else {
                            main.post { listener.onFinal(text) }
                        }
                        if (running && !vadSpeech) setPhase(listener, FluidListenPhase.LISTENING)
                    } catch (error: Throwable) {
                        failRuntime(listener, FluidFailureStage.DECODE, error.javaClass.simpleName, error.message.orEmpty())
                        break
                    }
                }
            }
        }
    }

    private fun stopDecodeWorker() {
        val exec = decodeExec ?: return
        decodeExec = null
        exec.shutdownNow()
        try {
            exec.awaitTermination(800, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        decodeQueue.clear()
    }

    private fun failRuntime(
        listener: SpeechController.Listener,
        stage: String,
        type: String,
        message: String,
    ) {
        lastError = FluidFailureStage.notice(stage, type, message)
        running = false
        SafeLog.code(stage)
        main.post {
            listener.onEngineNotice(lastError)
            listener.onFluidFailed(lastError)
        }
    }

    private fun transcribe(recognizer: OfflineRecognizer, samples: FloatArray): String {
        if (samples.size < 160) return ""
        val stream = recognizer.createStream()
        return try {
            stream.acceptWaveform(samples, FluidAsrConfig.SAMPLE_RATE)
            recognizer.decode(stream)
            recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    private fun ensure(files: FluidFiles): Boolean {
        val missing = missingFile(files)
        if (missing != null) {
            lastError = FluidFailureStage.notice(FluidFailureStage.LOAD, "MissingFile", missing)
            return false
        }
        val key = listOf(files.encoder, files.decoder, files.joiner, files.tokens).joinToString("|")
        if (recognizer != null && vad != null && key == loadedKey) return true
        releaseModels()
        return try {
            recognizer = OfflineRecognizer(
                assetManager = null,
                config = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(
                        sampleRate = FluidAsrConfig.SAMPLE_RATE,
                        featureDim = FluidAsrConfig.FEATURE_DIM,
                    ),
                    modelConfig = OfflineModelConfig(
                        transducer = OfflineTransducerModelConfig(
                            encoder = files.encoder,
                            decoder = files.decoder,
                            joiner = files.joiner,
                        ),
                        tokens = files.tokens,
                        numThreads = FluidAsrConfig.NUM_THREADS,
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
                        windowSize = FluidAsrConfig.VAD_WINDOW,
                        maxSpeechDuration = 8f,
                    ),
                    sampleRate = FluidAsrConfig.SAMPLE_RATE,
                    numThreads = 1,
                    provider = "cpu",
                    debug = false,
                ),
            )
            loadedKey = key
            lastError = ""
            true
        } catch (error: Throwable) {
            lastError = FluidFailureStage.notice(FluidFailureStage.LOAD, error.javaClass.simpleName, error.message.orEmpty())
            SafeLog.code(FluidFailureStage.LOAD)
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

    private fun releaseAudio(audio: AudioRecord?) {
        if (audio == null) return
        try {
            audio.release()
        } catch (_: Throwable) {
            // Already released.
        }
    }

    private fun setPhase(listener: SpeechController.Listener, next: FluidListenPhase) {
        phase = next
        main.post { listener.onSttPhase(next.label) }
    }
}
