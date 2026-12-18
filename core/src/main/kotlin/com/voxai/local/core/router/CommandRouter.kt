package com.voxai.local.core.router

import com.voxai.local.core.command.AdjustDirection
import com.voxai.local.core.command.Layer
import com.voxai.local.core.command.MediaControl
import com.voxai.local.core.command.ParsedCommand
import com.voxai.local.core.command.ScrollDirection
import com.voxai.local.core.command.SettingsPanel
import com.voxai.local.core.text.Utterance

/**
 * Router output.
 *
 * [visionFallback] is set for tap, type, and "where is" so a tree miss may
 * continue to a screenshot. Fast-path routes leave it false.
 */
data class Route(
    val command: ParsedCommand,
    val layer: Layer,
    val visionFallback: Boolean,
)

/**
 * Maps an utterance to a [Layer].
 *
 * Specific phrases (settings, clock, volume, navigation, scroll, media) win
 * before free-text open, tap, and type rules. Empty input stays on the fast
 * path and does not start the vision model. `tap home` and `navigate to home`
 * stay navigation, not a label tap or a Maps search.
 */
class CommandRouter {
    /** Trim and normalize [rawInput], then return the first matching route. */
    fun route(rawInput: String): Route {
        val raw = rawInput.trim()
        val norm = Utterance.normalize(raw)
        if (norm.isEmpty()) {
            return Route(ParsedCommand.Unknown(""), Layer.FAST_PATH, visionFallback = false)
        }
        settings(norm)?.let { return fast(ParsedCommand.OpenSettings(it)) }
        clock(norm)?.let { return fast(it) }
        volume(norm)?.let { return fast(ParsedCommand.Volume(it)) }
        brightness(norm)?.let { return fast(ParsedCommand.Brightness(it)) }
        navigation(norm)?.let { return fast(it) }
        scroll(norm)?.let { return fast(ParsedCommand.Scroll(it)) }
        media(norm)?.let { return fast(ParsedCommand.Media(it)) }
        advance(norm)?.let { return Route(it, Layer.UI_TREE, visionFallback = false) }
        if (isReadScreen(norm)) return Route(ParsedCommand.ReadScreen, Layer.UI_TREE, visionFallback = false)
        whereIs(raw, norm)?.let { return Route(it, Layer.UI_TREE, visionFallback = true) }
        tap(raw)?.let { return Route(it, Layer.UI_TREE, visionFallback = true) }
        type(raw)?.let { return Route(it, Layer.UI_TREE, visionFallback = true) }
        maps(raw)?.let { return fast(it) }
        openApp(raw, norm)?.let { return fast(it) }
        if (isQuestion(raw, norm)) return Route(ParsedCommand.AskScreen(raw), Layer.VISION, visionFallback = false)
        if (looksLikeControl(norm)) return Route(ParsedCommand.Unknown(raw), Layer.VISION, visionFallback = false)
        return Route(ParsedCommand.Unknown(raw), Layer.FAST_PATH, visionFallback = false)
    }

    private fun fast(command: ParsedCommand) = Route(command, Layer.FAST_PATH, visionFallback = false)

    private fun settings(norm: String): SettingsPanel? = when (norm) {
        "open display", "open display settings", "display settings", "open the display settings" -> SettingsPanel.DISPLAY
        "open connections", "open connection settings", "open connections settings", "connections settings" ->
            SettingsPanel.CONNECTIONS
        "open settings", "open setting", "settings", "open the settings" -> SettingsPanel.MAIN
        "open wifi", "open wi fi", "wifi settings", "open wifi settings" -> SettingsPanel.WIFI
        "open bluetooth", "bluetooth settings", "open bluetooth settings" -> SettingsPanel.BLUETOOTH
        "open sound", "open sound settings", "sound settings" -> SettingsPanel.SOUND
        else -> null
    }

    private fun clock(norm: String): ParsedCommand.OpenClock? = when (norm) {
        "open world clock", "world clock", "open the world clock" -> ParsedCommand.OpenClock(worldClock = true)
        "open clock", "open the clock", "open alarm", "open alarms", "open the alarm" ->
            ParsedCommand.OpenClock(worldClock = false)
        else -> null
    }

    private fun volume(norm: String): AdjustDirection? = when (norm) {
        "volume up", "turn up the volume", "turn the volume up", "louder", "volume higher" -> AdjustDirection.UP
        "volume down", "turn down the volume", "turn the volume down", "quieter", "volume lower" -> AdjustDirection.DOWN
        "mute", "volume mute", "mute volume", "mute the volume" -> AdjustDirection.MUTE
        else -> null
    }

    private fun brightness(norm: String): AdjustDirection? = when (norm) {
        "brightness up", "brighter", "increase brightness", "turn up the brightness" -> AdjustDirection.UP
        "brightness down", "dimmer", "darker", "decrease brightness", "turn down the brightness" -> AdjustDirection.DOWN
        else -> null
    }

    private fun navigation(norm: String): ParsedCommand? = when (norm) {
        "back", "go back", "press back", "navigate back", "tap back", "click back", "hit back" -> ParsedCommand.Back
        "home", "go home", "press home", "navigate home", "home screen", "tap home", "click home", "hit home",
        "navigate to home" -> ParsedCommand.Home
        "recents", "recent apps", "overview", "app switcher", "recent" -> ParsedCommand.Recents
        "notifications", "open notifications", "notification shade", "show notifications" -> ParsedCommand.Notifications
        "quick settings", "open quick settings" -> ParsedCommand.QuickSettings
        else -> null
    }

    private fun scroll(norm: String): ScrollDirection? {
        val match = Regex("^(?:scroll|swipe) (up|down|left|right)(?: a (?:bit|little))?$").find(norm) ?: return null
        return when (match.groupValues[1]) {
            "up" -> ScrollDirection.UP
            "down" -> ScrollDirection.DOWN
            "left" -> ScrollDirection.LEFT
            else -> ScrollDirection.RIGHT
        }
    }

    private fun media(norm: String): MediaControl? = when (norm) {
        "next track", "next song", "skip track", "skip song" -> MediaControl.NEXT
        "previous track", "previous song", "last track", "last song" -> MediaControl.PREVIOUS
        else -> null
    }

    private fun advance(norm: String): ParsedCommand.Advance? = when (norm) {
        "next", "go next" -> ParsedCommand.Advance(forward = true)
        "previous", "go previous", "prev" -> ParsedCommand.Advance(forward = false)
        else -> null
    }

    private fun isReadScreen(norm: String): Boolean = norm in setOf(
        "read the screen",
        "read screen",
        "what's on my screen",
        "whats on my screen",
        "what is on my screen",
        "what is on the screen",
        "what's on the screen",
        "read this",
        "read this screen",
    )

    private fun whereIs(raw: String, norm: String): ParsedCommand.WhereIs? {
        if (!norm.startsWith("where is ")) return null
        val match = Regex("^where is\\s+(?:the\\s+)?(.+)$", RegexOption.IGNORE_CASE).find(raw.trim()) ?: return null
        val label = match.groupValues[1].trim().trimEnd('?', '.', '!')
        if (label.isBlank()) return null
        return ParsedCommand.WhereIs(label)
    }

    private fun tap(raw: String): ParsedCommand.TapLabel? {
        val match = Regex(
            "^(?:please\\s+)?(?:tap|click|press|select|hit)\\s+(?:on\\s+)?(?:the\\s+)?(.+)$",
            RegexOption.IGNORE_CASE,
        ).find(raw.trim()) ?: return null
        val label = match.groupValues[1].trim().trimEnd('.', '!', '?')
        if (label.isBlank()) return null
        val normalized = Utterance.normalize(label)
        if (normalized == "home" || normalized == "back") return null
        return ParsedCommand.TapLabel(label)
    }

    private fun type(raw: String): ParsedCommand.TypeText? {
        val match = Regex(
            "^(?:please\\s+)?(?:type|enter|input|write)\\s+(.+)$",
            RegexOption.IGNORE_CASE,
        ).find(raw.trim()) ?: return null
        var text = match.groupValues[1].trim()
        if (text.length >= 2 && ((text.first() == '"' && text.last() == '"') || (text.first() == '\'' && text.last() == '\''))) {
            text = text.substring(1, text.length - 1).trim()
        }
        if (text.isBlank()) return null
        return ParsedCommand.TypeText(text)
    }

    private fun maps(raw: String): ParsedCommand.MapsSearch? {
        val patterns = listOf(
            Regex("^(?:please\\s+)?search\\s+google\\s+maps\\s+for\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:please\\s+)?google\\s+maps\\s+search\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:please\\s+)?search\\s+maps\\s+for\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:please\\s+)?maps\\s+search\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:please\\s+)?navigate\\s+to\\s+(.+)$", RegexOption.IGNORE_CASE),
        )
        for (pattern in patterns) {
            val match = pattern.find(raw.trim()) ?: continue
            val query = match.groupValues[1].trim().trimEnd('.', '!', '?')
            if (query.isBlank()) continue
            if (Utterance.normalize(query) == "home") continue
            return ParsedCommand.MapsSearch(query)
        }
        return null
    }

    private fun openApp(raw: String, norm: String): ParsedCommand.OpenApp? {
        if (!norm.startsWith("open ")) return null
        val match = Regex("^open\\s+(.+)$", RegexOption.IGNORE_CASE).find(raw.trim()) ?: return null
        var name = match.groupValues[1].trim().trimEnd('.', '!')
        if (name.startsWith("the ", ignoreCase = true)) name = name.substring(4).trim()
        if (name.endsWith(" app", ignoreCase = true)) name = name.dropLast(4).trim()
        if (name.isBlank()) return null
        return ParsedCommand.OpenApp(name)
    }

    private fun isQuestion(raw: String, norm: String): Boolean {
        if (raw.trim().endsWith("?")) return true
        return Regex("^(what|who|why|how|when|which|whose|is there|are there|can you see|tell me|do you see)\\b")
            .containsMatchIn(norm)
    }

    private fun looksLikeControl(norm: String): Boolean {
        if (norm.split(' ').size < 2) return false
        return Regex("\\b(open|tap|click|press|scroll|swipe|find|show|turn)\\b").containsMatchIn(norm)
    }
}
