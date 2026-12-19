package com.voxai.local.voice

import android.content.Context
import android.media.AudioManager
import com.voxai.local.core.voice.QuietListen
import com.voxai.local.core.voice.StreamVolume
import com.voxai.local.core.voice.VolumeSnapshot

/**
 * Briefly dips the streams that play the SpeechRecognizer start/stop beep.
 *
 * Google and Samsung One UI route that earcon through music, and some builds
 * still use system or notification. Volumes are snapshotted first and restored
 * on the [com.voxai.local.core.voice.EarconSession] schedule. Alarm, ring, and
 * voice-call streams are left alone. No UI is shown.
 */
class EarconGuard(context: Context) {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private val snapshot = VolumeSnapshot()

    /** Dip earcon streams. Safe to call twice; the first snapshot wins. */
    fun silence() {
        val manager = audio ?: return
        if (snapshot.holding) return
        val current = STREAMS.map { (name, stream) ->
            StreamVolume(name, manager.getStreamVolume(stream), manager.isStreamMute(stream))
        }
        snapshot.capture(current)
        STREAMS.forEach { (_, stream) ->
            runCatching { manager.setStreamVolume(stream, 0, 0) }
        }
    }

    /** Put every dipped stream back to the saved volume and mute bit. */
    fun restore() {
        val manager = audio ?: return
        val saved = snapshot.restore()
        saved.forEach { row ->
            val stream = STREAMS.firstOrNull { it.first == row.stream }?.second ?: return@forEach
            runCatching { manager.setStreamVolume(stream, row.volume, 0) }
            if (row.muted) {
                runCatching { manager.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0) }
            }
        }
    }

    companion object {
        private val STREAMS = listOf(
            "music" to AudioManager.STREAM_MUSIC,
            "system" to AudioManager.STREAM_SYSTEM,
            "notification" to AudioManager.STREAM_NOTIFICATION,
        ).filter { QuietListen.maySilence(it.first) }
    }
}
