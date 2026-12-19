package com.voxai.local.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.voxai.local.MainActivity
import com.voxai.local.R
import com.voxai.local.VoxApp
import com.voxai.local.util.SafeLog
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Foreground data-sync service for user-started model downloads.
 *
 * Not exported. A phone call, app switch, screen lock, or fold does not
 * cancel the transfer. Progress lives on [com.voxai.local.runtime.VoxRuntime.setup].
 * [START_NOT_STICKY] so a killed process does not restart without a tap;
 * the `.part` file remains for Range resume.
 */
class ModelDownloadService : Service() {
    private val runtime by lazy { (application as VoxApp).runtime }
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val refresh = object : Runnable {
        override fun run() {
            if (!running.get()) return
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification())
            main.postDelayed(this, 500)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        if (intent?.action == ACTION_CANCEL) {
            runtime.cancelSetup()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(
                NOTIFICATION_ID,
                notification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } catch (_: Exception) {
            SafeLog.code("download.fgs.denied")
            runtime.failDownloadStart()
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running.compareAndSet(false, true)) {
            return START_NOT_STICKY
        }
        main.post(refresh)
        val action = intent?.action
        val repoId = intent?.getStringExtra(EXTRA_REPO).orEmpty()
        worker.execute {
            try {
                when (action) {
                    ACTION_ALTERNATIVE -> runtime.runAlternativeDownload(repoId)
                    else -> runtime.runRecommendedDownload()
                }
            } finally {
                running.set(false)
                main.removeCallbacks(refresh)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    /**
     * Android 15 dataSync quota. Stop the transfer, keep `.part` files, and
     * leave the foreground so the user can tap install to resume.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        SafeLog.code("download.fgs.timeout")
        runtime.pauseDownload()
        running.set(false)
        main.removeCallbacks(refresh)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        running.set(false)
        main.removeCallbacks(refresh)
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL,
            getString(R.string.download_channel),
            NotificationManager.IMPORTANCE_LOW,
        )
        channel.setShowBadge(false)
        channel.description = "Shows while a model download is running."
        manager.createNotificationChannel(channel)
    }

    private fun notification(): android.app.Notification {
        val setup = runtime.setup.value
        val percent = (setup.fraction.coerceIn(0f, 1f) * 100f).roundToInt()
        val open = PendingIntent.getActivity(
            this,
            3,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancel = PendingIntent.getBroadcast(
            this,
            4,
            Intent(this, DownloadCancelReceiver::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = setup.label.ifBlank { getString(R.string.download_text) }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("$text · $percent%")
            .setProgress(100, percent, setup.fraction <= 0f)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_stat, getString(R.string.download_cancel), cancel)
            .build()
    }

    companion object {
        const val ACTION_RECOMMENDED = "com.voxai.local.DOWNLOAD_RECOMMENDED"
        const val ACTION_ALTERNATIVE = "com.voxai.local.DOWNLOAD_ALTERNATIVE"
        const val ACTION_CANCEL = "com.voxai.local.DOWNLOAD_CANCEL"
        const val EXTRA_REPO = "repo"
        private const val CHANNEL = "voxai.download"
        private const val NOTIFICATION_ID = 43
    }
}
