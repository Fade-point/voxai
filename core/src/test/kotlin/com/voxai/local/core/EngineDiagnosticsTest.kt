package com.voxai.local.core

import com.voxai.local.core.overlay.OverlayDisplay
import com.voxai.local.core.overlay.OverlayPlacement
import com.voxai.local.core.voice.ActiveSttEngine
import com.voxai.local.core.voice.EngineDiagnostics
import com.voxai.local.core.voice.EngineSelfTest
import com.voxai.local.core.voice.FluidAsrConfig
import com.voxai.local.core.voice.FluidFailureStage
import com.voxai.local.core.voice.FluidListenPhase
import com.voxai.local.core.voice.FluidModelLifecycle
import com.voxai.local.core.voice.FluidPumpCleanup
import com.voxai.local.core.voice.SelfTestCheck
import com.voxai.local.core.voice.SessionListenStart
import com.voxai.local.core.voice.SttFallback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineDiagnosticsTest {
    private val cover = OverlayDisplay(
        widthPx = 1248,
        heightPx = 1972,
        density = 2.5f,
        statusBarPx = 80,
        cutoutTopPx = 96,
        cutoutLeftPx = 0,
        cutoutRightPx = 0,
        cutoutBottomPx = 0,
        navigationBarPx = 48,
    )

    private val inner = OverlayDisplay(
        widthPx = 2448,
        heightPx = 1848,
        density = 2.25f,
        statusBarPx = 72,
        cutoutTopPx = 40,
        cutoutLeftPx = 24,
        cutoutRightPx = 24,
        cutoutBottomPx = 0,
        navigationBarPx = 36,
    )

    @Test
    fun fluidFailureFallsBackToAndroidAndKeepsTheReason() {
        assertEquals(ActiveSttEngine.ANDROID, SttFallback.afterFluidFailure(androidAvailable = true))
        assertEquals(ActiveSttEngine.NONE, SttFallback.afterFluidFailure(androidAvailable = false))
        val notice = SttFallback.notice("UnsatisfiedLinkError: sherpa-onnx-jni")
        assertTrue(notice.contains("UnsatisfiedLinkError"))
        assertTrue(notice.contains("Android speech recognition"))
        assertEquals(
            "Fluid Speech Pro failed. Using Android speech recognition.",
            SttFallback.notice("  "),
        )
    }

    @Test
    fun diagnosticsSurfaceMicVadSttAndVisionErrors() {
        val idle = EngineDiagnostics(micGranted = true, micLevel = 0.42f, vadSpeech = true)
        assertTrue(idle.micVadLine().contains("Mic allowed"))
        assertTrue(idle.micVadLine().contains("RMS 42%"))
        assertTrue(idle.micVadLine().contains("VAD speech"))

        val failed = idle.copy(
            fluidFilesReady = true,
            fluidNativeLoaded = true,
            activeEngine = ActiveSttEngine.ANDROID,
            sttInitOk = false,
            sttLastError = "Fluid encoder weights missing",
            visionFilesReady = true,
            visionBackend = "OpenCL, CPU fallback",
            visionLastError = "The visual model could not be loaded on this phone.",
        )
        assertTrue(failed.sttLine().contains("Android fallback"))
        assertTrue(failed.sttLine().contains("Fluid encoder weights missing"))
        assertTrue(failed.visionLine().contains("Sico-GUI-4B ready"))
        assertTrue(failed.visionLine().contains("could not be loaded"))
        assertEquals("Fluid encoder weights missing", failed.overlayCue())
        assertEquals(
            "The visual model could not be loaded on this phone.",
            failed.copy(sttLastError = "").overlayCue(),
        )
    }

    @Test
    fun selfTestReportListsPassAndFailDetails() {
        val checks = listOf(
            SelfTestCheck("Fluid files", true, "seven files trusted"),
            SelfTestCheck("STT probe", false, "OfflineRecognizer failed to create"),
            SelfTestCheck("Vision files", true, "GGUF and mmproj trusted"),
        )
        val report = EngineSelfTest.report(checks)
        assertTrue(report.contains("PASS · Fluid files: seven files trusted"))
        assertTrue(report.contains("FAIL · STT probe: OfflineRecognizer failed to create"))
        assertFalse(EngineSelfTest.allPassed(checks))
        assertTrue(EngineSelfTest.allPassed(checks.filter { it.passed }))
        assertEquals("Self-test did not run.", EngineSelfTest.report(emptyList()))
    }

    @Test
    fun expandCentersHorizontallyAndCollapseRestoresCompactPosition() {
        for (display in listOf(cover, inner)) {
            val compact = OverlayPlacement.center(display, 180, 140, collapsed = true)
            val expandedWidth = 820
            val expandedHeight = 220
            val expanded = OverlayPlacement.expandCentered(
                display,
                expandedWidth,
                expandedHeight,
                currentY = compact.y,
            )
            val frameLeft = display.cutoutLeftPx
            val frameRight = display.widthPx - display.cutoutRightPx
            val expectedX = frameLeft + ((frameRight - frameLeft - expanded.widthPx) / 2)
            assertEquals(expectedX, expanded.x)
            assertEquals(compact.y, expanded.y)
            assertTrue(OverlayPlacement.fullyVisible(display, expanded))
            assertTrue(expanded.x + expanded.widthPx <= frameRight)
            assertTrue(expanded.x >= frameLeft)

            val draggedCompactX = compact.x + 90
            val restored = OverlayPlacement.restoreCollapsed(
                display,
                compactX = draggedCompactX,
                compactY = compact.y + 40,
                measuredWidth = compact.widthPx,
                measuredHeight = compact.heightPx,
            )
            assertEquals(draggedCompactX, restored.x)
            assertEquals(compact.y + 40, restored.y)
            assertTrue(OverlayPlacement.fullyVisible(display, restored))

            val clamped = OverlayPlacement.restoreCollapsed(
                display,
                compactX = display.widthPx + 400,
                compactY = -80,
                measuredWidth = compact.widthPx,
                measuredHeight = compact.heightPx,
            )
            assertTrue(OverlayPlacement.fullyVisible(display, clamped))
            assertTrue(clamped.x + clamped.widthPx <= frameRight)
        }
    }

    @Test
    fun listeningStatusIsSetBeforeStartSoEngineNoticeIsPreserved() {
        val started = SessionListenStart.listeningSnapshot()
        assertTrue(started.listening)
        assertEquals("Listening", started.status)
        assertEquals("", started.partial)

        val notice = SttFallback.notice("fluid.load · IllegalArgumentException: failed to create native OfflineRecognizer")
        val preserved = SessionListenStart.afterNotice(started, notice)
        assertEquals(notice, preserved.status)
        assertTrue(preserved.listening)

        val overwritten = started.copy(status = SessionListenStart.LISTENING_STATUS)
        assertEquals("Listening", overwritten.status)
        assertTrue(preserved.status != overwritten.status)
    }

    @Test
    fun fluidUses128FeatureDimAndFourThreadsWithLivePhases() {
        assertEquals(128, FluidAsrConfig.FEATURE_DIM)
        assertEquals(4, FluidAsrConfig.NUM_THREADS)
        assertEquals(16_000, FluidAsrConfig.SAMPLE_RATE)
        assertEquals(
            listOf(
                "Loading Fluid Speech Pro…",
                "Listening",
                "Hearing speech…",
                "Transcribing…",
            ),
            listOf(
                FluidListenPhase.LOADING.label,
                FluidListenPhase.LISTENING.label,
                FluidListenPhase.HEARING.label,
                FluidListenPhase.TRANSCRIBING.label,
            ),
        )
    }

    @Test
    fun pumpFailureAlwaysCleansAudioAndFallsBackWithStageNotice() {
        assertTrue(FluidPumpCleanup.shouldReleaseAudioRecord())
        assertEquals(ActiveSttEngine.ANDROID, FluidPumpCleanup.fallbackAfterPumpFailure(androidAvailable = true))
        val load = FluidFailureStage.notice(FluidFailureStage.LOAD, "UnsatisfiedLinkError", "sherpa-onnx-jni")
        val vad = FluidFailureStage.notice(FluidFailureStage.VAD, "RuntimeException", "acceptWaveform failed")
        val decode = FluidFailureStage.notice(FluidFailureStage.DECODE, "IllegalStateException", "decode failed")
        assertTrue(load.startsWith("fluid.load"))
        assertTrue(vad.startsWith("fluid.vad"))
        assertTrue(decode.startsWith("fluid.decode"))
        assertTrue(SttFallback.notice(load).contains("Android speech recognition"))
        assertEquals("fluid.decode · decode returned empty text", FluidFailureStage.emptyDecodeNotice())
    }

    @Test
    fun modelReleaseWaitsForLoadAndDecodeAndStaleCallbacksAreDropped() {
        val life = FluidModelLifecycle()
        val loadGen = life.beginStart()
        life.beginEnsure()
        assertTrue(life.loading)
        assertFalse(life.canReleaseModels())

        val paused = life.pause()
        assertFalse(life.loadLive(loadGen))
        assertFalse(life.callbackLive(loadGen))
        assertFalse(life.canReleaseModels())

        life.endEnsure(loadGen)
        assertFalse(life.loading)
        assertTrue(life.canReleaseModels())

        val next = life.beginStart()
        life.beginEnsure()
        life.endEnsure(next)
        assertTrue(life.beginDecode())
        assertFalse(life.canReleaseModels())
        assertTrue(life.callbackLive(next))

        life.requestRelease()
        assertFalse(life.callbackLive(next))
        assertFalse(life.canReleaseModels())
        life.endDecode()
        assertTrue(life.canReleaseModels())
        assertTrue(paused != next)
    }
}
