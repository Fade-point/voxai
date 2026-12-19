package com.voxai.local.ui

import android.app.Activity
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import kotlinx.coroutines.flow.collect
import com.voxai.local.core.catalog.GATED_MESSAGE
import com.voxai.local.core.catalog.formatStorage
import com.voxai.local.core.fold.AppSection
import com.voxai.local.core.fold.FoldDecision
import com.voxai.local.core.fold.FoldLayout
import com.voxai.local.core.fold.Hinge
import com.voxai.local.core.fold.HingeOrientation
import com.voxai.local.core.fold.HingeState
import com.voxai.local.core.fold.PaneMode
import com.voxai.local.core.fold.Posture
import com.voxai.local.core.fold.TopBarChrome
import com.voxai.local.core.model.ModelKind
import com.voxai.local.core.safety.PrivacyNotice
import com.voxai.local.core.theme.ThemeMode
import com.voxai.local.core.tutorial.TutorialGuide
import com.voxai.local.core.tutorial.TutorialStepId
import com.voxai.local.core.tutorial.TutorialTone
import com.voxai.local.data.ModelSnapshot
import com.voxai.local.ui.theme.ThemeSelector
import com.voxai.local.ui.theme.VoxOutlinedButton
import com.voxai.local.ui.theme.VoxPrimaryButton
import com.voxai.local.ui.theme.VoxStopButton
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
    val onHideOverlay: () -> Unit,
    val onInstallFluid: () -> Unit,
    val onViewTutorial: () -> Unit,
    val onSelfTest: () -> Unit,
)

/** Destinations opened from the top-corner hamburger. */
enum class VoxTab {
    HOME,
    MODELS,
    SETTINGS,
    DIAGNOSTICS,
}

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

/** One-line posture label used only by the home page body, never by the top bar. */
fun FoldDecision.describe(): String = when (paneMode) {
    PaneMode.SINGLE -> "Cover · single column"
    PaneMode.TWO_PANE -> if (posture == Posture.BOOK) "Book · two panes" else "Unfolded · two panes"
    PaneMode.TABLETOP -> "Tabletop · split"
}

/**
 * Top app bar with a top-right hamburger. The selected section is owned by the
 * caller so a fold keeps it. Cover and inner screen use the same chrome.
 * The bar shows the section title only; fold posture stays in the layout.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoxShell(
    tab: VoxTab,
    onTab: (VoxTab) -> Unit,
    onViewTutorial: () -> Unit,
    content: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val bar = TopBarChrome.state(tab.section())
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        containerColor = scheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(bar.title, color = scheme.onSurface)
                },
                actions = {
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(
                                Icons.Filled.Menu,
                                contentDescription = "Open menu",
                                tint = scheme.onSurface,
                            )
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                        ) {
                            VoxTab.entries.forEach { item ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            item.label(),
                                            color = if (tab == item) scheme.primary else scheme.onSurface,
                                        )
                                    },
                                    leadingIcon = {
                                        IconBadge(
                                            icon = item.icon(),
                                            tint = item.tint(scheme.primary, scheme.secondary, scheme.tertiary, scheme.error),
                                            container = item.container(
                                                scheme.primaryContainer,
                                                scheme.secondaryContainer,
                                                scheme.tertiaryContainer,
                                                scheme.errorContainer,
                                            ),
                                        )
                                    },
                                    onClick = {
                                        menuOpen = false
                                        onTab(item)
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(TutorialGuide.VIEW_TUTORIAL, color = scheme.onSurface)
                                },
                                leadingIcon = {
                                    IconBadge(
                                        icon = Icons.Filled.Info,
                                        tint = scheme.primary,
                                        container = scheme.primaryContainer,
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    onViewTutorial()
                                },
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = scheme.surfaceContainerLow,
                    titleContentColor = scheme.onSurface,
                    actionIconContentColor = scheme.onSurface,
                ),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) { content() }
    }
}

private fun VoxTab.section(): AppSection = when (this) {
    VoxTab.HOME -> AppSection.HOME
    VoxTab.MODELS -> AppSection.MODELS
    VoxTab.SETTINGS -> AppSection.SETTINGS
    VoxTab.DIAGNOSTICS -> AppSection.DIAGNOSTICS
}

private fun VoxTab.label(): String = TopBarChrome.title(section())

private fun VoxTab.icon(): ImageVector = when (this) {
    VoxTab.HOME -> Icons.Filled.Home
    VoxTab.MODELS -> Icons.Filled.Star
    VoxTab.SETTINGS -> Icons.Filled.Settings
    VoxTab.DIAGNOSTICS -> Icons.Filled.Info
}

private fun VoxTab.tint(primary: Color, secondary: Color, tertiary: Color, error: Color): Color = when (this) {
    VoxTab.HOME -> primary
    VoxTab.MODELS -> secondary
    VoxTab.SETTINGS -> tertiary
    VoxTab.DIAGNOSTICS -> error
}

private fun VoxTab.container(primary: Color, secondary: Color, tertiary: Color, error: Color): Color = when (this) {
    VoxTab.HOME -> primary
    VoxTab.MODELS -> secondary
    VoxTab.SETTINGS -> tertiary
    VoxTab.DIAGNOSTICS -> error
}

/**
 * Home screen. One column on the cover, two panes unfolded or in book posture,
 * and a vertical split in tabletop posture. Start and Stop live on the hero card.
 */
@Composable
fun VoxHome(
    state: VoxUiState,
    setup: ModelSetupUi,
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
                FluidPromptCard(setup, actions)
                ListenCard(state, setup, actions)
                CommandCard(actions)
                StatusCard(state, actions)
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
                    FluidPromptCard(setup, actions)
                    ListenCard(state, setup, actions)
                    CommandCard(actions)
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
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
                    FluidPromptCard(setup, actions)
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
                    ListenCard(state, setup, actions)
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
private fun FluidPromptCard(setup: ModelSetupUi, actions: HomeActions) {
    if (setup.activeSpeech) return
    val scheme = MaterialTheme.colorScheme
    SoftCard {
        Text(
            "Install Fluid Speech Pro for 100% local, zero-beep voice recognition",
            style = MaterialTheme.typography.titleMedium,
            color = scheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Android speech still works. Fluid stays on this phone and does not play the system mic cue.",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        VoxPrimaryButton(
            text = if (setup.busy) "Downloading…" else "Install Fluid Speech Pro",
            onClick = actions.onInstallFluid,
            enabled = !setup.busy,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
        )
    }
}

@Composable
private fun ListenCard(state: VoxUiState, setup: ModelSetupUi, actions: HomeActions) {
    val scheme = MaterialTheme.colorScheme
    val scale by animateFloatAsState(
        targetValue = if (state.listening) 1.03f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
        label = "listen",
    )
    val pulse = rememberInfiniteTransition(label = "hero-pulse")
    val glow by pulse.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (state.listening) 900 else 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "hero-glow",
    )
    val start = if (state.listening) scheme.error else scheme.primary
    val end = if (state.listening) scheme.tertiary else scheme.secondary
    val onHero = if (state.listening) scheme.onErrorContainer else scheme.onPrimaryContainer
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        start.copy(alpha = 0.22f + 0.10f * glow),
                        scheme.surfaceContainerHigh,
                        end.copy(alpha = 0.18f + 0.10f * glow),
                    ),
                ),
            )
            .padding(18.dp),
    ) {
        Text(
            if (state.listening) "Listening" else "Ready when you are",
            style = MaterialTheme.typography.titleLarge,
            color = scheme.onSurface,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusPill(
                text = if (state.listening) "Listening" else "Ready",
                container = if (state.listening) scheme.errorContainer else scheme.secondaryContainer,
                content = if (state.listening) scheme.onErrorContainer else scheme.onSecondaryContainer,
            )
            StatusPill(
                text = if (state.overlayAttached) "Overlay on" else "Overlay off",
                container = scheme.primaryContainer,
                content = scheme.onPrimaryContainer,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusPill(
                text = when {
                    setup.activeVision && setup.activeSpeech -> "Models ready"
                    setup.activeSpeech -> "Speech ready"
                    setup.activeVision -> "Vision ready"
                    else -> "Models needed"
                },
                container = if (setup.activeSpeech || setup.activeVision) scheme.secondaryContainer else scheme.tertiaryContainer,
                content = if (setup.activeSpeech || setup.activeVision) scheme.onSecondaryContainer else scheme.onTertiaryContainer,
            )
            StatusPill(
                text = if (state.micGranted && state.accessibilityOn) "Permissions ready" else "Permissions needed",
                container = if (state.micGranted && state.accessibilityOn) scheme.secondaryContainer else scheme.tertiaryContainer,
                content = if (state.micGranted && state.accessibilityOn) scheme.onSecondaryContainer else scheme.onTertiaryContainer,
            )
        }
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
        if (!state.overlayAttached) {
            if (state.askDrawOverlay) {
                Spacer(Modifier.height(8.dp))
                VoxPrimaryButton(
                    text = "Allow display over other apps",
                    onClick = actions.onOverlay,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                )
            }
            if (state.askAccessibility) {
                VoxTextButton("Turn on accessibility", actions.onAccessibility, Modifier.fillMaxWidth())
            }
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
            Text(state.answer, style = MaterialTheme.typography.bodyLarge, color = onHero)
        }
        Spacer(Modifier.height(14.dp))
        if (state.listening) {
            VoxStopButton(
                text = "Stop",
                onClick = actions.onToggleListen,
                modifier = Modifier.fillMaxWidth().scale(scale),
                shape = RoundedCornerShape(24.dp),
            )
        } else {
            VoxPrimaryButton(
                text = "Start",
                onClick = actions.onToggleListen,
                modifier = Modifier.fillMaxWidth().scale(scale),
                shape = RoundedCornerShape(24.dp),
            )
        }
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
        StatusLine("Overlay", if (state.overlayAttached) state.overlayDetail else state.overlayDetail.ifBlank { "Not attached" })
        StatusLine("Notifications", if (state.notificationsGranted) "Allowed" else "Needed")
        Spacer(Modifier.height(8.dp))
        if (!state.accessibilityOn || !state.micGranted || !state.notificationsGranted) {
            Text(
                "Finish the missing permission so listening and the pill can run.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!state.accessibilityOn) VoxTextButton("Accessibility", actions.onAccessibility)
            if (!state.micGranted || !state.notificationsGranted) VoxTextButton("Microphone", actions.onPermissions)
        }
        if (!state.overlayGranted && !state.accessibilityOn) {
            VoxTextButton("Overlay permission", actions.onOverlay)
        }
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
private fun IconBadge(icon: ImageVector, tint: Color, container: Color) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun CardHeading(icon: ImageVector, title: String, tint: Color, container: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconBadge(icon, tint, container)
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun StatusPill(text: String, container: Color, content: Color) {
    Text(
        text,
        color = content,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .background(container, RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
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

/**
 * Four-step setup and tutorial. First run finishes into Home. Replay can close
 * at any time without resetting onboarding. Cover stays one column; the inner
 * screen puts the step list beside the page.
 */
@Composable
fun VoxOnboarding(
    step: Int,
    state: VoxUiState,
    setup: ModelSetupUi,
    posture: FoldDecision,
    replay: Boolean,
    onStep: (Int) -> Unit,
    onFinish: () -> Unit,
    onClose: () -> Unit,
    onRestricted: () -> Unit,
    onAccessibility: () -> Unit,
    onOverlay: () -> Unit,
    onPermissions: () -> Unit,
    onInstall: () -> Unit,
    onCancelInstall: () -> Unit,
    themeMode: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val pageIndex = step.coerceIn(0, TutorialGuide.steps.lastIndex)
    val page = TutorialGuide.step(pageIndex)
    val twoPane = posture.paneMode != PaneMode.SINGLE
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(scheme.background, scheme.surfaceContainerLow))),
    ) {
        if (twoPane) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(
                    modifier = Modifier
                        .weight(0.9f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TutorialChrome(replay, onClose, themeMode, onTheme)
                    TutorialStepList(pageIndex, onStep)
                }
                Column(
                    modifier = Modifier
                        .weight(1.2f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    TutorialPage(
                        pageIndex = pageIndex,
                        pageTitle = page.title,
                        pageBody = page.body,
                        hint = page.hint,
                        tone = page.tone,
                        bullets = page.bullets,
                        state = state,
                        setup = setup,
                        replay = replay,
                        onStep = onStep,
                        onFinish = onFinish,
                        onRestricted = onRestricted,
                        onAccessibility = onAccessibility,
                        onOverlay = onOverlay,
                        onPermissions = onPermissions,
                        onInstall = onInstall,
                        onCancelInstall = onCancelInstall,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                TutorialChrome(replay, onClose, themeMode, onTheme)
                TutorialPage(
                    pageIndex = pageIndex,
                    pageTitle = page.title,
                    pageBody = page.body,
                    hint = page.hint,
                    tone = page.tone,
                    bullets = page.bullets,
                    state = state,
                    setup = setup,
                    replay = replay,
                    onStep = onStep,
                    onFinish = onFinish,
                    onRestricted = onRestricted,
                    onAccessibility = onAccessibility,
                    onOverlay = onOverlay,
                    onPermissions = onPermissions,
                    onInstall = onInstall,
                    onCancelInstall = onCancelInstall,
                )
            }
        }
    }
}

@Composable
private fun TutorialChrome(
    replay: Boolean,
    onClose: () -> Unit,
    themeMode: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (replay) "Tutorial" else "Setup",
            style = MaterialTheme.typography.labelLarge,
            color = scheme.primary,
        )
        if (replay) {
            VoxTextButton(TutorialGuide.CLOSE_REPLAY, onClose)
        }
    }
    ThemeSelector(mode = themeMode, onSelect = onTheme, showDescription = false)
}

@Composable
private fun TutorialStepList(selected: Int, onStep: (Int) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    TutorialGuide.steps.forEachIndexed { index, item ->
        val selectedStep = index == selected
        SoftCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconBadge(
                    icon = item.id.icon(),
                    tint = item.tone.tint(scheme.primary, scheme.secondary, scheme.tertiary, scheme.error),
                    container = item.tone.container(
                        scheme.primaryContainer,
                        scheme.secondaryContainer,
                        scheme.tertiaryContainer,
                        scheme.errorContainer,
                    ),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (selectedStep) scheme.primary else scheme.onSurface,
                    )
                    Text(
                        "Step ${index + 1} of ${TutorialGuide.steps.size}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
            VoxTextButton(if (selectedStep) "Current step" else "Open step", { onStep(index) }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun TutorialPage(
    pageIndex: Int,
    pageTitle: String,
    pageBody: String,
    hint: String,
    tone: TutorialTone,
    bullets: List<com.voxai.local.core.tutorial.TutorialBullet>,
    state: VoxUiState,
    setup: ModelSetupUi,
    replay: Boolean,
    onStep: (Int) -> Unit,
    onFinish: () -> Unit,
    onRestricted: () -> Unit,
    onAccessibility: () -> Unit,
    onOverlay: () -> Unit,
    onPermissions: () -> Unit,
    onInstall: () -> Unit,
    onCancelInstall: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val stepId = TutorialGuide.step(pageIndex).id
    LinearProgressIndicator(
        progress = { (pageIndex + 1f) / TutorialGuide.steps.size },
        modifier = Modifier.fillMaxWidth(),
        color = scheme.primary,
        trackColor = scheme.surfaceContainerHighest,
    )
    SoftCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconBadge(
                icon = stepId.icon(),
                tint = tone.tint(scheme.primary, scheme.secondary, scheme.tertiary, scheme.error),
                container = tone.container(
                    scheme.primaryContainer,
                    scheme.secondaryContainer,
                    scheme.tertiaryContainer,
                    scheme.errorContainer,
                ),
            )
            Column {
                Text(
                    "Step ${pageIndex + 1} of ${TutorialGuide.steps.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = scheme.primary,
                )
                Text(pageTitle, style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(pageBody, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
        if (hint.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(
                hint,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onTertiaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(scheme.tertiaryContainer, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        bullets.forEach { bullet ->
            Spacer(Modifier.height(10.dp))
            Text(bullet.title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
            Text(bullet.body, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(16.dp))
        when (stepId) {
            TutorialStepId.WELCOME -> Unit
            TutorialStepId.PERMISSIONS -> {
                Text(PrivacyNotice.TITLE, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Spacer(Modifier.height(8.dp))
                VoxPrimaryButton(
                    text = if (state.micGranted) "Microphone allowed" else "Allow microphone and notifications",
                    onClick = onPermissions,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                VoxPrimaryButton(
                    text = if (state.accessibilityOn) "Accessibility is on" else "Open accessibility",
                    onClick = onAccessibility,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                VoxPrimaryButton(
                    text = if (state.overlayGranted) "Overlay allowed" else "Allow overlay",
                    onClick = onOverlay,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                VoxOutlinedButton(
                    text = "Open app info",
                    onClick = onRestricted,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            TutorialStepId.MODEL -> ModelInstallBlock(setup, onInstall, onCancelInstall)
            TutorialStepId.HOW_TO_USE -> Unit
        }
        Spacer(Modifier.height(12.dp))
        VoxPrimaryButton(
            text = when {
                pageIndex == TutorialGuide.steps.lastIndex && replay -> TutorialGuide.REPLAY_FINISH
                pageIndex == TutorialGuide.steps.lastIndex -> TutorialGuide.FIRST_RUN_FINISH
                else -> "Continue"
            },
            onClick = {
                if (pageIndex == TutorialGuide.steps.lastIndex) onFinish() else onStep(pageIndex + 1)
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (pageIndex > 0) {
            VoxTextButton("Back", { onStep(pageIndex - 1) }, Modifier.fillMaxWidth())
        }
    }
}

private fun TutorialStepId.icon(): ImageVector = when (this) {
    TutorialStepId.WELCOME -> Icons.Filled.Star
    TutorialStepId.PERMISSIONS -> Icons.Filled.Info
    TutorialStepId.MODEL -> Icons.Filled.Search
    TutorialStepId.HOW_TO_USE -> Icons.Filled.Home
}

private fun TutorialTone.tint(primary: Color, secondary: Color, tertiary: Color, error: Color): Color = when (this) {
    TutorialTone.INDIGO -> primary
    TutorialTone.TEAL -> secondary
    TutorialTone.AMBER -> tertiary
    TutorialTone.ROSE -> error
}

private fun TutorialTone.container(primary: Color, secondary: Color, tertiary: Color, error: Color): Color = when (this) {
    TutorialTone.INDIGO -> primary
    TutorialTone.TEAL -> secondary
    TutorialTone.AMBER -> tertiary
    TutorialTone.ROSE -> error
}

/**
 * Three ways to put a model on the phone: the pinned bundle, a search, or a file the user already has.
 *
 * Cover is one column. The unfolded inner screen puts the bundle and search on the left
 * and import plus installed files on the right.
 */
@Composable
fun VoxModels(
    snapshot: ModelSnapshot,
    setup: ModelSetupUi,
    posture: FoldDecision,
    importing: Boolean,
    note: String,
    onInstall: () -> Unit,
    onCancelInstall: () -> Unit,
    onSearch: (String) -> Unit,
    onDownload: (String) -> Unit,
    onImport: () -> Unit,
    onDelete: (ModelKind) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val recommended = @Composable {
        RecommendedCard(setup, onInstall, onCancelInstall)
    }
    val search = @Composable { SearchCard(setup, onSearch, onDownload) }
    val import = @Composable { ImportCard(importing, onImport) }
    val installed = @Composable { InstalledCard(snapshot, onDelete) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.background)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Local models", style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
        Text(note, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        if (posture.paneMode == PaneMode.SINGLE) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                recommended()
                search()
                import()
                installed()
                if (onBack != null) VoxTextButton("Back", onBack)
            }
        } else {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    recommended()
                    search()
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    import()
                    installed()
                    if (onBack != null) VoxTextButton("Back", onBack)
                }
            }
        }
    }
}

@Composable
private fun ModelInstallBlock(setup: ModelSetupUi, onInstall: () -> Unit, onCancel: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Text(
        "${formatStorage(setup.bundleBytes)} · ${setup.bundleFiles} files · ${setup.bundleTitle}",
        style = MaterialTheme.typography.bodyLarge,
        color = scheme.onSurface,
    )
    if (setup.activeVision || setup.activeSpeech) {
        Spacer(Modifier.height(8.dp))
        Text(
            listOfNotNull(
                if (setup.activeVision) "Vision verified" else null,
                if (setup.activeSpeech) "Speech verified" else null,
            ).joinToString(" · "),
            color = scheme.primary,
            style = MaterialTheme.typography.titleMedium,
        )
    }
    if (setup.metered) {
        Spacer(Modifier.height(8.dp))
        Text("This network looks metered. The download is about 4.21 GB.", color = scheme.onSurfaceVariant)
    }
    if (setup.offline) {
        Spacer(Modifier.height(8.dp))
        Text("Connect to a network to download models.", color = scheme.onSurface)
    }
    if (setup.label.isNotBlank()) {
        Spacer(Modifier.height(8.dp))
        Text(setup.label, color = scheme.onSurfaceVariant)
    }
    if (setup.busy || setup.fraction > 0f) {
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { setup.fraction.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = scheme.primary,
            trackColor = scheme.surfaceContainerHighest,
        )
    }
    if (setup.error.isNotBlank()) {
        Spacer(Modifier.height(8.dp))
        Text(setup.error, color = scheme.error)
    }
    Spacer(Modifier.height(12.dp))
    VoxPrimaryButton(
        text = when {
            setup.busy -> "Downloading…"
            setup.activeVision && setup.activeSpeech -> "Recommended model is active"
            else -> "Install recommended model"
        },
        onClick = onInstall,
        enabled = !setup.busy,
        modifier = Modifier.fillMaxWidth(),
    )
    if (setup.busy) VoxTextButton("Cancel download", onCancel, Modifier.fillMaxWidth())
}

@Composable
private fun RecommendedCard(setup: ModelSetupUi, onInstall: () -> Unit, onCancel: () -> Unit) {
    SoftCard {
        CardHeading(Icons.Filled.Star, "Recommended default", MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.secondaryContainer)
        Spacer(Modifier.height(6.dp))
        Text(
            "Sico-GUI-4B GGUF and mmproj, plus Fluid Speech Pro. The app checks each file and loads it. Silero VAD is already in the app.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(10.dp))
        ModelInstallBlock(setup, onInstall, onCancel)
    }
}

@Composable
private fun SearchCard(setup: ModelSetupUi, onSearch: (String) -> Unit, onDownload: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var query by rememberSaveable { mutableStateOf("") }
    SoftCard {
        CardHeading(Icons.Filled.Search, "Search Hugging Face", scheme.primary, scheme.primaryContainer)
        Spacer(Modifier.height(6.dp))
        Text(
            "Find another GGUF. VoxAI pairs weights with an mmproj when one is published, then downloads and sets it up.",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Model name", color = scheme.onSurfaceVariant) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) onSearch(query) }),
            shape = RoundedCornerShape(18.dp),
            colors = voxFieldColors(),
        )
        Spacer(Modifier.height(8.dp))
        VoxPrimaryButton(
            text = if (setup.busy) "Working…" else "Search",
            onClick = { onSearch(query) },
            enabled = !setup.busy && query.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        )
        if (setup.warning.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(setup.warning, color = scheme.onSurface)
        }
        setup.hits.forEach { hit ->
            Spacer(Modifier.height(10.dp))
            Text(hit.repoId, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
            Text(
                "${hit.downloads} downloads · ${hit.likes} likes",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
            if (hit.gated) {
                Text(GATED_MESSAGE, color = scheme.onSurface)
            } else {
                VoxOutlinedButton(
                    text = "Download and set up",
                    onClick = { onDownload(hit.repoId) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ImportCard(importing: Boolean, onImport: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    SoftCard {
        CardHeading(Icons.Filled.Add, "Import your own", scheme.tertiary, scheme.tertiaryContainer)
        Spacer(Modifier.height(6.dp))
        Text(
            "Choose .gguf weights, an mmproj .gguf, Fluid .onnx files, vocab.txt or tokens.txt, the .onnx.data files, or a .zip of those. They are copied into app storage and checked.",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        VoxPrimaryButton(
            text = if (importing) "Importing…" else "Choose files",
            onClick = onImport,
            enabled = !importing,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun InstalledCard(snapshot: ModelSnapshot, onDelete: (ModelKind) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    SoftCard {
        CardHeading(Icons.Filled.Home, "On this phone", scheme.secondary, scheme.secondaryContainer)
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                snapshot.sico.ready && snapshot.fluid.complete -> "Vision active · Speech active"
                snapshot.sico.ready -> "Vision active · Speech not ready"
                snapshot.fluid.complete -> "Speech active · Vision not ready"
                else -> "Nothing active yet"
            },
            color = scheme.primary,
            style = MaterialTheme.typography.bodyLarge,
        )
        snapshot.rows.forEach { row ->
            Spacer(Modifier.height(8.dp))
            Text(row.title, color = scheme.onSurface, style = MaterialTheme.typography.titleSmall)
            Text(
                when {
                    row.trusted -> "Verified · ${formatStorage(row.bytes)}"
                    row.present -> "Stored, waiting for verification"
                    else -> "Not installed"
                },
                color = scheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (row.present) {
                VoxTextButton("Remove", { onDelete(row.kind) })
            }
        }
    }
}

/** One line combining the model, runtime, and speech status for the models screen. */
@Composable
fun rememberModelNote(state: VoxUiState): String {
    return remember(state.modelLine, state.inferenceLine, state.sttLine) {
        "${state.modelLine}. ${state.inferenceLine}. ${state.sttLine}."
    }
}

/** Theme, tutorial, safety, and privacy. */
@Composable
fun VoxSettings(
    themeMode: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    onViewTutorial: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.background)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Settings & Appearance", style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
        SoftCard {
            ThemeSelector(mode = themeMode, onSelect = onTheme)
        }
        SoftCard {
            CardHeading(Icons.Filled.Info, TutorialGuide.SETTINGS_TUTORIAL_TITLE, scheme.primary, scheme.primaryContainer)
            Spacer(Modifier.height(6.dp))
            Text(
                TutorialGuide.SETTINGS_TUTORIAL_BODY,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface,
            )
            Spacer(Modifier.height(10.dp))
            VoxPrimaryButton(
                text = TutorialGuide.VIEW_TUTORIAL,
                onClick = onViewTutorial,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        SafetyCard()
        SoftCard {
            Text("Privacy", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
            Spacer(Modifier.height(6.dp))
            Text(
                "Speech, screenshots, and commands stay on this phone. Listening stays quiet: no start beep, no stop chime, and unmatched speech is not spoken back. Model files download only after you tap install, and only from Hugging Face. Closing the pill stops the microphone and removes the overlay until you show it again.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface,
            )
        }
    }
}

/** Permissions, grants, and on-device readiness. */
@Composable
fun VoxDiagnostics(
    state: VoxUiState,
    actions: HomeActions,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.background)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Permissions / Diagnostics", style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
        SoftCard {
            StatusLine("Accessibility", if (state.accessibilityOn) "On" else "Off")
            StatusLine("Microphone", if (state.micGranted) "Allowed" else "Needed")
            StatusLine("Notifications", if (state.notificationsGranted) "Allowed" else "Needed")
            StatusLine("Draw over apps", if (state.overlayGranted) "Allowed" else "Needed")
            StatusLine("Speech", state.sttLine)
            StatusLine("Vision", state.modelLine)
            StatusLine("Runtime", state.inferenceLine)
            StatusLine("Memory", state.ramLine.ifBlank { "Reading this phone" })
            Spacer(Modifier.height(8.dp))
            Text(
                "VoxAI runs 100% locally on this phone. It never sends screen content or audio off the device. It only reads the screen and performs actions while you are actively listening.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            Text("Engine Diagnostics / Self-Test", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
            Spacer(Modifier.height(6.dp))
            StatusLine(
                "Mic / VAD",
                buildString {
                    append(if (state.micGranted) "Mic allowed" else "Mic needed")
                    append(" · RMS ")
                    append((state.micLevel.coerceIn(0f, 1f) * 100).toInt())
                    append("% · ")
                    append(if (state.vadSpeech) "VAD speech" else state.vadLine.ifBlank { "VAD idle" })
                },
            )
            StatusLine("STT Engine", state.sttEngine.ifBlank { state.sttLine })
            StatusLine("STT phase", state.vadLine.ifBlank { state.status })
            if (state.sttError.isNotBlank()) StatusLine("STT last error", state.sttError)
            StatusLine("Vision Engine", "${state.modelLine} · ${state.inferenceLine}")
            if (state.visionError.isNotBlank()) StatusLine("Vision last error", state.visionError)
            Spacer(Modifier.height(8.dp))
            VoxPrimaryButton(
                text = if (state.selfTestBusy) "Running self-test…" else "Run self-test",
                onClick = actions.onSelfTest,
                enabled = !state.selfTestBusy,
                modifier = Modifier.fillMaxWidth(),
            )
            if (state.selfTestReport.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(state.selfTestReport, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
            }
            Spacer(Modifier.height(8.dp))
            VoxTextButton("Accessibility", actions.onAccessibility, Modifier.fillMaxWidth())
            VoxTextButton("Microphone and notifications", actions.onPermissions, Modifier.fillMaxWidth())
            VoxTextButton("Overlay permission", actions.onOverlay, Modifier.fillMaxWidth())
            VoxTextButton("Allow brightness", actions.onBrightness, Modifier.fillMaxWidth())
            VoxTextButton("Restricted settings", actions.onRestricted, Modifier.fillMaxWidth())
            VoxTextButton(TutorialGuide.VIEW_TUTORIAL, actions.onViewTutorial, Modifier.fillMaxWidth())
            VoxTextButton("Show setup again", actions.onResetGuide, Modifier.fillMaxWidth())
        }
    }
}
