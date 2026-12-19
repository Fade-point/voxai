package com.voxai.local.runtime

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.voxai.local.core.catalog.GATED_MESSAGE
import com.voxai.local.core.command.Layer
import com.voxai.local.core.overlay.OverlayGate
import com.voxai.local.core.overlay.OverlayPresence
import com.voxai.local.core.voice.ListenControl
import com.voxai.local.core.command.MediaControl
import com.voxai.local.core.command.ParsedCommand
import com.voxai.local.core.command.ScrollDirection
import com.voxai.local.core.command.actionLabel
import com.voxai.local.core.device.RamTier
import com.voxai.local.core.device.ResourcePlan
import com.voxai.local.core.device.ResourcePlanner
import com.voxai.local.core.latency.LatencyReport
import com.voxai.local.core.model.BundleProgress
import com.voxai.local.core.model.ModelKind
import com.voxai.local.core.model.Sha256
import com.voxai.local.core.planner.CommandPlanner
import com.voxai.local.core.planner.Plan
import com.voxai.local.core.planner.PlannerInput
import com.voxai.local.core.router.Route
import com.voxai.local.core.safety.ActionGuards
import com.voxai.local.core.safety.ActionInterrupt
import com.voxai.local.core.safety.ActionRisk
import com.voxai.local.core.safety.ConfirmationMachine
import com.voxai.local.core.safety.ConfirmState
import com.voxai.local.core.safety.GuardBlock
import com.voxai.local.core.safety.InterruptReason
import com.voxai.local.core.safety.KillSwitch
import com.voxai.local.core.safety.SafetyGuard
import com.voxai.local.core.safety.VerificationHandback
import com.voxai.local.core.voice.SessionCap
import com.voxai.local.core.tree.UiTreeMatcher
import com.voxai.local.core.tree.TreeMatch
import com.voxai.local.core.tree.UiNode
import com.voxai.local.core.vision.Coordinates
import com.voxai.local.core.vision.InferenceBackend
import com.voxai.local.core.vision.SicoPrompt
import com.voxai.local.core.vision.ToolCall
import com.voxai.local.core.vision.VisionController
import com.voxai.local.core.vision.VisionOutcome
import com.voxai.local.core.vision.VisionRequest
import com.voxai.local.core.vision.selectInferenceBackend
import com.voxai.local.core.voice.ActiveSttEngine
import com.voxai.local.core.voice.CommandFeedback
import com.voxai.local.core.voice.EngineDiagnostics
import com.voxai.local.core.voice.EngineSelfTest
import com.voxai.local.core.voice.SelfTestCheck
import com.voxai.local.core.voice.SttBackend
import com.voxai.local.core.voice.SttFallback
import com.voxai.local.data.ImportResult
import com.voxai.local.data.ModelRepository
import com.voxai.local.data.ModelSnapshot
import com.voxai.local.device.AppActions
import com.voxai.local.net.InstallOutcome
import com.voxai.local.net.ModelDownloadRepository
import com.voxai.local.net.NetworkStatus
import com.voxai.local.overlay.DrawOverlayPresenter
import com.voxai.local.overlay.OverlayHost
import com.voxai.local.service.ModelDownloadService
import com.voxai.local.service.VoxSessionService
import com.voxai.local.ui.ModelSetupUi
import com.voxai.local.ui.VoxUiState
import com.voxai.local.util.SafeLog
import com.voxai.local.vision.NativeLlamaRuntime
import com.voxai.local.vision.ScreenshotRgb
import com.voxai.local.voice.FluidAsr
import com.voxai.local.voice.FluidFiles
import com.voxai.local.voice.FluidSpeechPipeline
import com.voxai.local.voice.SpeechController
import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Session, routing, and execution for the process.
 *
 * Owned by [com.voxai.local.VoxApp]. The activity and the Quick Settings tile
 * call in. The accessibility service publishes itself as [bridge]. Commands
 * go through [com.voxai.local.core.planner.CommandPlanner] before any tap.
 * Stop increments [sessionEpoch] so a late screenshot cannot still act.
 */
class VoxRuntime(private val app: Context) : SpeechController.Listener {
    /** UI state for the activity and the pill. Updated on the main dispatcher. */
    val state = MutableStateFlow(VoxUiState())
    /** App-private model files. Import and verify go through this repository. */
    val models = ModelRepository(app)

    /** Connected accessibility service, or null when it is off. */
    @Volatile var bridge: A11yBridge? = null

    /** Accessibility service while it is the overlay host. */
    @Volatile var overlayHost: OverlayHost? = null

    /** First-run and Local models download state. Updated only after a tap. */
    val setup = MutableStateFlow(ModelSetupUi())

    private val downloads by lazy { ModelDownloadRepository(app, models) }
    private val network by lazy { NetworkStatus(app) }
    private var drawOverlay: DrawOverlayPresenter? = null

    private val safety = SafetyGuard()
    private val planner = CommandPlanner(safety = safety)
    private val matcher = UiTreeMatcher(safety)
    private val vision = VisionController(safety = safety)
    private val actions = AppActions(app, safety)
    private val nativeRuntime = NativeLlamaRuntime()
    private val fluid = FluidSpeechPipeline()
    private val machine = ConfirmationMachine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var confirmState = machine.idle()
    private var pending: (() -> Unit)? = null
    private var ticker: Job? = null
    private var executing = false
    private var session: SessionHost? = null
    private var speech: SpeechController? = null
    private var ignoreTouchUntil = 0L
    private var plan = ResourcePlan(RamTier.GB_12, 4, 3072, 3584, 2, true)
    private var modelsChecked = false
    private val sessionEpoch = AtomicInteger(0)
    private val listenControl = ListenControl()
    private val overlayPresence = OverlayPresence()
    private var commandEpoch = 0
    private val interrupt = ActionInterrupt()
    private var sessionStartedAt = 0L
    private var sessionCapJob: Job? = null

    init {
        scope.launch {
            state.collect { snapshot -> pushOverlay(snapshot) }
        }
        scope.launch(Dispatchers.Default) {
            val memory = ActivityManager.MemoryInfo()
            app.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memory)
            plan = ResourcePlanner.plan(memory.totalMem)
            val nativeStatus = nativeRuntime.prepare(plan)
            models.sweepPartials()
            models.verifyOrDelete()
            modelsChecked = true
            withContext(Dispatchers.Main) {
                publishHardware(nativeStatus, models.snapshot())
                refreshSignals()
            }
        }
    }

    /** Current model rows for the models screen. */
    fun snapshot(): ModelSnapshot = models.snapshot()

    /** Re-read microphone, notification, overlay, and accessibility grants. */
    fun refreshSignals() {
        val mic = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val notifications = ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        state.update {
            it.copy(
                micGranted = mic,
                notificationsGranted = notifications,
                overlayGranted = Settings.canDrawOverlays(app),
                accessibilityOn = bridge != null,
            )
        }
    }

    /** Update the home-screen accessibility line when the service connects or leaves. */
    fun onAccessibilityChanged(connected: Boolean) {
        state.update { it.copy(accessibilityOn = connected) }
        if (!connected && !state.value.overlayAttached) {
            val choice = OverlayGate.choose(false, false, Settings.canDrawOverlays(app))
            state.update { it.copy(askAccessibility = choice.askAccessibility, askDrawOverlay = choice.askDrawOverlay) }
        }
    }

    /** True when attach retries and display callbacks may put the pill back. */
    fun overlayMayAttach(): Boolean = overlayPresence.mayAttach()

    /** Show the pill for the current host, or explain which permission is missing. */
    fun ensureOverlay() {
        if (!overlayPresence.mayAttach()) {
            hideOverlayWindows()
            return
        }
        val host = overlayHost
        if (host != null) {
            host.ensureOverlay()
            return
        }
        showDrawOverlayOrAsk()
    }

    /** Home Show overlay. Clears a previous Close or Hide. */
    fun showOverlay() {
        overlayPresence.requestShow()
        ensureOverlay()
    }

    /** Home Hide overlay. Leaves listening alone. */
    fun hideOverlay() {
        overlayPresence.requestHide()
        hideOverlayWindows()
        state.update {
            it.copy(
                overlayAttached = false,
                overlayDismissed = true,
                overlayDetail = "Hidden",
            )
        }
    }

    /** Pill Close. Stops capture and keeps the overlay dismissed. */
    fun closeOverlay() {
        stopListening()
        hideOverlay()
    }

    /** The accessibility window is on screen. Hide a draw-over fallback if one was up. */
    fun onOverlayShown(accessibility: Boolean, detail: String) {
        if (!overlayPresence.mayAttach()) {
            hideOverlayWindows()
            return
        }
        overlayPresence.markAttached()
        if (accessibility) drawOverlay?.hide()
        state.update {
            it.copy(
                overlayAttached = true,
                overlayDismissed = false,
                overlayDetail = if (accessibility) "On · accessibility overlay" else "On · display over other apps",
                askDrawOverlay = false,
                askAccessibility = !accessibility && !it.accessibilityOn,
                overlayGranted = Settings.canDrawOverlays(app) || it.overlayGranted,
            )
        }
        SafeLog.code(if (accessibility) "overlay.a11y" else "overlay.draw")
    }

    /** Windows came down. Does not clear a user dismiss. */
    fun onOverlayHidden() {
        overlayPresence.markDetached()
        state.update {
            it.copy(
                overlayAttached = false,
                overlayDismissed = overlayPresence.dismissed,
                overlayDetail = if (overlayPresence.dismissed) "Hidden" else it.overlayDetail,
            )
        }
    }

    /** Accessibility attach failed. Try draw-over, or surface the permission card. */
    fun onAccessibilityOverlayFailed(code: String) {
        SafeLog.code("overlay.attach.fail")
        if (!overlayPresence.mayAttach()) return
        if (Settings.canDrawOverlays(app) && presenter().ensureShown()) {
            onOverlayShown(accessibility = false, detail = "application-overlay")
            return
        }
        val choice = OverlayGate.choose(
            accessibilityConnected = bridge != null,
            accessibilityAttachFailed = true,
            canDrawOverlays = Settings.canDrawOverlays(app),
        )
        state.update {
            it.copy(
                overlayAttached = false,
                overlayDetail = "Not on screen · $code",
                askDrawOverlay = choice.askDrawOverlay,
                askAccessibility = choice.askAccessibility,
            )
        }
    }

    /** Fold or rotation. Both overlay hosts reattach onto the display that is on. */
    fun onDisplayChanged() {
        if (!overlayPresence.mayAttach()) return
        overlayHost?.refreshOverlay()
        drawOverlay?.onScreenChanged()
    }

    /** True only after [startListening] and until [stopListening]. A sticky service restart must not treat this as true. */
    fun listeningRequested(): Boolean = listenControl.mayCapture()

    /** Start the microphone foreground service, or ask for the permission first. */
    fun startListening() {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            state.update { it.copy(status = "Allow the microphone to listen.") }
            return
        }
        listenControl.start()
        overlayPresence.requestShow()
        ensureOverlay()
        val intent = Intent(app, VoxSessionService::class.java).setAction(VoxSessionService.ACTION_LISTEN)
        ContextCompat.startForegroundService(app, intent)
    }

    /** Called by the session service once it is in the foreground. */
    fun onSessionReady(host: SessionHost, controller: SpeechController) {
        if (!listenControl.mayCapture()) {
            controller.release()
            host.shutdown()
            return
        }
        nativeRuntime.clearStop()
        session = host
        speech = controller
        val started = com.voxai.local.core.voice.SessionListenStart.listeningSnapshot()
        state.update { it.copy(listening = started.listening, status = started.status, partial = started.partial) }
        controller.start()
        sessionStartedAt = SystemClock.elapsedRealtime()
        interrupt.clearPause()
        armSessionCap()
        SafeLog.code("session.listen")
    }

    /** Clear the session pointer when this host is the one we started. */
    fun onSessionDestroyed(host: SessionHost) {
        if (session === host) {
            session = null
            speech = null
            state.update { it.copy(listening = false) }
        }
    }

    /**
     * End the session, cancel a countdown, and invalidate in-flight vision.
     * Safe to call from the pill, the notification, the tile, the in-app button, or an abort phrase.
     * Does not flash the screen. Late recognizer callbacks cannot start listening again.
     */
    fun stopListening() {
        listenControl.stop()
        sessionEpoch.incrementAndGet()
        nativeRuntime.requestStop()
        cancelConfirmation(flash = false)
        executing = false
        vision.reset()
        sessionCapJob?.cancel()
        sessionCapJob = null
        sessionStartedAt = 0L
        interrupt.clearPause()
        val controller = speech
        val host = session
        speech = null
        session = null
        controller?.release()
        host?.shutdown()
        runCatching { app.stopService(Intent(app, VoxSessionService::class.java)) }
        state.update {
            it.copy(
                listening = false,
                partial = "",
                confirming = false,
                confirmBanner = "",
                confirmFraction = 0f,
                micLevel = 0f,
                status = "Stopped",
            )
        }
        SafeLog.code("session.stop")
        pushOverlay(state.value)
    }

    /** Keep the pill in sync after Stop, even if a collector missed the frame. */
    private fun pushOverlay(snapshot: VoxUiState) {
        if (!overlayPresence.mayAttach()) return
        overlayHost?.renderOverlay(snapshot)
        drawOverlay?.render(snapshot)
    }

    /** Yield automated actions. Ignored for 700 ms after our own gesture. */
    fun onUserTouch() {
        if (SystemClock.elapsedRealtime() < ignoreTouchUntil) return
        interrupt.onUserTouch(synthetic = false)
        if (confirmState.phase != ConfirmState.Phase.ARMED && !executing) {
            state.update { it.copy(status = ActionInterrupt.TOUCH_STATUS) }
            SafeLog.code("abort.touch")
            return
        }
        cancelConfirmation(flash = false)
        executing = false
        vision.reset()
        state.update {
            it.copy(
                status = ActionInterrupt.TOUCH_STATUS,
                confirming = false,
                confirmBanner = "",
                confirmFraction = 0f,
            )
        }
        SafeLog.code("abort.touch")
    }

    /** Mark the next 700 ms of touches as ours so a tap we dispatched does not count as Stop. */
    fun noteSyntheticGesture() {
        ignoreTouchUntil = SystemClock.elapsedRealtime() + 700
    }

    /** Drop vision step history and the native KV cache. */
    fun onLowMemory() {
        vision.reset()
        nativeRuntime.resetCache()
        SafeLog.code("trim.memory")
    }

    /** One-tap install of the pinned Galaxy Z Fold 8 bundle. Runs in [ModelDownloadService]. */
    fun installRecommended() {
        if (setup.value.busy) return
        setup.update { it.copy(busy = true, error = "", warning = "", label = "Starting download…", fraction = 0f) }
        startDownloadService(ModelDownloadService.ACTION_RECOMMENDED, null)
    }

    /** Blocking recommended-bundle download. Called from the download service thread. */
    fun runRecommendedDownload() {
        val online = network.online()
        val metered = network.metered()
        setup.update { it.copy(busy = true, offline = !online, metered = metered, error = "", warning = "", label = "Checking storage…", fraction = 0f) }
        val error = downloads.installRecommended { tick ->
            val fraction = BundleProgress.fraction(tick.bundleBytesRead, tick.bundleBytesTotal)
            val meg = megabytes(tick.bytesRead, tick.bytesTotal)
            setup.update {
                it.copy(
                    fraction = fraction,
                    label = "${tick.fileIndex + 1} of ${tick.fileCount} · ${tick.label} · $meg",
                )
            }
        }
        finishSetup(error, "")
    }

    /** Foreground service could not start. Leave the `.part` files for a later tap. */
    fun failDownloadStart() {
        setup.update { it.copy(busy = false, error = "Could not start the download service.", label = "") }
    }

    /** Search compatible GGUF repos. Runs only from the search button. */
    fun searchModels(query: String) {
        if (setup.value.busy) return
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            setup.update { it.copy(error = "Type a model name to search.") }
            return
        }
        scope.launch {
            setup.update { it.copy(busy = true, error = "", warning = "", label = "Searching…") }
            val result = withContext(Dispatchers.IO) { runCatching { downloads.search(trimmed) } }
            setup.update {
                it.copy(
                    busy = false,
                    hits = result.getOrDefault(emptyList()),
                    error = if (result.isFailure) "Search failed." else "",
                    label = "",
                )
            }
        }
    }

    /** Download and store the GGUF pair for a search result. Gated repos are refused. */
    fun downloadAlternative(repoId: String) {
        if (setup.value.busy) return
        val card = setup.value.hits.firstOrNull { it.repoId == repoId }
        if (card?.gated == true) {
            setup.update { it.copy(error = GATED_MESSAGE) }
            return
        }
        setup.update { it.copy(busy = true, error = "", warning = "", label = "Downloading…", fraction = 0f) }
        startDownloadService(ModelDownloadService.ACTION_ALTERNATIVE, repoId)
    }

    /** Blocking alternative-model download. Called from the download service thread. */
    fun runAlternativeDownload(repoId: String) {
        setup.update { it.copy(busy = true, error = "", warning = "", label = "Downloading…", fraction = 0f) }
        val outcome = runCatching {
            downloads.installAlternative(repoId) { tick ->
                val fraction = BundleProgress.fraction(tick.bundleBytesRead, tick.bundleBytesTotal)
                setup.update { it.copy(fraction = fraction, label = "${tick.label} · ${megabytes(tick.bytesRead, tick.bytesTotal)}") }
            }
        }
        when (val value = outcome.getOrNull()) {
            is InstallOutcome.Stored -> finishSetup(null, value.warning)
            is InstallOutcome.Failed -> finishSetup(value.message, "")
            null -> finishSetup("Download failed.", "")
        }
    }

    /** Stop the download thread. Cancel deletes `.part` files. */
    fun cancelSetup() {
        downloads.cancel()
    }

    /** Stop the transfer for an FGS timeout. `.part` files stay for Range resume. */
    fun pauseDownload() {
        downloads.pause()
        setup.update {
            it.copy(
                busy = false,
                error = "Download paused. Tap install to resume.",
                label = "",
            )
        }
    }

    private fun startDownloadService(action: String, repoId: String?) {
        val intent = Intent(app, ModelDownloadService::class.java).setAction(action)
        if (!repoId.isNullOrBlank()) intent.putExtra(ModelDownloadService.EXTRA_REPO, repoId)
        try {
            ContextCompat.startForegroundService(app, intent)
        } catch (_: RuntimeException) {
            failDownloadStart()
        }
    }

    private fun megabytes(read: Long, total: Long): String {
        val readMb = read / (1024.0 * 1024.0)
        val totalMb = if (total > 0L) total / (1024.0 * 1024.0) else 0.0
        return if (totalMb > 0.0) {
            String.format(java.util.Locale.US, "%.1f of %.1f MB", readMb, totalMb)
        } else {
            String.format(java.util.Locale.US, "%.1f MB", readMb)
        }
    }

    /** Import one or more picker files, including a zip of model files. */
    fun importLocals(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            state.update { it.copy(importing = true, status = "Importing model…") }
            val failures = mutableListOf<String>()
            for (uri in uris) {
                val name = displayName(uri)
                val result = withContext(Dispatchers.IO) { models.importNamed(uri, name, null) }
                if (result is ImportResult.Failed) failures += result.message
            }
            modelsChecked = true
            val snap = models.snapshot()
            val nativeStatus = nativeRuntime.prepare(plan)
            state.update {
                it.copy(
                    importing = false,
                    modelsRevision = it.modelsRevision + 1,
                    status = failures.firstOrNull() ?: "Model stored.",
                )
            }
            publishHardware(nativeStatus, snap)
            if (snap.fluid.complete) speech?.reloadCapture()
        }
    }

    /** Copy [uri] on a background dispatcher, then refresh the hardware lines. */
    fun importModel(uri: Uri, kind: ModelKind, expected: String) {
        scope.launch {
            state.update { it.copy(importing = true, status = "Importing model…") }
            val result = withContext(Dispatchers.IO) { models.import(uri, kind, expected) }
            modelsChecked = true
            val snap = models.snapshot()
            val nativeStatus = nativeRuntime.prepare(plan)
            state.update {
                it.copy(
                    importing = false,
                    modelsRevision = it.modelsRevision + 1,
                    status = when (result) {
                        is ImportResult.Stored -> "Model stored."
                        is ImportResult.Failed -> result.message
                    },
                )
            }
            publishHardware(nativeStatus, snap)
        }
    }

    /**
     * Install [staged] into [kind] and run the same reload as [importModel].
     * [expectedSha256] is required. A mismatch leaves the previous file in place.
     */
    fun commitModel(kind: ModelKind, staged: File, expectedSha256: String) {
        scope.launch {
            state.update { it.copy(importing = true, status = "Importing model…") }
            val result = withContext(Dispatchers.IO) { models.commit(kind, staged, expectedSha256) }
            finishInstall(result)
        }
    }

    /**
     * Install [input] into [kind] and run the same reload as [importModel].
     * Takes ownership of [input] and closes it. [expectedSha256] is required.
     */
    fun commitModel(kind: ModelKind, input: InputStream, expectedSha256: String) {
        scope.launch {
            state.update { it.copy(importing = true, status = "Importing model…") }
            val result = withContext(Dispatchers.IO) {
                try {
                    models.commit(kind, input, expectedSha256)
                } finally {
                    try {
                        input.close()
                    } catch (_: Exception) {
                        // Already closed.
                    }
                }
            }
            finishInstall(result)
        }
    }

    /**
     * Re-read the slots and publish Sico / Fluid readiness.
     * Use this after a batch of [ModelRepository.commit] calls.
     */
    fun refreshModels() {
        scope.launch {
            modelsChecked = true
            val snap = withContext(Dispatchers.IO) { models.snapshot() }
            publishHardware(nativeRuntime.prepare(plan), snap)
            if (snap.fluid.complete) speech?.reloadCapture()
        }
    }

    private fun finishInstall(result: ImportResult) {
        modelsChecked = true
        val snap = models.snapshot()
        val nativeStatus = nativeRuntime.prepare(plan)
        state.update {
            it.copy(
                importing = false,
                modelsRevision = it.modelsRevision + 1,
                status = when (result) {
                    is ImportResult.Stored -> "Model stored."
                    is ImportResult.Failed -> result.message
                },
            )
        }
        publishHardware(nativeStatus, snap)
        if (snap.fluid.complete) speech?.reloadCapture()
    }

    /** Delete one model slot and refresh the status lines. */
    fun deleteModel(kind: ModelKind) {
        scope.launch(Dispatchers.IO) {
            models.delete(kind)
            val snap = models.snapshot()
            withContext(Dispatchers.Main) {
                state.update { it.copy(modelsRevision = it.modelsRevision + 1, status = "Model removed.") }
                publishHardware(nativeRuntime.prepare(plan), snap)
            }
        }
    }

    /** Partial speech. An abort phrase stops the session before it is shown as a command. */
    override fun onPartial(text: String) {
        if (!listenControl.mayCapture()) return
        if (KillSwitch.isAbort(text)) {
            stopListening()
            return
        }
        state.update { it.copy(partial = text) }
    }

    /** Finished utterance. Stored as the transcript and submitted to the planner. */
    override fun onFinal(text: String) {
        if (!listenControl.mayCapture()) return
        val clean = text.trim()
        if (clean.isEmpty()) return
        state.update { it.copy(transcript = clean, partial = "") }
        submitUtterance(clean)
    }

    /** Recognizer error. Only a missing microphone permission changes the status line. */
    override fun onErrorCode(code: Int) {
        if (!listenControl.mayCapture()) return
        SafeLog.code("stt.$code")
        if (code == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
            state.update { it.copy(status = "Microphone permission is needed.") }
        }
    }

    /** Fluid paths when sherpa is present and all seven Fluid files are trusted. */
    override fun fluidFiles(): FluidFiles? {
        if (!fluid.nativeLoaded) return null
        val snap = models.snapshot()
        if (!snap.fluid.complete) return null
        return models.fluidPaths()
    }

    /** Surface a Fluid startup failure on the status line. */
    override fun onEngineNotice(text: String) {
        val fallback = text.contains("Using Android")
        val reason = text.substringBefore(". Using Android").ifBlank { text }
        state.update {
            it.copy(
                status = text,
                sttError = if (fallback || text.startsWith("fluid.")) reason else it.sttError,
                engineCue = text,
                sttEngine = if (fallback) "Android fallback" else it.sttEngine,
            )
        }
    }

    override fun onSttPhase(phase: String) {
        state.update {
            it.copy(
                status = phase,
                vadLine = phase,
                engineCue = phase,
                sttEngine = if (phase.startsWith("Loading") || it.sttEngine.isBlank()) {
                    "Fluid Speech Pro"
                } else {
                    it.sttEngine.ifBlank { "Fluid Speech Pro" }
                },
            )
        }
    }

    override fun onVadSpeech(speaking: Boolean) {
        state.update {
            it.copy(
                vadSpeech = speaking,
                vadLine = if (speaking) "Hearing speech…" else it.vadLine,
            )
        }
    }

    override fun onFluidFailed(reason: String) {
        state.update {
            it.copy(
                sttError = reason,
                engineCue = SttFallback.notice(reason),
                status = SttFallback.notice(reason),
                sttEngine = "Android fallback",
            )
        }
        speech?.onFluidRuntimeFailure(reason)
    }

    /** Drive the overlay waveform from live microphone amplitude. */
    override fun onMicLevel(level: Float) {
        if (!listenControl.mayCapture()) return
        val smoothed = com.voxai.local.core.overlay.MicLevel.smooth(state.value.micLevel, level)
        state.update { it.copy(micLevel = smoothed) }
    }

    /** Probe model files and local engines without freezing the UI. */
    fun runSelfTest() {
        if (state.value.selfTestBusy) return
        state.update { it.copy(selfTestBusy = true, selfTestReport = "Running self-test…") }
        scope.launch {
            val checks = withContext(Dispatchers.IO) { probeEngines() }
            val report = EngineSelfTest.report(checks)
            val sttFail = checks.firstOrNull { it.name.startsWith("STT") && !it.passed }?.detail.orEmpty()
            val visionFail = checks.firstOrNull { it.name.startsWith("Vision") && !it.passed }?.detail.orEmpty()
            state.update {
                it.copy(
                    selfTestBusy = false,
                    selfTestReport = report,
                    sttError = sttFail.ifBlank { it.sttError },
                    visionError = visionFail.ifBlank { it.visionError },
                    engineCue = sttFail.ifBlank { visionFail }.ifBlank { it.engineCue },
                )
            }
        }
    }

    private fun probeEngines(): List<SelfTestCheck> {
        val snap = models.snapshot()
        val checks = mutableListOf<SelfTestCheck>()
        val mic = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        checks += SelfTestCheck("Mic", mic, if (mic) "RECORD_AUDIO granted" else "RECORD_AUDIO missing")
        val fluidReady = snap.fluid.complete
        checks += SelfTestCheck(
            "Fluid files",
            fluidReady,
            if (fluidReady) "seven Fluid files trusted" else "Fluid Speech Pro files are incomplete",
        )
        val native = fluid.nativeLoaded
        checks += SelfTestCheck(
            "sherpa-onnx",
            native,
            if (native) "OfflineRecognizer class loaded" else "sherpa-onnx native library is missing",
        )
        if (fluidReady && native) {
            val probe = FluidAsr(app)
            val ok = try {
                probe.probe(models.fluidPaths())
            } catch (error: Throwable) {
                false
            } finally {
                probe.release()
            }
            val detail = if (ok) "Fluid Speech Pro loaded" else probe.lastError.ifBlank { "Fluid probe failed" }
            checks += SelfTestCheck("STT probe", ok, detail)
        } else {
            checks += SelfTestCheck("STT probe", false, "Skipped until Fluid files and sherpa-onnx are ready")
        }
        val android = SpeechRecognizer.isRecognitionAvailable(app)
        checks += SelfTestCheck(
            "Android fallback",
            android,
            if (android) "SpeechRecognizer available" else "No Android speech recognizer",
        )
        val visionReady = snap.sico.ready
        checks += SelfTestCheck(
            "Vision files",
            visionReady,
            if (visionReady) "Sico-GUI-4B GGUF and mmproj trusted" else "Sico-GUI-4B files are incomplete",
        )
        val nativeStatus = nativeRuntime.prepare(plan)
        checks += SelfTestCheck(
            "Vision runtime",
            nativeStatus.llamaLinked,
            if (nativeStatus.llamaLinked) "llama.cpp linked" else "llama.cpp not linked",
        )
        if (visionReady && nativeStatus.llamaLinked) {
            val paths = models.sicoPaths()
            val gguf = nativeRuntime.validateGguf(paths.first)
            checks += SelfTestCheck(
                "Vision GGUF",
                gguf == 0,
                if (gguf == 0) "GGUF header accepted" else "GGUF header rejected ($gguf)",
            )
        }
        return checks
    }

    /**
     * Plan and run [text].
     * Used for typed commands and for final speech. Stop and "go" are handled here.
     */
    fun submitUtterance(text: String) {
        commandEpoch = sessionEpoch.get()
        nativeRuntime.clearStop()
        interrupt.clearPause()
        val heard = SystemClock.elapsedRealtime()
        val armed = confirmState.phase == ConfirmState.Phase.ARMED
        when (val planResult = planner.plan(PlannerInput(text, armed))) {
            Plan.Abort -> stopListening()
            Plan.ConfirmNow -> commit()
            is Plan.Reject -> {
                cancelConfirmation(flash = false)
                deliver(planResult.message, planResult.message, 0, heard, answered = true)
            }
            is Plan.Run -> {
                if (planResult.cancelledPending) cancelConfirmation(flash = false)
                val routeMs = (SystemClock.elapsedRealtime() - heard).coerceAtLeast(0)
                if (planResult.risk == ActionRisk.CONFIRM) {
                    arm(planResult.route.command.actionLabel()) {
                        launch(planResult.route, routeMs, alreadyConfirmed = true)
                    }
                } else {
                    launch(planResult.route, routeMs, alreadyConfirmed = false)
                }
            }
        }
    }

    private fun launch(route: Route, routeMs: Long, alreadyConfirmed: Boolean) {
        val epoch = sessionEpoch.get()
        commandEpoch = epoch
        scope.launch {
            if (epoch != sessionEpoch.get()) return@launch
            execute(route, routeMs, alreadyConfirmed)
        }
    }

    private suspend fun execute(route: Route, routeMs: Long, alreadyConfirmed: Boolean) {
        if (sessionEpoch.get() != commandEpoch) return
        executing = true
        val started = SystemClock.elapsedRealtime()
        try {
            when (val command = route.command) {
                is ParsedCommand.OpenApp -> deliverAction(actions.openApp(command.target), routeMs, started)
                is ParsedCommand.MapsSearch -> deliverAction(actions.openMaps(command.query), routeMs, started)
                is ParsedCommand.OpenSettings -> deliverAction(actions.openSettings(command.panel), routeMs, started)
                is ParsedCommand.OpenClock -> deliverAction(actions.openClock(command.worldClock), routeMs, started)
                is ParsedCommand.Volume -> deliverAction(actions.volume(command.direction), routeMs, started)
                is ParsedCommand.Brightness -> deliverAction(actions.brightness(command.direction), routeMs, started)
                is ParsedCommand.Media -> deliverAction(actions.media(command.control), routeMs, started)
                ParsedCommand.Back -> global(AccessibilityService.GLOBAL_ACTION_BACK, "Going back.", routeMs, started)
                ParsedCommand.Home -> global(AccessibilityService.GLOBAL_ACTION_HOME, "Going home.", routeMs, started)
                ParsedCommand.Recents -> global(AccessibilityService.GLOBAL_ACTION_RECENTS, "Opening recents.", routeMs, started)
                ParsedCommand.Notifications -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "Opening notifications.", routeMs, started)
                ParsedCommand.QuickSettings -> global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, "Opening quick settings.", routeMs, started)
                is ParsedCommand.Scroll -> scroll(command.direction, routeMs, started)
                is ParsedCommand.Advance -> advance(command.forward, routeMs, started)
                is ParsedCommand.TapLabel -> tapLabel(command, route, routeMs, started, alreadyConfirmed)
                is ParsedCommand.TypeText -> typeText(command, route, routeMs, started, alreadyConfirmed)
                is ParsedCommand.WhereIs -> whereIs(command, route, routeMs, started)
                ParsedCommand.ReadScreen -> readScreen(routeMs, started)
                is ParsedCommand.AskScreen -> runVision(command.question, routeMs, started)
                is ParsedCommand.Unknown -> {
                    if (route.layer == Layer.VISION) runVision(command.utterance, routeMs, started)
                    else deliverQuiet(CommandFeedback.UNMATCHED_STATUS, routeMs, started)
                }
            }
        } catch (_: Exception) {
            SafeLog.code("action.fail")
            deliver("That action didn't complete.", "That action didn't complete.", routeMs, started, answered = true)
        } finally {
            executing = false
        }
    }

    private fun deliverAction(result: com.voxai.local.device.ActionResult, routeMs: Long, started: Long) {
        deliver(result.message, if (result.ok) null else result.message, routeMs, started, answered = !result.ok)
    }

    private fun global(action: Int, message: String, routeMs: Long, started: Long) {
        val current = bridge
        if (current == null) {
            val text = "Turn on the VoxAI accessibility service for that."
            deliver(text, text, routeMs, started, answered = true)
            return
        }
        noteSyntheticGesture()
        val ok = current.global(action)
        deliver(if (ok) message else "I couldn't do that.", null, routeMs, started, answered = false)
    }

    private suspend fun scroll(direction: ScrollDirection, routeMs: Long, started: Long) {
        if (guardScreen(routeMs, started)) return
        val current = needBridge(routeMs, started) ?: return
        val ok = current.scroll(direction)
        val name = direction.name.lowercase()
        deliver(if (ok) "Scrolling $name." else "I couldn't scroll.", null, routeMs, started, answered = false)
    }

    private suspend fun advance(forward: Boolean, routeMs: Long, started: Long) {
        if (guardScreen(routeMs, started)) return
        val current = bridge
        val direction = if (forward) ScrollDirection.DOWN else ScrollDirection.UP
        val scrolled = current?.scroll(direction) == true
        if (scrolled) {
            deliver(if (forward) "Next." else "Previous.", null, routeMs, started, answered = false)
        } else {
            val control = if (forward) MediaControl.NEXT else MediaControl.PREVIOUS
            deliverAction(actions.media(control), routeMs, started)
        }
    }

    private suspend fun tapLabel(
        command: ParsedCommand.TapLabel,
        route: Route,
        routeMs: Long,
        started: Long,
        alreadyConfirmed: Boolean,
    ) {
        if (guardScreen(routeMs, started)) return
        val current = needBridge(routeMs, started) ?: return
        val before = current.fingerprint()
        when (val match = matcher.matchClick(current.tree(), command.label)) {
            is TreeMatch.Click -> {
                val act = {
                    val actionStart = SystemClock.elapsedRealtime()
                    if (abortIfInterrupted(current, before, routeMs, actionStart)) {
                        // Screen changed or the user touched the display.
                    } else {
                        val ok = current.click(match.node)
                        deliver(
                            if (ok) "Tapped ${command.label}." else "I couldn't tap that.",
                            null,
                            routeMs,
                            actionStart,
                            answered = false,
                        )
                    }
                }
                if (!alreadyConfirmed && safety.assessNode(match.node) == ActionRisk.CONFIRM) {
                    executing = false
                    arm("tap ${command.label}", act)
                } else {
                    act()
                }
            }
            is TreeMatch.Blocked -> refuse(routeMs, started)
            else -> if (route.visionFallback) runVision("tap ${command.label}", routeMs, started)
            else deliver("I couldn't find ${command.label}.", "I couldn't find ${command.label}.", routeMs, started, answered = true)
        }
    }

    private suspend fun typeText(
        command: ParsedCommand.TypeText,
        route: Route,
        routeMs: Long,
        started: Long,
        alreadyConfirmed: Boolean,
    ) {
        if (guardScreen(routeMs, started)) return
        val current = needBridge(routeMs, started) ?: return
        val before = current.fingerprint()
        when (val match = matcher.matchEdit(current.tree(), null)) {
            is TreeMatch.FocusText -> {
                val act = {
                    val actionStart = SystemClock.elapsedRealtime()
                    if (abortIfInterrupted(current, before, routeMs, actionStart)) {
                        // Screen changed or the user touched the display.
                    } else {
                        val ok = current.setText(match.node, command.text)
                        deliver(if (ok) "Entered text." else "I couldn't type into that field.", null, routeMs, actionStart, answered = false)
                    }
                }
                if (!alreadyConfirmed && safety.assessNode(match.node) == ActionRisk.CONFIRM) {
                    executing = false
                    arm("type", act)
                } else {
                    act()
                }
            }
            is TreeMatch.Blocked -> refuse(routeMs, started)
            else -> if (route.visionFallback) runVision("type", routeMs, started)
            else deliver("I couldn't find a text field.", "I couldn't find a text field.", routeMs, started, answered = true)
        }
    }

    private suspend fun whereIs(command: ParsedCommand.WhereIs, route: Route, routeMs: Long, started: Long) {
        if (guardScreen(routeMs, started)) return
        val current = needBridge(routeMs, started) ?: return
        when (val match = matcher.matchAnnotate(current.tree(), command.query)) {
            is TreeMatch.Annotate -> {
                current.annotate(match.node.bounds)
                val text = "Highlighted ${command.query}."
                deliver(text, text, routeMs, started, answered = true)
            }
            is TreeMatch.Blocked -> refuse(routeMs, started)
            else -> if (route.visionFallback) runVision("where is ${command.query}", routeMs, started)
            else deliver("I couldn't find ${command.query}.", "I couldn't find ${command.query}.", routeMs, started, answered = true)
        }
    }

    private suspend fun readScreen(routeMs: Long, started: Long) {
        if (guardScreen(routeMs, started)) return
        val current = needBridge(routeMs, started) ?: return
        val lines = matcher.read(current.tree()).lines
        if (lines.isEmpty()) {
            val text = "I can't see any text on this screen."
            deliver(text, text, routeMs, started, answered = true)
        } else {
            deliver("On screen", lines.joinToString(". "), routeMs, started, answered = true)
        }
    }

    private suspend fun runVision(utterance: String, routeMs: Long, started: Long) {
        if (!modelsChecked) {
            withContext(Dispatchers.IO) {
                models.verifyOrDelete()
                modelsChecked = true
            }
        }
        val epoch = sessionEpoch.get()
        val snap = models.snapshot()
        val nativeStatus = nativeRuntime.prepare(plan)
        if (!snap.sico.ready || !nativeStatus.llamaLinked) {
            val text = if (!snap.sico.ready) {
                "The visual model isn't installed. Commands and labeled buttons still work."
            } else {
                "The model files are stored on this phone, but the llama.cpp runtime isn't linked in this build."
            }
            deliver(text, text, routeMs, started, answered = true)
            return
        }
        val paths = models.sicoPaths()
        nativeRuntime.setModels(paths.first, paths.second)
        if (guardScreen(routeMs, started)) return
        val current = needBridge(routeMs, started) ?: return
        vision.reset()
        var steps = 0
        while (steps < 8) {
            if (epoch != sessionEpoch.get()) return
            withContext(Dispatchers.Default) { current.awaitSettle() }
            if (epoch != sessionEpoch.get()) return
            if (guardScreen(routeMs, started)) return
            val before = current.fingerprint()
            val captured = withContext(Dispatchers.Default) { current.capture() }
            if (epoch != sessionEpoch.get()) return
            when (captured) {
                CaptureResult.Secure -> {
                    refuse(routeMs, started)
                    return
                }
                CaptureResult.Unavailable -> {
                    val text = "I can't use the screen on this window."
                    deliver(text, text, routeMs, started, answered = true)
                    return
                }
                is CaptureResult.Image -> {
                    val imageHash = Sha256.hex(captured.png)
                    val tree = current.tree()
                    val prompt = SicoPrompt.userTurn(utterance, SicoPrompt.summarizeTree(tree))
                    val rgb = withContext(Dispatchers.Default) { ScreenshotRgb.decode(captured.png) }
                    if (rgb == null) {
                        val text = "I couldn't read that screenshot."
                        deliver(text, text, routeMs, started, answered = true)
                        return
                    }
                    val output = withContext(Dispatchers.Default) {
                        nativeRuntime.generateOrNull(
                            SicoPrompt.SYSTEM,
                            prompt,
                            SicoPrompt.SYSTEM_HASH,
                            imageHash,
                            rgb.bytes,
                            rgb.width,
                            rgb.height,
                        )
                    }
                    if (epoch != sessionEpoch.get() || output == "vox-error:stopped") return
                    val failure = visionFailure(output)
                    if (failure != null) {
                        state.update { it.copy(visionError = failure, engineCue = failure) }
                        deliver(failure, failure, routeMs, started, answered = true)
                        return
                    }
                    val outcome = vision.evaluate(
                        VisionRequest(
                            systemHash = SicoPrompt.SYSTEM_HASH,
                            imageHash = imageHash,
                            modelOutput = output,
                            hitNode = null,
                            packageName = current.currentPackage(),
                            secureWindow = false,
                        ),
                    )
                    if (!handleVision(outcome, current, before, routeMs, started)) return
                    steps++
                    withContext(Dispatchers.Default) { current.awaitSettle() }
                }
            }
        }
        val text = "I stopped at the step limit."
        deliver(text, text, routeMs, started, answered = true)
    }

    private fun handleVision(
        outcome: VisionOutcome,
        current: A11yBridge,
        beforeHash: String,
        routeMs: Long,
        started: Long,
    ): Boolean {
        when (outcome) {
            is VisionOutcome.ModelRequired -> {
                val text = "The visual model did not return a tool call."
                deliver(text, text, routeMs, started, answered = true)
                return false
            }
            is VisionOutcome.Invalid -> {
                val text = "I couldn't verify that action."
                deliver(text, text, routeMs, started, answered = true)
                return false
            }
            is VisionOutcome.Blocked -> {
                refuse(routeMs, started)
                return false
            }
            is VisionOutcome.Stopped -> {
                val text = "I stopped because that action was repeating."
                deliver(text, text, routeMs, started, answered = true)
                return false
            }
            is VisionOutcome.Ready -> {
                val node = pointNode(current, outcome.call)
                if (node != null && safety.assessNode(node) == ActionRisk.BLOCK) {
                    refuse(routeMs, started)
                    return false
                }
                val needsConfirm = outcome.risk == ActionRisk.CONFIRM ||
                    (node != null && safety.assessNode(node) == ActionRisk.CONFIRM)
                val act = { performCall(outcome.call, current, beforeHash, routeMs) }
                if (needsConfirm) {
                    executing = false
                    arm(outcome.call.name, act)
                    return false
                }
                act()
                return outcome.call.name != "answer" && outcome.call.name != "navigate"
            }
        }
    }

    private fun performCall(call: ToolCall, current: A11yBridge, beforeHash: String, routeMs: Long) {
        val started = SystemClock.elapsedRealtime()
        val (width, height) = current.screenSize()
        when (call.name) {
            "tap" -> {
                if (abortIfInterrupted(current, beforeHash, routeMs, started)) return
                val normX = call.x
                val normY = call.y
                if (width <= 0 || height <= 0 || normX == null || normY == null) {
                    deliver("I couldn't tap that.", null, routeMs, started, answered = false)
                    return
                }
                val x = Coordinates.toPixel(normX, width)
                val y = Coordinates.toPixel(normY, height)
                val node = matcher.hitTest(current.tree(), x, y)
                if (node != null && ActionGuards.blockNode(node, current.currentPackage(), current.keyguardLocked()) != GuardBlock.NONE) {
                    refuse(routeMs, started)
                    return
                }
                val ok = current.tap(x, y)
                deliver(if (ok) "Tapped." else "I couldn't tap that.", null, routeMs, started, answered = false)
            }
            "type" -> {
                if (abortIfInterrupted(current, beforeHash, routeMs, started)) return
                val text = call.text.orEmpty()
                val normX = call.x
                val normY = call.y
                val node = if (normX != null && normY != null && width > 0 && height > 0) {
                    matcher.hitTest(current.tree(), Coordinates.toPixel(normX, width), Coordinates.toPixel(normY, height))
                } else {
                    null
                }
                val editable = node?.takeIf { it.editable } ?: (matcher.matchEdit(current.tree(), null) as? TreeMatch.FocusText)?.node
                if (editable == null) {
                    deliver("I couldn't find a text field.", null, routeMs, started, answered = false)
                    return
                }
                if (ActionGuards.blockNode(editable, current.currentPackage(), current.keyguardLocked()) != GuardBlock.NONE) {
                    refuse(routeMs, started)
                    return
                }
                if (ActionGuards.blocksTypedSubmit(text, current.imeAction(), editable, current.currentPackage(), current.keyguardLocked())) {
                    refuse(routeMs, started)
                    return
                }
                val ok = current.setText(editable, text)
                deliver(if (ok) "Entered text." else "I couldn't type into that field.", null, routeMs, started, answered = false)
            }
            "scroll" -> {
                val direction = when (call.direction) {
                    "up" -> ScrollDirection.UP
                    "left" -> ScrollDirection.LEFT
                    "right" -> ScrollDirection.RIGHT
                    else -> ScrollDirection.DOWN
                }
                val ok = current.scroll(direction)
                deliver(if (ok) "Scrolling." else "I couldn't scroll.", null, routeMs, started, answered = false)
            }
            "navigate" -> {
                val (action, message) = when (call.target) {
                    "home" -> AccessibilityService.GLOBAL_ACTION_HOME to "Going home."
                    "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS to "Opening recents."
                    "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS to "Opening notifications."
                    else -> AccessibilityService.GLOBAL_ACTION_BACK to "Going back."
                }
                noteSyntheticGesture()
                val ok = current.global(action)
                deliver(if (ok) message else "I couldn't do that.", null, routeMs, started, answered = false)
            }
            else -> deliver("Answer", call.text.orEmpty(), routeMs, started, answered = true)
        }
    }

    private fun pointNode(current: A11yBridge, call: ToolCall): UiNode? {
        val xNorm = call.x ?: return null
        val yNorm = call.y ?: return null
        val (width, height) = current.screenSize()
        if (width <= 0 || height <= 0) return null
        return matcher.hitTest(current.tree(), Coordinates.toPixel(xNorm, width), Coordinates.toPixel(yNorm, height))
    }

    private suspend fun guardScreen(routeMs: Long, started: Long): Boolean {
        val current = bridge ?: return false
        if (interrupt.pausedByTouch) {
            deliver(ActionInterrupt.TOUCH_STATUS, ActionInterrupt.TOUCH_STATUS, routeMs, started, answered = true)
            return true
        }
        if (current.keyguardLocked() || ActionGuards.blockWindow(current.currentPackage(), current.keyguardLocked()) != GuardBlock.NONE) {
            refuse(routeMs, started)
            return true
        }
        val tree = current.tree()
        if (VerificationHandback.detected(tree, current.currentPackage())) {
            deliver(VerificationHandback.STATUS, VerificationHandback.STATUS, routeMs, started, answered = true)
            return true
        }
        val blocked = safety.isSensitivePackage(current.currentPackage()) ||
            withContext(Dispatchers.Default) { current.probeSecure() }
        if (!blocked) return false
        refuse(routeMs, started)
        return true
    }

    /** True when the pending tap or type must be dropped. */
    private fun abortIfInterrupted(current: A11yBridge, beforeHash: String, routeMs: Long, started: Long): Boolean {
        val reason = interrupt.decide(beforeHash, current.fingerprint())
        return when (reason) {
            InterruptReason.NONE -> false
            InterruptReason.STALE_SCREEN -> {
                deliver(ActionInterrupt.STALE_STATUS, ActionInterrupt.STALE_STATUS, routeMs, started, answered = true)
                true
            }
            InterruptReason.USER_TOUCH -> {
                deliver(ActionInterrupt.TOUCH_STATUS, ActionInterrupt.TOUCH_STATUS, routeMs, started, answered = true)
                true
            }
        }
    }

    private fun armSessionCap() {
        sessionCapJob?.cancel()
        val started = sessionStartedAt
        sessionCapJob = scope.launch {
            while (true) {
                delay(1_000)
                if (!listenControl.mayCapture()) return@launch
                if (SessionCap.expired(started, SystemClock.elapsedRealtime())) {
                    stopListening()
                    state.update { it.copy(status = SessionCap.STATUS) }
                    SafeLog.code("session.cap")
                    return@launch
                }
            }
        }
    }

    private fun needBridge(routeMs: Long, started: Long): A11yBridge? {
        val current = bridge
        if (current == null) {
            val text = "Turn on the VoxAI accessibility service for that."
            deliver(text, text, routeMs, started, answered = true)
        }
        return current
    }

    private fun refuse(routeMs: Long, started: Long) {
        val text = safety.refusalMessage()
        deliver(text, text, routeMs, started, answered = true)
    }

    private fun deliver(status: String, answer: String?, routeMs: Long, actionStarted: Long, answered: Boolean) {
        if (sessionEpoch.get() != commandEpoch) return
        val actionMs = (SystemClock.elapsedRealtime() - actionStarted).coerceAtLeast(0)
        val label = LatencyReport(routeMs.coerceAtLeast(0), actionMs, answered).label()
        state.update {
            it.copy(
                status = status,
                answer = answer.orEmpty(),
                latencyLabel = label,
                partial = "",
            )
        }
        val spoken = answer ?: status
        if (CommandFeedback.shouldSpeak(spoken)) speech?.speak(spoken)
    }

    /** Status on the pill only. Does not talk over the user. */
    private fun deliverQuiet(status: String, routeMs: Long, actionStarted: Long) {
        if (sessionEpoch.get() != commandEpoch) return
        val actionMs = (SystemClock.elapsedRealtime() - actionStarted).coerceAtLeast(0)
        val label = LatencyReport(routeMs.coerceAtLeast(0), actionMs, answered = true).label()
        state.update {
            it.copy(
                status = status,
                answer = "",
                latencyLabel = label,
                partial = "",
            )
        }
    }

    private fun arm(label: String, action: () -> Unit) {
        ticker?.cancel()
        pending = action
        val now = SystemClock.elapsedRealtime()
        confirmState = machine.reduce(machine.idle(), ConfirmationMachine.Event.Arm(label, now))
        pushConfirm()
        speech?.speak(confirmState.banner)
        val epoch = sessionEpoch.get()
        ticker = scope.launch {
            while (true) {
                delay(100)
                if (epoch != sessionEpoch.get()) return@launch
                confirmState = machine.reduce(confirmState, ConfirmationMachine.Event.Tick(SystemClock.elapsedRealtime()))
                if (confirmState.phase == ConfirmState.Phase.COMMITTED) {
                    val job = pending
                    pending = null
                    confirmState = machine.idle()
                    pushConfirm()
                    job?.invoke()
                    break
                }
                if (confirmState.phase != ConfirmState.Phase.ARMED) {
                    pending = null
                    confirmState = machine.idle()
                    pushConfirm()
                    break
                }
                pushConfirm()
            }
        }
    }

    private fun commit() {
        if (confirmState.phase != ConfirmState.Phase.ARMED) return
        ticker?.cancel()
        val job = pending
        pending = null
        confirmState = machine.idle()
        pushConfirm()
        job?.invoke()
        SafeLog.code("confirm.go")
    }

    private fun cancelConfirmation(flash: Boolean) {
        ticker?.cancel()
        pending = null
        confirmState = machine.idle()
        pushConfirm()
        if (flash) flash()
    }

    private fun pushConfirm() {
        val armed = confirmState.phase == ConfirmState.Phase.ARMED
        state.update {
            it.copy(
                confirming = armed,
                confirmBanner = confirmState.banner,
                confirmFraction = if (armed) confirmState.elapsedFraction else 0f,
            )
        }
    }

    private fun flash() {
        state.update { it.copy(flashToken = it.flashToken + 1) }
    }

    private fun visionFailure(output: String?): String? {
        if (output == null) return "The vision runtime did not return text."
        if (!output.startsWith("vox-error:")) return null
        return when {
            output.contains("no-model") -> "The visual model isn't installed. Commands and labeled buttons still work."
            output.contains("load") -> {
                val native = output.substringAfter(" | ", missingDelimiterValue = "").trim()
                if (native.isBlank()) {
                    "The visual model is stored, but it could not be loaded on this phone. ($output)"
                } else {
                    "The visual model is stored, but it could not be loaded on this phone. $native"
                }
            }
            output.contains("context") -> "That screenshot did not fit in the on-device context."
            output.contains("image") -> "I couldn't read that screenshot."
            output.contains("stopped") -> null
            else -> "The visual model could not run that step."
        }
    }

    private fun publishHardware(nativeStatus: com.voxai.local.vision.NativeStatus, snap: ModelSnapshot) {
        val backend = selectInferenceBackend(nativeRuntime.capabilities(nativeStatus))
        if (nativeStatus.llamaLinked && snap.sico.ready) {
            val paths = models.sicoPaths()
            nativeRuntime.setModels(paths.first, paths.second)
        } else if (nativeStatus.llamaLinked) {
            nativeRuntime.clearModels()
        }
        val inference = when (backend) {
            InferenceBackend.HEXAGON_NPU -> "Hexagon NPU"
            InferenceBackend.OPENCL -> "OpenCL, CPU fallback"
            InferenceBackend.CPU -> "CPU"
            InferenceBackend.NOT_LINKED -> "llama.cpp not linked"
        }
        val ram = when (plan.tier) {
            RamTier.GB_16 -> "16 GB plan · ${plan.threads} threads · context ${plan.contextTokens}"
            RamTier.GB_12 -> "12 GB plan · ${plan.threads} threads · context ${plan.contextTokens}"
        }
        val selected = fluid.select(snap.fluid.complete, SpeechRecognizer.isRecognitionAvailable(app))
        val liveEngine = speech?.activeEngine ?: ActiveSttEngine.NONE
        val stt = when {
            liveEngine == ActiveSttEngine.FLUID -> "Fluid Speech Pro"
            liveEngine == ActiveSttEngine.ANDROID && snap.fluid.complete -> "Android fallback"
            selected == SttBackend.FLUID_ONNX -> "Fluid Speech Pro"
            selected == SttBackend.ANDROID_RECOGNIZER && snap.fluid.complete ->
                "Fluid files stored · Android speech recognizer"
            selected == SttBackend.ANDROID_RECOGNIZER -> "Android speech recognizer"
            else -> "No speech recognizer on this device"
        }
        val diagnostics = EngineDiagnostics(
            micGranted = state.value.micGranted,
            micLevel = state.value.micLevel,
            vadSpeech = state.value.vadSpeech,
            vadLine = state.value.vadLine,
            fluidFilesReady = snap.fluid.complete,
            fluidNativeLoaded = fluid.nativeLoaded,
            activeEngine = when {
                liveEngine != ActiveSttEngine.NONE -> liveEngine
                selected == SttBackend.FLUID_ONNX -> ActiveSttEngine.FLUID
                selected == SttBackend.ANDROID_RECOGNIZER -> ActiveSttEngine.ANDROID
                else -> ActiveSttEngine.NONE
            },
            sttInitOk = liveEngine != ActiveSttEngine.NONE || selected != SttBackend.NONE,
            sttLastError = state.value.sttError,
            visionFilesReady = snap.sico.ready,
            visionBackend = inference,
            visionLastError = state.value.visionError,
        )
        val model = when {
            snap.sico.ready && nativeStatus.llamaLinked -> "Sico-GUI ready"
            snap.sico.ready -> "Sico-GUI files verified · llama.cpp not linked"
            else -> "Visual model not imported"
        }
        state.update {
            it.copy(
                inferenceLine = inference,
                ramLine = ram,
                sttLine = stt,
                sttEngine = diagnostics.sttLine(),
                modelLine = model,
                modelsRevision = it.modelsRevision + 1,
            )
        }
        setup.update { it.copy(activeVision = snap.sico.ready, activeSpeech = snap.fluid.complete) }
    }

    private fun hideOverlayWindows() {
        overlayHost?.hideOverlay()
        drawOverlay?.hide()
        overlayPresence.markDetached()
    }

    private fun showDrawOverlayOrAsk() {
        if (!overlayPresence.mayAttach()) return
        val granted = Settings.canDrawOverlays(app)
        if (granted && presenter().ensureShown()) {
            onOverlayShown(accessibility = false, detail = "application-overlay")
            return
        }
        val choice = OverlayGate.choose(false, false, granted)
        state.update {
            it.copy(
                overlayAttached = false,
                overlayDetail = if (granted) "Not on screen · attach-rejected" else "Allow display over other apps to show the pill",
                askDrawOverlay = true,
                askAccessibility = choice.askAccessibility,
            )
        }
    }

    private fun presenter(): DrawOverlayPresenter {
        return drawOverlay ?: DrawOverlayPresenter(
            app,
            scope,
            state,
            onStart = { startListening() },
            onStop = { stopListening() },
            onClose = { closeOverlay() },
        ).also { drawOverlay = it }
    }

    private fun finishSetup(error: String?, warning: String) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            scope.launch { finishSetup(error, warning) }
            return
        }
        val snap = models.snapshot()
        val nativeStatus = nativeRuntime.prepare(plan)
        publishHardware(nativeStatus, snap)
        if (snap.fluid.complete) speech?.reloadCapture()
        setup.update {
            it.copy(
                busy = false,
                error = error.orEmpty(),
                warning = warning,
                fraction = if (error == null) 1f else it.fraction,
                label = if (error == null) "Installed" else "",
                activeVision = snap.sico.ready,
                activeSpeech = snap.fluid.complete,
            )
        }
        state.update { it.copy(status = error ?: "Model stored.", modelsRevision = it.modelsRevision + 1) }
    }

    private fun displayName(uri: Uri): String {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(0)
                if (!name.isNullOrBlank()) return name
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast('\\').orEmpty()
    }
}
