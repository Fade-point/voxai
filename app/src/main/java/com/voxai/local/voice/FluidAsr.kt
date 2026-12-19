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
import com.voxai.local.core.voice.FluidModelLifecycle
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
 * Model load, decode, probe, and release are serialized. Native handles are
 * never freed while `ensure()` or `recognizer.decode()` is running. Teardown
 * waits off the main thread so Stop / reload cannot ANR.
 */
class FluidAsr(context: Context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val modelLock = Any()
    private val lifecycle = FluidModelLifecycle()
    private val lifecycleExec: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "vox-fluid-lifecycle")
    }
    private var recognizer: OfflineRecognizer? = null
    private var vad: Vad? = null
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    private var decodeExec: ExecutorService? = null
    private val decodeQueue = ArrayBlockingQueue<FloatArray>(FluidAsrConfig.DECODE_QUEUE_LIMIT)
    private var loadedKey = ""
    private val activeGeneration = AtomicInteger(0)

    @Volatile
    private var running = false

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    var vadSpeech: Boolean = false
        private set

    @Volatile
    var phase: FluidListenPhase = FluidListenPhase.IDLE
        private set

    val modelsReady: Boolean
        get() = synchronized(modelLock) { recognizer != null && vad != null }

    /**
     * Start Fluid capture. Model load runs on the lifecycle thread.
     * Returns false only when files are missing before load starts.
     */
    fun start(files: FluidFiles, listener: SpeechController.Listener): Boolean {
        val missing = missingFile(files)
        if (missing != null) {
            lastError = FluidFailureStage.notice(FluidFailureStage.LOAD, "MissingFile", missing)
            return false
        }
        val generation = synchronized(lifecycle) { lifecycle.beginStart() }
        activeGeneration.set(generation)
        setPhase(listener, generation, FluidListenPhase.LOADING)
        lifecycleExec.execute { loadAndOpen(files, listener, generation) }
        return true
    }

    /** Load models without opening the microphone. Used by Diagnostics self-test. */
    fun probe(files: FluidFiles): Boolean = ensure(files)

    /**
     * Stop the pump and release `AudioRecord`. Models stay loaded.
     * Returns immediately. Capture teardown runs on the lifecycle thread.
     */
    fun pause() {
        val generation = synchronized(lifecycle) { lifecycle.pause() }
        activeGeneration.set(generation)
        running = false
        stopAudioNow()
        lifecycleExec.execute { teardownCapture(releaseModels = false) }
    }

    /**
     * [pause] plus release of the recognizer and VAD.
     * Native free waits until load and decode finish, off the main thread.
     */
    fun release() {
        val generation = synchronized(lifecycle) { lifecycle.requestRelease() }
        activeGeneration.set(generation)
        running = false
        stopAudioNow()
        lifecycleExec.execute { teardownCapture(releaseModels = true) }
    }

    private fun loadAndOpen(files: FluidFiles, listener: SpeechController.Listener, generation: Int) {
        val loaded = ensure(files)
        val live = synchronized(lifecycle) {
            lifecycle.endEnsure(generation)
            lifecycle.loadLive(generation)
        }
        if (!live) return
        if (!loaded) {
            postIfLive(generation) { listener.onFluidFailed(lastError) }
            return
        }
        if (!openMic(listener, generation)) {
            postIfLive(generation) { listener.onFluidFailed(lastError) }
        }
    }

    private fun teardownCapture(releaseModels: Boolean) {
        running = false
        stopAudioNow()
        val worker = thread
        if (worker != null && Thread.currentThread() !== worker) {
            try {
                worker.join()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        thread = null
        record = null
        vadSpeech = false
        phase = FluidListenPhase.IDLE
        stopDecodeWorkerAndWait()
        if (releaseModels) releaseModels()
    }

    private fun openMic(listener: SpeechController.Listener, generation: Int): Boolean {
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
        startDecodeWorker(listener, generation)
        setPhase(listener, generation, FluidListenPhase.LISTENING)
        thread = Thread({ pump(audio, listener, generation) }, "vox-fluid").also { it.start() }
        return true
    }

    private fun pump(audio: AudioRecord, listener: SpeechController.Listener, generation: Int) {
        val shorts = ShortArray(1600)
        val localVad = synchronized(modelLock) { vad }
        val modelsPresent = synchronized(modelLock) { recognizer != null && vad != null }
        if (localVad == null || !modelsPresent) {
            failRuntime(listener, generation, FluidFailureStage.LOAD, "IllegalState", "Fluid models were not loaded when capture started.")
            releaseAudio(audio)
            return
        }
        try {
            while (running && generation == activeGeneration.get()) {
                val count = audio.read(shorts, 0, shorts.size)
                if (count <= 0) continue
                val frame = if (count == shorts.size) shorts else shorts.copyOf(count)
                val level = com.voxai.local.core.overlay.MicLevel.fromRms(
                    com.voxai.local.core.voice.EnergyVad.rms(frame),
                )
                postIfLive(generation) { listener.onMicLevel(level) }
                try {
                    synchronized(modelLock) {
                        val liveVad = vad ?: return@synchronized
                        var offset = 0
                        while (offset < count) {
                            val take = minOf(FluidAsrConfig.VAD_WINDOW, count - offset)
                            val samples = FloatArray(take) { index -> shorts[offset + index] / 32768f }
                            liveVad.acceptWaveform(samples)
                            offset += take
                        }
                        val speaking = liveVad.isSpeechDetected()
                        if (speaking != vadSpeech) {
                            vadSpeech = speaking
                            postIfLive(generation) { listener.onVadSpeech(speaking) }
                            if (speaking) setPhase(listener, generation, FluidListenPhase.HEARING)
                        }
                        enqueueSegments(liveVad, listener, generation)
                    }
                } catch (error: Throwable) {
                    failRuntime(listener, generation, FluidFailureStage.VAD, error.javaClass.simpleName, error.message.orEmpty())
                    return
                }
            }
            try {
                synchronized(modelLock) {
                    val liveVad = vad ?: return@synchronized
                    liveVad.flush()
                    enqueueSegments(liveVad, listener, generation)
                }
            } catch (error: Throwable) {
                SafeLog.code("fluid.flush")
                lastError = FluidFailureStage.notice(FluidFailureStage.VAD, error.javaClass.simpleName, error.message.orEmpty())
            }
        } catch (error: Throwable) {
            failRuntime(listener, generation, FluidFailureStage.AUDIO, error.javaClass.simpleName, error.message.orEmpty())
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

    private fun enqueueSegments(vad: Vad, listener: SpeechController.Listener, generation: Int) {
        while (!vad.empty()) {
            val segment = vad.front()
            vad.pop()
            if (segment.samples.size < 160) continue
            val copy = segment.samples.copyOf()
            if (!decodeQueue.offer(copy)) {
                decodeQueue.poll()
                decodeQueue.offer(copy)
            }
            setPhase(listener, generation, FluidListenPhase.TRANSCRIBING)
        }
    }

    private fun startDecodeWorker(listener: SpeechController.Listener, generation: Int) {
        stopDecodeWorkerAndWait()
        decodeQueue.clear()
        decodeExec = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "vox-fluid-decode")
        }.also { exec ->
            exec.execute {
                while (running || decodeQueue.isNotEmpty()) {
                    if (generation != activeGeneration.get()) break
                    val samples = try {
                        decodeQueue.poll(50, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        break
                    } ?: continue
                    try {
                        val text = transcribeLocked(samples) ?: break
                        if (text.isEmpty()) {
                            val notice = FluidFailureStage.emptyDecodeNotice()
                            lastError = notice
                            postIfLive(generation) { listener.onEngineNotice(notice) }
                        } else {
                            postIfLive(generation) { listener.onFinal(text) }
                        }
                        if (running && !vadSpeech) setPhase(listener, generation, FluidListenPhase.LISTENING)
                    } catch (error: Throwable) {
                        failRuntime(listener, generation, FluidFailureStage.DECODE, error.javaClass.simpleName, error.message.orEmpty())
                        break
                    }
                }
            }
        }
    }

    private fun stopDecodeWorkerAndWait() {
        val exec = decodeExec ?: return
        decodeExec = null
        exec.shutdownNow()
        try {
            exec.awaitTermination(30, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        decodeQueue.clear()
    }

    private fun failRuntime(
        listener: SpeechController.Listener,
        generation: Int,
        stage: String,
        type: String,
        message: String,
    ) {
        lastError = FluidFailureStage.notice(stage, type, message)
        running = false
        SafeLog.code(stage)
        postIfLive(generation) {
            listener.onEngineNotice(lastError)
            listener.onFluidFailed(lastError)
        }
    }

    private fun transcribeLocked(samples: FloatArray): String? {
        if (samples.size < 160) return ""
        synchronized(modelLock) {
            val live = synchronized(lifecycle) { lifecycle.beginDecode() }
            if (!live) return null
            val localRecognizer = recognizer
            if (localRecognizer == null) {
                synchronized(lifecycle) { lifecycle.endDecode() }
                return null
            }
            val stream = localRecognizer.createStream()
            return try {
                stream.acceptWaveform(samples, FluidAsrConfig.SAMPLE_RATE)
                localRecognizer.decode(stream)
                localRecognizer.getResult(stream).text.trim()
            } finally {
                stream.release()
                synchronized(lifecycle) { lifecycle.endDecode() }
            }
        }
    }

    private fun ensure(files: FluidFiles): Boolean {
        val missing = missingFile(files)
        if (missing != null) {
            lastError = FluidFailureStage.notice(FluidFailureStage.LOAD, "MissingFile", missing)
            return false
        }
        synchronized(modelLock) {
            synchronized(lifecycle) { lifecycle.beginEnsure() }
            try {
                val key = listOf(files.encoder, files.decoder, files.joiner, files.tokens).joinToString("|")
                if (recognizer != null && vad != null && key == loadedKey) return true
                releaseModelsLocked()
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
                    releaseModelsLocked()
                    false
                }
            } finally {
                synchronized(lifecycle) {
                    if (lifecycle.ensureInFlight) lifecycle.endEnsure(lifecycle.generation)
                }
            }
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
        synchronized(modelLock) { releaseModelsLocked() }
    }

    private fun releaseModelsLocked() {
        recognizer?.release()
        vad?.release()
        recognizer = null
        vad = null
        loadedKey = ""
    }

    private fun stopAudioNow() {
        val audio = record ?: return
        try {
            audio.stop()
        } catch (_: IllegalStateException) {
            // Already stopped.
        }
    }

    private fun releaseAudio(audio: AudioRecord?) {
        if (audio == null) return
        try {
            audio.release()
        } catch (_: Throwable) {
            // Already released.
        }
    }

    private fun setPhase(listener: SpeechController.Listener, generation: Int, next: FluidListenPhase) {
        phase = next
        postIfLive(generation) { listener.onSttPhase(next.label) }
    }

    private fun postIfLive(generation: Int, block: () -> Unit) {
        main.post {
            val live = synchronized(lifecycle) { lifecycle.callbackLive(generation) }
            if (live) block()
        }
    }
}
