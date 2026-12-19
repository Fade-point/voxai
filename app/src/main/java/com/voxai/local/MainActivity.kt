package com.voxai.local

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import com.voxai.local.core.safety.PrivacyNotice
import com.voxai.local.core.theme.ThemeMode
import com.voxai.local.core.theme.VoxPalettes
import com.voxai.local.core.theme.isSystemDark
import com.voxai.local.data.OnboardingStore
import com.voxai.local.data.ThemeStore
import com.voxai.local.ui.HomeActions
import com.voxai.local.ui.VoxHome
import com.voxai.local.ui.VoxModels
import com.voxai.local.ui.VoxOnboarding
import com.voxai.local.ui.VoxDiagnostics
import com.voxai.local.ui.VoxSettings
import com.voxai.local.ui.VoxShell
import com.voxai.local.ui.VoxTab
import com.voxai.local.ui.rememberFoldDecision
import com.voxai.local.ui.rememberModelNote
import com.voxai.local.ui.theme.VoxTheme

/**
 * Setup, home, and model screens.
 *
 * Fold and night-mode changes are listed in `configChanges`, so this activity is not
 * recreated when the phone folds or the system theme changes. [onConfigurationChanged]
 * bumps a tick that recomputes the pane mode and the system night bit. Listening is
 * started on [com.voxai.local.runtime.VoxRuntime], not stored in this activity.
 */
class MainActivity : ComponentActivity() {
    private val runtime by lazy { (application as VoxApp).runtime }
    private val store by lazy { OnboardingStore(this) }
    private val themeStore by lazy { ThemeStore(this) }
    private val configTick = mutableIntStateOf(0)
    private var guideDone by mutableStateOf(false)
    private var tutorialReplay by mutableStateOf(false)
    private var step by mutableIntStateOf(0)
    private var themeMode by mutableStateOf(ThemeMode.SYSTEM)

    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!uris.isNullOrEmpty()) {
            uris.forEach { uri ->
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
            runtime.importLocals(uris)
        }
    }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        runtime.refreshSignals()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        guideDone = store.isDone()
        themeMode = themeStore.current()
        paintWindow(themeMode.resolveDark(isSystemDark(resources.configuration.uiMode)))
        setContent {
            val context = LocalContext.current
            val configurationTick = configTick.intValue
            val systemDark = remember(configurationTick) {
                isSystemDark(context.resources.configuration.uiMode)
            }
            val state by runtime.state.collectAsState()
            val setup by runtime.setup.collectAsState()
            val posture = rememberFoldDecision(configurationTick)
            val revision = state.modelsRevision
            val snapshot = remember(revision) { runtime.snapshot() }
            var tabName by rememberSaveable { mutableStateOf(VoxTab.HOME.name) }
            val tab = VoxTab.entries.firstOrNull { it.name == tabName } ?: VoxTab.HOME
            var showAccessibilityNotice by rememberSaveable { mutableStateOf(false) }
            val requestAccessibility = { showAccessibilityNotice = true }
            DisposableEffect(themeStore) {
                val stop = themeStore.listen { themeMode = it }
                onDispose { stop() }
            }
            val onTheme: (ThemeMode) -> Unit = { selected ->
                themeStore.update(selected)
                themeMode = selected
            }
            val actions = HomeActions(
                onToggleListen = {
                    if (state.listening) {
                        runtime.stopListening()
                    } else {
                        if (!state.micGranted || !state.notificationsGranted) askPermissions()
                        runtime.startListening()
                    }
                },
                onSubmit = { runtime.submitUtterance(it) },
                onOpenModels = { tabName = VoxTab.MODELS.name },
                onAccessibility = requestAccessibility,
                onOverlay = { open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri()) },
                onPermissions = { askPermissions() },
                onBrightness = { open(Settings.ACTION_MANAGE_WRITE_SETTINGS, packageUri()) },
                onRestricted = { open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()) },
                onResetGuide = {
                    store.setDone(false)
                    step = 0
                    tutorialReplay = false
                    guideDone = false
                },
                onHideOverlay = { runtime.hideOverlay() },
                onInstallFluid = {
                    tabName = VoxTab.MODELS.name
                    runtime.installRecommended()
                },
                onViewTutorial = {
                    step = 0
                    tutorialReplay = true
                },
                onSelfTest = { runtime.runSelfTest() },
            )
            VoxTheme(mode = themeMode, systemDark = systemDark) {
                if (showAccessibilityNotice) {
                    AlertDialog(
                        onDismissRequest = { showAccessibilityNotice = false },
                        title = { Text(PrivacyNotice.TITLE) },
                        text = { Text(PrivacyNotice.BODY) },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showAccessibilityNotice = false
                                    open(Settings.ACTION_ACCESSIBILITY_SETTINGS, null)
                                },
                            ) { Text(PrivacyNotice.CONTINUE) }
                        },
                        dismissButton = {
                            TextButton(onClick = { showAccessibilityNotice = false }) {
                                Text(PrivacyNotice.CANCEL)
                            }
                        },
                    )
                }
                Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                    if (!guideDone || tutorialReplay) {
                        VoxOnboarding(
                            step = step,
                            state = state,
                            setup = setup,
                            posture = posture,
                            replay = tutorialReplay && guideDone,
                            onStep = { step = it },
                            onFinish = {
                                if (!guideDone) {
                                    store.setDone(true)
                                    guideDone = true
                                }
                                tutorialReplay = false
                                step = 0
                            },
                            onClose = {
                                tutorialReplay = false
                                step = 0
                            },
                            onRestricted = { open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()) },
                            onAccessibility = requestAccessibility,
                            onOverlay = { open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri()) },
                            onPermissions = { askPermissions() },
                            onInstall = { runtime.installRecommended() },
                            onCancelInstall = { runtime.cancelSetup() },
                            themeMode = themeMode,
                            onTheme = onTheme,
                        )
                    } else {
                        VoxShell(
                            tab = tab,
                            onTab = { tabName = it.name },
                            onViewTutorial = {
                                step = 0
                                tutorialReplay = true
                            },
                        ) {
                            when (tab) {
                                VoxTab.HOME -> VoxHome(
                                    state = state,
                                    setup = setup,
                                    posture = posture,
                                    actions = actions,
                                    themeMode = themeMode,
                                    onTheme = onTheme,
                                )
                                VoxTab.MODELS -> VoxModels(
                                    snapshot = snapshot,
                                    setup = setup,
                                    posture = posture,
                                    importing = state.importing,
                                    note = rememberModelNote(state),
                                    onInstall = { runtime.installRecommended() },
                                    onCancelInstall = { runtime.cancelSetup() },
                                    onSearch = { runtime.searchModels(it) },
                                    onDownload = { runtime.downloadAlternative(it) },
                                    onImport = { picker.launch(arrayOf("*/*")) },
                                    onDelete = { runtime.deleteModel(it) },
                                    onBack = null,
                                )
                                VoxTab.SETTINGS -> VoxSettings(
                                    themeMode = themeMode,
                                    onTheme = onTheme,
                                    onViewTutorial = {
                                        step = 0
                                        tutorialReplay = true
                                    },
                                )
                                VoxTab.DIAGNOSTICS -> VoxDiagnostics(
                                    state = state,
                                    actions = actions,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        runtime.refreshSignals()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        configTick.intValue++
    }

    private fun paintWindow(dark: Boolean) {
        val background = if (dark) VoxPalettes.dark.background else VoxPalettes.light.background
        window.decorView.setBackgroundColor(background)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }

    private fun askPermissions() {
        permissions.launch(
            arrayOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS,
            ),
        )
    }

    private fun packageUri(): Uri = Uri.fromParts("package", packageName, null)

    private fun open(action: String, data: Uri?) {
        val intent = Intent(action)
        if (data != null) intent.data = data
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
    }
}
