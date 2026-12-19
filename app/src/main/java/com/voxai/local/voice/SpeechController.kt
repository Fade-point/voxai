package com.voxai.local.voice

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.voxai.local.core.voice.ActiveSttEngine
import com.voxai.local.core.voice.EarconSession
import com.voxai.local.core.voice.ListenSession
import com.voxai.local.core.voice.QuietListen
import com.voxai.local.core.voice.RecognizerAudioFallback
import com.voxai.local.core.voice.SttFallback
import java.util.ArrayDeque
import java.util.Locale

/**
 * Owns the microphone and speech output for one foreground session.
 *
 * Fluid is tried first when [Listener.fluidFiles] returns a set. A failed Fluid
 * start falls back to Android `SpeechRecognizer` with offline preferred.
 * The two recognizers are not recording at the same time. TTS pauses capture.
 */
class SpeechController(
    context: Context,
    private val listener: Listener,
) : RecognitionListener {
    /** Session callbacks. [onPartial] may be an abort phrase and must stop listening. */
    interface Listener {
        /** Partial Android result, or empty. Fluid does not emit partials. */
        fun onPartial(text: String)
        /** One finished utterance from Fluid or from the Android recognizer. */
        fun onFinal(text: String)
        /** Android recognizer error code. Fluid load failures are logged, not passed here. */
        fun onErrorCode(code: Int)
        /** Fluid paths when the four files are trusted and sherpa is present. Null keeps Android speech. */
        fun fluidFiles(): FluidFiles?
        /** Short status when Fluid was requested and could not start. */
        fun onEngineNotice(text: String)
        /** Live microphone level in 0..1 for the overlay waveform. */
        fun onMicLevel(level: Float) = Unit
        /** Silero VAD speech flag while Fluid is capturing. */
        fun onVadSpeech(speaking: Boolean) = Unit
        /** Fluid started, then failed. Controller falls back to Android speech. */
        fun onFluidFailed(reason: String) = Unit
        /** Live Fluid phase: loading, listening, hearing, or transcribing. */
        fun onSttPhase(phase: String) = Unit
    }

    private val appContext = context.applicationContext
    private val fluid = FluidAsr(appContext)
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val gate = ListenSession()
    private var captureToken = 0L
    private var speaking = false
    private val pending = ArrayDeque<String>()
    private var restart: Runnable? = null
    private val earcon = EarconGuard(appContext)
    private val earconSession = EarconSession()
    private val restoreEarcon = Runnable {
        earcon.restore()
        earconSession.onRestored()
    }
    private val watchdogEarcon = Runnable {
        if (earconSession.onWatchdog() != null) earcon.restore()
    }
    private val micSource = RecognizerMicSource()
    private var injectedAudio = false
    private var audioSourceRejected = false
    private var heardReady = false
    private var fluidBlocked = false
    var activeEngine: ActiveSttEngine = ActiveSttEngine.NONE
        private set
    val fluidError: String get() = fluid.lastError
    val fluidReady: Boolean get() = fluid.modelsReady
    val vadSpeech: Boolean get() = fluid.vadSpeech

    fun probeFluid(files: FluidFiles): Boolean = fluid.probe(files)

    init {
        tts = TextToSpeech(appContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.getDefault()
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit

                    override fun onDone(utteranceId: String?) {
                        speaking = false
                        main.post { resumeAfterSpeech() }
                    }

                    @Deprecated("legacy callback")
                    override fun onError(utteranceId: String?) {
                        speaking = false
                        main.post { resumeAfterSpeech() }
                    }
                })
            }
            flushPending()
        }
    }

    /**
     * Reload Fluid after a model download without ending the listen session.
     * No-op when the session is idle or TTS is speaking.
     */
    fun reloadCapture() {
        if (!gate.isLive(captureToken) || speaking) return
        fluid.release()
        fluidBlocked = false
        stopRecognizer()
        startCapture()
    }

    /** Begin capture unless TTS is still speaking. */
    fun start() {
        captureToken = gate.start()
        fluidBlocked = false
        if (!speaking) startCapture()
    }

    /**
     * Stop capture and TTS. Does not release the engines.
     * Later recognizer callbacks for this capture cannot open the microphone again.
     */
    fun stop() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            fluid.pause()
            main.post { stop() }
            return
        }
        captureToken = gate.stop()
        speaking = false
        pending.clear()
        restart?.let { main.removeCallbacks(it) }
        restart = null
        fluid.pause()
        destroyRecognizer()
        restoreEarconNow()
        activeEngine = ActiveSttEngine.NONE
        tts?.stop()
    }

    /** [stop], then destroy the recognizer, Fluid models, and TTS. */
    fun release() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            fluid.pause()
            main.post { release() }
            return
        }
        stop()
        fluid.release()
        destroyRecognizer()
        tts?.shutdown()
        tts = null
        ttsReady = false
    }

    /** Speak up to 400 characters. Capture resumes when TTS finishes. */
    fun speak(text: String) {
        val chunk = text.trim().take(MAX_SPOKEN)
        if (chunk.isEmpty()) return
        fluid.pause()
        stopRecognizer()
        if (!ttsReady || tts == null) {
            pending.addLast(chunk)
            return
        }
        speaking = true
        tts?.speak(chunk, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE)
    }

    override fun onReadyForSpeech(params: Bundle?) {
        heardReady = true
        if (injectedAudio) return
        val hold = earconSession.onReadyForSpeech() ?: return
        main.removeCallbacks(watchdogEarcon)
        main.removeCallbacks(restoreEarcon)
        main.postDelayed(restoreEarcon, hold.delayMs)
    }

    override fun onBeginningOfSpeech() = Unit

    override fun onRmsChanged(rmsdB: Float) {
        listener.onMicLevel(com.voxai.local.core.overlay.MicLevel.fromRmsDb(rmsdB))
    }

    override fun onBufferReceived(buffer: ByteArray?) = Unit

    override fun onEndOfSpeech() {
        dipEndEarcon()
        gate.shouldRestart(captureToken, ListenSession.EndKind.END_OF_SPEECH, null)
    }

    override fun onError(error: Int) {
        val token = captureToken
        if (!gate.isLive(token)) return
        val wasInjected = injectedAudio
        restoreEarconNow()
        if (RecognizerAudioFallback.shouldFallbackToEarconGuard(wasInjected, heardReady, error)) {
            audioSourceRejected = true
            destroyRecognizer()
            if (!speaking) startRecognizer()
            return
        }
        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
            listener.onErrorCode(error)
            return
        }
        if (error == SpeechRecognizer.ERROR_CLIENT) return
        listener.onErrorCode(error)
        if (!speaking && gate.shouldRestart(token, ListenSession.EndKind.ERROR, error)) {
            scheduleRestart(token)
        }
    }

    override fun onResults(results: Bundle?) {
        val token = captureToken
        if (!gate.isLive(token)) return
        dipEndEarcon()
        val text = firstText(results)
        if (!text.isNullOrEmpty()) listener.onFinal(text)
        if (!speaking && gate.shouldRestart(token, ListenSession.EndKind.RESULT, null)) {
            scheduleRestart(token)
        }
    }

    override fun onPartialResults(partialResults: Bundle?) {
        if (!gate.isLive(captureToken)) return
        val text = firstText(partialResults) ?: return
        if (text.isNotEmpty()) listener.onPartial(text)
    }

    override fun onEvent(eventType: Int, params: Bundle?) = Unit

    private fun resumeAfterSpeech() {
        if (gate.isLive(captureToken)) startCapture()
    }

    private fun startCapture() {
        if (!gate.isLive(captureToken) || speaking) return
        val files = listener.fluidFiles()
        if (files != null && !fluidBlocked && fluid.start(files, listener)) {
            stopRecognizer()
            activeEngine = ActiveSttEngine.FLUID
            return
        }
        if (files != null) {
            val reason = fluid.lastError.ifBlank { "Fluid Speech Pro could not start" }
            listener.onEngineNotice(SttFallback.notice(reason))
        }
        fluid.pause()
        startRecognizer()
    }

    /** Fluid died after it had already taken the microphone. Fall back if the session is live. */
    fun onFluidRuntimeFailure(reason: String) {
        if (!gate.isLive(captureToken) || speaking) return
        fluidBlocked = true
        fluid.pause()
        listener.onEngineNotice(SttFallback.notice(reason))
        startRecognizer()
    }

    private fun startRecognizer() {
        if (!gate.isLive(captureToken) || speaking) return
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            listener.onErrorCode(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        if (recognizer == null) {
            recognizer = createRecognizer().also {
                it.setRecognitionListener(this)
            }
        }
        heardReady = false
        activeEngine = ActiveSttEngine.ANDROID
        val intent = recognizerIntent()
        injectedAudio = attachInjectedAudio(intent)
        try {
            if (!injectedAudio) holdStartEarcon()
            recognizer?.startListening(intent)
        } catch (_: SecurityException) {
            micSource.stop()
            injectedAudio = false
            restoreEarconNow()
            listener.onErrorCode(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
        } catch (_: RuntimeException) {
            micSource.stop()
            injectedAudio = false
            restoreEarconNow()
        }
    }

    private fun createRecognizer(): SpeechRecognizer {
        if (SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
            try {
                return SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            } catch (_: RuntimeException) {
                // Fall through to the default recognizer.
            }
        }
        return SpeechRecognizer.createSpeechRecognizer(appContext)
    }

    /**
     * API 33+ can feed our own AudioRecord pipe so the recognition service
     * never opens the mic and never plays the start earcon. If the service
     * rejects that extra, [onError] retries with [EarconGuard].
     */
    private fun attachInjectedAudio(intent: Intent): Boolean {
        if (!RecognizerAudioFallback.useInjectedAudio(Build.VERSION.SDK_INT >= 33, audioSourceRejected)) return false
        val readSide = micSource.start() ?: return false
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readSide)
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
        return true
    }

    private fun holdStartEarcon() {
        earcon.silence()
        earconSession.onStartListening()
        main.removeCallbacks(restoreEarcon)
        main.removeCallbacks(watchdogEarcon)
        main.postDelayed(watchdogEarcon, QuietListen.EARCON_RESTORE_MS)
    }

    private fun dipEndEarcon() {
        if (injectedAudio) return
        earcon.silence()
        val hold = earconSession.onEndCue()
        main.removeCallbacks(watchdogEarcon)
        main.removeCallbacks(restoreEarcon)
        main.postDelayed(restoreEarcon, hold.delayMs)
    }

    private fun restoreEarconNow() {
        main.removeCallbacks(restoreEarcon)
        main.removeCallbacks(watchdogEarcon)
        earconSession.onErrorOrStop()
        earcon.restore()
        micSource.stop()
        injectedAudio = false
    }

    private fun stopRecognizer() {
        dipEndEarcon()
        try {
            recognizer?.stopListening()
            recognizer?.cancel()
        } catch (_: RuntimeException) {
            // The recognizer can already be gone.
        }
        micSource.stop()
    }

    /** Cancel and destroy on this thread. Callers already run on the main looper. */
    private fun destroyRecognizer() {
        val current = recognizer ?: return
        recognizer = null
        dipEndEarcon()
        try {
            current.stopListening()
        } catch (_: RuntimeException) {
            // Already idle.
        }
        micSource.stop()
        try {
            current.cancel()
        } catch (_: RuntimeException) {
            // Already cancelled.
        }
        try {
            current.destroy()
        } catch (_: RuntimeException) {
            // Already destroyed.
        }
    }

    private fun scheduleRestart(token: Long) {
        restart?.let { main.removeCallbacks(it) }
        val runnable = Runnable {
            if (!gate.isLive(token)) return@Runnable
            startRecognizer()
        }
        restart = runnable
        main.postDelayed(runnable, QuietListen.RESTART_DELAY_MS.toLong())
    }

    private fun flushPending() {
        if (!ttsReady) return
        val next = pending.pollFirst() ?: return
        speak(next)
    }

    private fun recognizerIntent(): Intent {
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, QuietListen.COMPLETE_SILENCE_MS)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, QuietListen.POSSIBLY_COMPLETE_SILENCE_MS)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, QuietListen.MINIMUM_LENGTH_MS)
            putExtra("android.speech.extra.DICTATION_MODE", true)
        }
    }

    private fun firstText(bundle: Bundle?): String? {
        return bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
    }

    companion object {
        private const val UTTERANCE = "vox"
        private const val MAX_SPOKEN = 400
    }
}
