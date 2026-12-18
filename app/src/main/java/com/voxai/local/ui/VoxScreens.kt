package com.voxai.local.ui

import android.app.Activity
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import kotlinx.coroutines.flow.collect
import com.voxai.local.core.fold.FoldDecision
import com.voxai.local.core.fold.FoldLayout
import com.voxai.local.core.fold.Hinge
import com.voxai.local.core.fold.HingeOrientation
import com.voxai.local.core.fold.HingeState
import com.voxai.local.core.fold.PaneMode
import com.voxai.local.core.fold.Posture
import com.voxai.local.core.model.ModelKind
import com.voxai.local.core.theme.ThemeMode
import com.voxai.local.data.ModelSnapshot
import com.voxai.local.ui.theme.ThemeSelector
import com.voxai.local.ui.theme.VoxOutlinedButton
import com.voxai.local.ui.theme.VoxPrimaryButton
import com.voxai.local.ui.theme.VoxTextButton
import com.voxai.local.ui.theme.voxFieldColors

/** Callbacks from the home screen into [com.voxai.local.MainActivity]. */
data class HomeActions(
    val onToggleListen: () -> Unit,
    val onSubmit: (String) -> Unit,
    val onOpenModels: () -> Unit,
    val onAccessibility: () -> Unit,
    val onOverlay: () -> Unit,
    val onPermissions: () -> Unit,
    val onBrightness: () -> Unit,
    val onRestricted: () -> Unit,
    val onResetGuide: () -> Unit,
)

/**
 * Fold decision for this window.
 *
 * [tick] changes on configuration so a fold recomputes width and the hinge
 * without recreating the activity. The rules themselves are [com.voxai.local.core.fold.FoldLayout].
 */
@Composable
fun rememberFoldDecision(tick: Int): FoldDecision {
    val activity = LocalContext.current as Activity
    val config = LocalConfiguration.current
    val layoutInfo by produceState(initialValue = WindowLayoutInfo(emptyList()), activity, tick) {
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect { value = it }
    }
    val feature = layoutInfo.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
    val hinge = feature?.let {
        Hinge(
            orientation = if (it.orientation == FoldingFeature.Orientation.HORIZONTAL) {
                HingeOrientation.HORIZONTAL
            } else {
                HingeOrientation.VERTICAL
            },
            state = if (it.state == FoldingFeature.State.HALF_OPENED) HingeState.HALF_OPENED else HingeState.FLAT,
            separating = it.isSeparating,
        )
    }
    return FoldLayout.decide(config.screenWidthDp, config.screenHeightDp, hinge)
}

/** One-line posture label under the title. */
fun FoldDecision.describe(): String = when (paneMode) {
    PaneMode.SINGLE -> "Cover · single column"
    PaneMode.TWO_PANE -> if (posture == Posture.BOOK) "Book · two panes" else "Unfolded · two panes"
    PaneMode.TABLETOP -> "Tabletop · split"
}

/**
 * Home screen. One column on the cover, two panes unfolded or in book posture,
 * and a vertical split in tabletop posture. The theme control is on every layout.
 */
@Composable
fun VoxHome(
    state: VoxUiState,
    posture: FoldDecision,
    actions: HomeActions,
    themeMode: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(scheme.background, scheme.surfaceContainerLow))),
    ) {
        when (posture.paneMode) {
            PaneMode.SINGLE -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Header(posture)
                ThemeCard(themeMode, onTheme)
                ListenCard(state, actions)
                CommandCard(actions)
                StatusCard(state, actions)
                SafetyCard()
            }
            PaneMode.TWO_PANE -> Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Header(posture)
                    ListenCard(state, actions)
                    CommandCard(actions)
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    ThemeCard(themeMode, onTheme)
                    StatusCard(state, actions)
                    SafetyCard()
                }
            }
            PaneMode.TABLETOP -> Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Header(posture)
                    ThemeCard(themeMode, onTheme)
                    StatusCard(state, actions)
                }
                Spacer(Modifier.height(28.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    ListenCard(state, actions)
                    CommandCard(actions)
                }
            }
        }
    }
}

@Composable
private fun Header(posture: FoldDecision) {
    val scheme = MaterialTheme.colorScheme
    Column {
        Text("VoxAI", style = MaterialTheme.typography.headlineLarge, color = scheme.onSurface)
        Text(
            "On this phone · ${posture.describe()}",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ThemeCard(mode: ThemeMode, onTheme: (ThemeMode) -> Unit) {
    SoftCard {
        ThemeSelector(mode = mode, onSelect = onTheme)
    }
}

@Composable
private fun ListenCard(state: VoxUiState, actions: HomeActions) {
    val scheme = MaterialTheme.colorScheme
    val scale by animateFloatAsState(
        targetValue = if (state.listening) 1.03f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
        label = "listen",
    )
    SoftCard {
        Text(
            if (state.listening) "Listening" else "Ready when you are",
            style = MaterialTheme.typography.titleLarge,
            color = scheme.onSurface,
        )
        if (state.partial.isNotBlank() || state.transcript.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                state.partial.ifBlank { state.transcript },
                style = MaterialTheme.typography.bodyLarge,
                color = scheme.onSurface,
            )
        }
        if (state.latencyLabel.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                state.latencyLabel,
                color = scheme.onPrimaryContainer,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .background(scheme.primaryContainer, RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        if (state.status.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(state.status, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
        if (state.confirming) {
            Spacer(Modifier.height(10.dp))
            Text(
                state.confirmBanner,
                color = scheme.onTertiaryContainer,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(scheme.tertiaryContainer, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { state.confirmFraction },
                modifier = Modifier.fillMaxWidth(),
                color = scheme.primary,
                trackColor = scheme.surfaceContainerHighest,
            )
        }
        if (state.answer.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(state.answer, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
        }
        Spacer(Modifier.height(14.dp))
        VoxPrimaryButton(
            text = if (state.listening) "Stop listening" else "Listen",
            onClick = actions.onToggleListen,
            modifier = Modifier.fillMaxWidth().scale(scale),
            shape = RoundedCornerShape(24.dp),
        )
    }
}

@Composable
private fun CommandCard(actions: HomeActions) {
    val scheme = MaterialTheme.colorScheme
    var draft by rememberSaveable { mutableStateOf("") }
    SoftCard {
        Text("Try a command", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("open Clock, scroll down, where is search", color = scheme.onSurfaceVariant) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                if (draft.isNotBlank()) {
                    actions.onSubmit(draft)
                    draft = ""
                }
            }),
            shape = RoundedCornerShape(18.dp),
            colors = voxFieldColors(),
        )
        Spacer(Modifier.height(8.dp))
        VoxPrimaryButton(
            text = "Run",
            onClick = {
                if (draft.isNotBlank()) {
                    actions.onSubmit(draft)
                    draft = ""
                }
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
        )
    }
}

@Composable
private fun StatusCard(state: VoxUiState, actions: HomeActions) {
    val scheme = MaterialTheme.colorScheme
    SoftCard {
        Text("On device", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
        Spacer(Modifier.height(8.dp))
        StatusLine("Speech", state.sttLine)
        StatusLine("Vision", state.modelLine)
        StatusLine("Runtime", state.inferenceLine)
        StatusLine("Memory", state.ramLine.ifBlank { "Reading this phone" })
        StatusLine("Accessibility", if (state.accessibilityOn) "On" else "Off")
        StatusLine("Microphone", if (state.micGranted) "Allowed" else "Needed")
        StatusLine("Overlay", if (state.overlayGranted) "Allowed" else "Optional")
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!state.accessibilityOn) VoxTextButton("Accessibility", actions.onAccessibility)
            if (!state.micGranted) VoxTextButton("Microphone", actions.onPermissions)
        }
        VoxTextButton("Local models", actions.onOpenModels)
        VoxTextButton("Overlay permission", actions.onOverlay)
        VoxTextButton("Allow brightness", actions.onBrightness)
        VoxTextButton("Restricted settings", actions.onRestricted)
        VoxTextButton("Show setup again", actions.onResetGuide)
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            color = scheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SafetyCard() {
    val scheme = MaterialTheme.colorScheme
    SoftCard {
        Text("Safety", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
        Spacer(Modifier.height(6.dp))
        Text(
            "Payments, banking, wallets, passwords, PINs, and OTP fields are never touched. Send, post, delete, and submit wait five seconds. Say stop, tap Stop, or touch the screen to cancel. Say go to continue.",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurface,
        )
    }
}

@Composable
private fun SoftCard(content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = scheme.surfaceContainerHigh,
            contentColor = scheme.onSurface,
            disabledContainerColor = scheme.surfaceVariant,
            disabledContentColor = scheme.onSurface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(18.dp), content = { content() })
    }
}

private data class GuideStep(val title: String, val body: String)

private val guide = listOf(
    GuideStep(
        "Voice, on this phone",
        "VoxAI is a local voice controller for your Galaxy Z Fold. Nothing is uploaded. Fast commands and Android speech work as soon as you finish setup. The large visual model is optional and stays in app-private storage.",
    ),
    GuideStep(
        "Allow restricted settings",
        "Android blocks accessibility for sideloaded apps until you allow restricted settings. Open VoxAI's App info, tap the menu, then Allow restricted settings. Come back when that switch is on.",
    ),
    GuideStep(
        "Accessibility service",
        "Turn on VoxAI in Accessibility settings. That lets the floating pill, taps, typing, and scrolling work. The service does not read payment, banking, wallet, or password screens.",
    ),
    GuideStep(
        "Overlay",
        "The pill is drawn as an accessibility overlay. Also allow Display over other apps so the tap ripple and highlight can fall back if the accessibility window is unavailable.",
    ),
    GuideStep(
        "Microphone",
        "Listening uses the microphone only while the session is running. Android's offline recognizer is preferred. You can also type a command if speech isn't available yet.",
    ),
    GuideStep(
        "Notifications",
        "A quiet ongoing notification keeps the listener alive and has a Stop action. Allow notifications so that Stop button is visible in the shade.",
    ),
    GuideStep(
        "Local models, when you want them",
        "Import a Sico-GUI-4B Q4_K_M GGUF and its mmproj f16 file from Files. Fluid Speech Pro int8 ONNX (encoder, decoder, joiner, tokens) can replace Android speech later. You can skip this and use voice control now.",
    ),
    GuideStep(
        "You're set",
        "Fold and unfold freely. The cover screen stays a single column. The inner screen opens two panes, and tabletop mode splits above the hinge. Say stop at any time.",
    ),
)

/** Eight-step setup guide. Restricted settings, accessibility, overlay, and the microphone are opened from here. */
@Composable
fun VoxOnboarding(
    step: Int,
    state: VoxUiState,
    onStep: (Int) -> Unit,
    onFinish: () -> Unit,
    onRestricted: () -> Unit,
    onAccessibility: () -> Unit,
    onOverlay: () -> Unit,
    onPermissions: () -> Unit,
    themeMode: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val page = guide[step.coerceIn(0, guide.lastIndex)]
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.background)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        Text("Setup", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
        Spacer(Modifier.height(12.dp))
        ThemeSelector(mode = themeMode, onSelect = onTheme, showDescription = false)
        Spacer(Modifier.height(16.dp))
        LinearProgressIndicator(
            progress = { (step + 1f) / guide.size },
            modifier = Modifier.fillMaxWidth(),
            color = scheme.primary,
            trackColor = scheme.surfaceContainerHighest,
        )
        Spacer(Modifier.height(22.dp))
        Text(page.title, style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
        Spacer(Modifier.height(12.dp))
        Text(page.body, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
        Spacer(Modifier.height(18.dp))
        when (step) {
            1 -> VoxPrimaryButton(
                text = "Open app info",
                onClick = onRestricted,
                modifier = Modifier.fillMaxWidth(),
            )
            2 -> VoxPrimaryButton(
                text = if (state.accessibilityOn) "Accessibility is on" else "Open accessibility",
                onClick = onAccessibility,
                modifier = Modifier.fillMaxWidth(),
            )
            3 -> VoxPrimaryButton(
                text = if (state.overlayGranted) "Overlay allowed" else "Allow overlay",
                onClick = onOverlay,
                modifier = Modifier.fillMaxWidth(),
            )
            4, 5 -> VoxPrimaryButton(
                text = if (state.micGranted) "Microphone allowed" else "Allow microphone and notifications",
                onClick = onPermissions,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(12.dp))
        VoxPrimaryButton(
            text = if (step == guide.lastIndex) "Start using VoxAI" else "Continue",
            onClick = { if (step == guide.lastIndex) onFinish() else onStep(step + 1) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (step > 0) {
            VoxTextButton("Back", { onStep(step - 1) }, Modifier.fillMaxWidth())
        }
    }
}

/**
 * Import and delete the six local model slots.
 *
 * [onImport] receives the optional expected SHA-256 from the text field. The
 * field is not cleared between rows, so one hash applies to the next import.
 */
@Composable
fun VoxModels(
    snapshot: ModelSnapshot,
    importing: Boolean,
    note: String,
    onImport: (ModelKind, String) -> Unit,
    onDelete: (ModelKind) -> Unit,
    onBack: () -> Unit,
    themeMode: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var expected by rememberSaveable { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.background)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Local models", style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
        Text(note, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        ThemeSelector(mode = themeMode, onSelect = onTheme, showDescription = false)
        OutlinedTextField(
            value = expected,
            onValueChange = { expected = it.trim() },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Optional SHA-256", color = scheme.onSurfaceVariant) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            colors = voxFieldColors(),
        )
        snapshot.rows.forEach { row ->
            SoftCard {
                Text(row.title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Text(
                    if (row.trusted) {
                        "${row.bytes / 1_000_000} MB · ${row.sha256.take(12)}"
                    } else if (row.present) {
                        "Stored, waiting for verification"
                    } else {
                        "Not imported"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VoxPrimaryButton(
                        text = "Import",
                        onClick = { onImport(row.kind, expected) },
                        enabled = !importing,
                        shape = RoundedCornerShape(16.dp),
                    )
                    if (row.present) {
                        VoxOutlinedButton(
                            text = "Remove",
                            onClick = { onDelete(row.kind) },
                            shape = RoundedCornerShape(16.dp),
                        )
                    }
                }
            }
        }
        VoxTextButton("Back", onBack)
    }
}

/** One line combining the model, runtime, and speech status for the models screen. */
@Composable
fun rememberModelNote(state: VoxUiState): String {
    return remember(state.modelLine, state.inferenceLine, state.sttLine) {
        "${state.modelLine}. ${state.inferenceLine}. ${state.sttLine}."
    }
}
