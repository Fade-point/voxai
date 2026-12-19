package com.voxai.local.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.voxai.local.R
import com.voxai.local.VoxApp
import com.voxai.local.runtime.SessionHost
import com.voxai.local.util.SafeLog
import com.voxai.local.voice.SpeechController

/**
 * Microphone foreground service for one listening session.
 *
 * Not exported. The notification text is a fixed string and does not include
 * the transcript. Stop is an immutable pending intent to [StopActionReceiver].
 */
class VoxSessionService : Service(), SessionHost {
    private val runtime by lazy { (application as VoxApp).runtime }
    private var speech: SpeechController? = null

    /** Started service. Nothing binds to it. */
    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Enter the foreground, then hand the [SpeechController] to the runtime.
     * Returns [START_NOT_STICKY] so a user stop is not recreated with a null intent.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        if (intent == null || intent.action == ACTION_STOP || !runtime.listeningRequested()) {
            try {
                startForeground(
                    NOTIFICATION_ID,
                    notification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } catch (_: Exception) {
                SafeLog.code("fgs.stop")
            }
            runtime.stopListening()
            speech?.release()
            speech = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(
                NOTIFICATION_ID,
                notification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (_: SecurityException) {
            SafeLog.code("fgs.denied")
            runtime.stopListening()
            stopSelf()
            return START_NOT_STICKY
        }
        if (speech == null) speech = SpeechController(this, runtime)
        runtime.onSessionReady(this, speech!!)
        return START_NOT_STICKY
    }

    /** Leave the foreground and stop. Called by the runtime on user stop. */
    override fun shutdown() {
        speech?.release()
        speech = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        speech?.release()
        speech = null
        runtime.onSessionDestroyed(this)
        super.onDestroy()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        channel.description = "Shows while VoxAI is listening."
        manager.createNotificationChannel(channel)
    }

    private fun notification(): android.app.Notification {
        val stopIntent = Intent(this, StopActionReceiver::class.java).setAction(ACTION_STOP)
        val stop = PendingIntent.getBroadcast(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_stat, getString(R.string.notification_stop), stop)
            .build()
    }

    companion object {
        const val ACTION_LISTEN = "com.voxai.local.LISTEN"
        const val ACTION_STOP = "com.voxai.local.STOP"
        private const val CHANNEL = "voxai.session"
        private const val NOTIFICATION_ID = 42
    }
}
