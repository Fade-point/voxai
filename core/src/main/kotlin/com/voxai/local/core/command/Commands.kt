package com.voxai.local.core.command

/** Which executor runs a command. Vision is the last resort, not the default. */
enum class Layer {
    FAST_PATH,
    UI_TREE,
    VISION,
}

/** Direction for an accessibility scroll or a swipe gesture. */
enum class ScrollDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

/** Volume or brightness step. [MUTE] applies to volume only. */
enum class AdjustDirection {
    UP,
    DOWN,
    MUTE,
}

/** Settings screen opened by a fast-path phrase. */
enum class SettingsPanel {
    DISPLAY,
    CONNECTIONS,
    MAIN,
    WIFI,
    BLUETOOTH,
    SOUND,
}

/** Media-key skip. Distinct from [ParsedCommand.Advance], which tries a scroll first. */
enum class MediaControl {
    NEXT,
    PREVIOUS,
}

/**
 * One user command after routing.
 *
 * Fast-path variants never start the vision model. [TapLabel], [TypeText], and
 * [WhereIs] may fall through to vision when the accessibility tree misses.
 */
sealed class ParsedCommand {
    data class OpenApp(val target: String) : ParsedCommand()
    data object Back : ParsedCommand()
    data object Home : ParsedCommand()
    data object Recents : ParsedCommand()
    data object Notifications : ParsedCommand()
    data object QuickSettings : ParsedCommand()
    data class Scroll(val direction: ScrollDirection) : ParsedCommand()
    data class Media(val control: MediaControl) : ParsedCommand()
    data class Advance(val forward: Boolean) : ParsedCommand()
    data class MapsSearch(val query: String) : ParsedCommand()
    data class OpenSettings(val panel: SettingsPanel) : ParsedCommand()
    data class OpenClock(val worldClock: Boolean) : ParsedCommand()
    data class Volume(val direction: AdjustDirection) : ParsedCommand()
    data class Brightness(val direction: AdjustDirection) : ParsedCommand()
    data class TypeText(val text: String) : ParsedCommand()
    data class TapLabel(val label: String) : ParsedCommand()
    data class WhereIs(val query: String) : ParsedCommand()
    data object ReadScreen : ParsedCommand()
    data class AskScreen(val question: String) : ParsedCommand()
    data class Unknown(val utterance: String) : ParsedCommand()
}

/** Short phrase for the five-second confirmation banner. Does not include typed text. */
fun ParsedCommand.actionLabel(): String = when (this) {
    is ParsedCommand.OpenApp -> "open $target"
    ParsedCommand.Back -> "go back"
    ParsedCommand.Home -> "go home"
    ParsedCommand.Recents -> "open recents"
    ParsedCommand.Notifications -> "open notifications"
    ParsedCommand.QuickSettings -> "open quick settings"
    is ParsedCommand.Scroll -> "scroll ${direction.name.lowercase()}"
    is ParsedCommand.Media -> if (control == MediaControl.NEXT) "next track" else "previous track"
    is ParsedCommand.Advance -> if (forward) "next" else "previous"
    is ParsedCommand.MapsSearch -> "search maps"
    is ParsedCommand.OpenSettings -> "open settings"
    is ParsedCommand.OpenClock -> if (worldClock) "open world clock" else "open clock"
    is ParsedCommand.Volume -> "change volume"
    is ParsedCommand.Brightness -> "change brightness"
    is ParsedCommand.TypeText -> "type"
    is ParsedCommand.TapLabel -> "tap $label"
    is ParsedCommand.WhereIs -> "show $query"
    ParsedCommand.ReadScreen -> "read the screen"
    is ParsedCommand.AskScreen -> "answer"
    is ParsedCommand.Unknown -> "run that"
}
