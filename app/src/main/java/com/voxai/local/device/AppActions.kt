package com.voxai.local.device

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import android.view.KeyEvent
import com.voxai.local.core.command.AdjustDirection
import com.voxai.local.core.command.MediaControl
import com.voxai.local.core.command.SettingsPanel
import com.voxai.local.core.safety.SafetyGuard
import com.voxai.local.core.text.Utterance

/** Fast-path result. [message] is spoken. [ok] false is reported as an answer, not a UI action. */
data class ActionResult(val ok: Boolean, val message: String)

/**
 * Intent and audio actions that do not need the accessibility tree.
 *
 * Wallet and banking packages are skipped or refused before `startActivity`.
 * Brightness writes require the system write-settings grant.
 */
class AppActions(
    private val app: Context,
    private val safety: SafetyGuard = SafetyGuard(),
) {
    /** Launch the best launcher label for [target]. Score must reach 70. */
    fun openApp(target: String): ActionResult {
        if (safety.isBlockedAppName(target)) return ActionResult(false, safety.refusalMessage())
        val query = Utterance.normalize(target)
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = app.packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        var bestScore = 0
        var bestLabel = ""
        var bestPackage = ""
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (safety.isSensitivePackage(pkg)) continue
            val label = info.loadLabel(app.packageManager)?.toString().orEmpty()
            val score = score(label, pkg, query)
            if (score > bestScore) {
                bestScore = score
                bestLabel = label.ifBlank { target }
                bestPackage = pkg
            }
        }
        if (bestScore < 70 || bestPackage.isBlank()) {
            return ActionResult(false, "I couldn't find an app named $target.")
        }
        val launch = app.packageManager.getLaunchIntentForPackage(bestPackage)
            ?: return ActionResult(false, "That app has no home screen icon.")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            app.startActivity(launch)
            ActionResult(true, "Opening $bestLabel.")
        } catch (_: ActivityNotFoundException) {
            ActionResult(false, "I couldn't open $bestLabel.")
        }
    }

    /** Open the Settings screen that matches [panel]. */
    fun openSettings(panel: SettingsPanel): ActionResult {
        val action = when (panel) {
            SettingsPanel.DISPLAY -> Settings.ACTION_DISPLAY_SETTINGS
            SettingsPanel.CONNECTIONS -> Settings.ACTION_WIRELESS_SETTINGS
            SettingsPanel.MAIN -> Settings.ACTION_SETTINGS
            SettingsPanel.WIFI -> Settings.ACTION_WIFI_SETTINGS
            SettingsPanel.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
            SettingsPanel.SOUND -> Settings.ACTION_SOUND_SETTINGS
        }
        val label = when (panel) {
            SettingsPanel.DISPLAY -> "Display"
            SettingsPanel.CONNECTIONS -> "Connections"
            SettingsPanel.MAIN -> "Settings"
            SettingsPanel.WIFI -> "Wi-Fi"
            SettingsPanel.BLUETOOTH -> "Bluetooth"
            SettingsPanel.SOUND -> "Sound"
        }
        return start(Intent(action), "Opening $label.")
    }

    /** `geo` search, preferring the Google Maps package when it resolves. */
    fun openMaps(query: String): ActionResult {
        val uri = Uri.parse("geo:0,0?q=${Uri.encode(query)}")
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.setPackage("com.google.android.apps.maps")
        if (intent.resolveActivity(app.packageManager) == null) intent.setPackage(null)
        return start(intent, "Searching Maps.")
    }

    /** Open World Clock when [worldClock] is true, otherwise the clock package. */
    fun openClock(worldClock: Boolean): ActionResult {
        if (worldClock) {
            for (component in WORLD_CLOCK) {
                val intent = Intent(Intent.ACTION_MAIN)
                    .setComponent(component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    app.startActivity(intent)
                    return ActionResult(true, "Opening World Clock.")
                } catch (_: ActivityNotFoundException) {
                    continue
                }
            }
        }
        for (pkg in CLOCK_PACKAGES) {
            val launch = app.packageManager.getLaunchIntentForPackage(pkg) ?: continue
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                app.startActivity(launch)
                return ActionResult(true, if (worldClock) "Opening Clock." else "Opening Clock.")
            } catch (_: ActivityNotFoundException) {
                continue
            }
        }
        return ActionResult(false, "I couldn't open Clock.")
    }

    /** Step or mute `STREAM_MUSIC` and show the system volume UI. */
    fun volume(direction: AdjustDirection): ActionResult {
        val audio = app.getSystemService(AudioManager::class.java)
            ?: return ActionResult(false, "Volume isn't available.")
        val adjust = when (direction) {
            AdjustDirection.UP -> AudioManager.ADJUST_RAISE
            AdjustDirection.DOWN -> AudioManager.ADJUST_LOWER
            AdjustDirection.MUTE -> AudioManager.ADJUST_MUTE
        }
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, adjust, AudioManager.FLAG_SHOW_UI)
        val message = when (direction) {
            AdjustDirection.UP -> "Volume up."
            AdjustDirection.DOWN -> "Volume down."
            AdjustDirection.MUTE -> "Muted."
        }
        return ActionResult(true, message)
    }

    /** Step system brightness by 26 in manual mode, after `canWrite` succeeds. */
    fun brightness(direction: AdjustDirection): ActionResult {
        if (!Settings.System.canWrite(app)) {
            return ActionResult(false, "Allow system settings to change brightness.")
        }
        return try {
            val resolver = app.contentResolver
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            val current = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val next = when (direction) {
                AdjustDirection.UP -> (current + 26).coerceAtMost(255)
                AdjustDirection.DOWN -> (current - 26).coerceAtLeast(1)
                AdjustDirection.MUTE -> current
            }
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, next)
            ActionResult(true, "Brightness updated.")
        } catch (_: SecurityException) {
            ActionResult(false, "Allow system settings to change brightness.")
        }
    }

    /** Dispatch a media next or previous key pair. */
    fun media(control: MediaControl): ActionResult {
        val audio = app.getSystemService(AudioManager::class.java)
            ?: return ActionResult(false, "Media controls aren't available.")
        val key = if (control == MediaControl.NEXT) KeyEvent.KEYCODE_MEDIA_NEXT else KeyEvent.KEYCODE_MEDIA_PREVIOUS
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        return ActionResult(true, if (control == MediaControl.NEXT) "Next track." else "Previous track.")
    }

    private fun start(intent: Intent, message: String): ActionResult {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            app.startActivity(intent)
            ActionResult(true, message)
        } catch (_: ActivityNotFoundException) {
            ActionResult(false, "That screen isn't available.")
        }
    }

    private fun score(label: String, packageName: String, query: String): Int {
        val normalizedLabel = Utterance.normalize(label)
        val normalizedPackage = Utterance.normalize(packageName.substringAfterLast('.'))
        return when {
            normalizedLabel == query -> 100
            normalizedPackage == query -> 92
            normalizedLabel.contains(query) && query.length > 1 -> 80
            query.contains(normalizedLabel) && normalizedLabel.length > 2 -> 70
            else -> 0
        }
    }

    companion object {
        private val CLOCK_PACKAGES = listOf(
            "com.sec.android.app.clockpackage",
            "com.google.android.deskclock",
            "com.android.deskclock",
        )
        private val WORLD_CLOCK = listOf(
            ComponentName(
                "com.sec.android.app.clockpackage",
                "com.sec.android.app.clockpackage.worldclock.WorldClockActivity",
            ),
            ComponentName(
                "com.google.android.deskclock",
                "com.android.deskclock.worldclock.CitiesActivity",
            ),
            ComponentName(
                "com.android.deskclock",
                "com.android.deskclock.worldclock.CitiesActivity",
            ),
        )
    }
}
