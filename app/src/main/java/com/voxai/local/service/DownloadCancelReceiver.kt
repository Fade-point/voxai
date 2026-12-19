package com.voxai.local.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.voxai.local.VoxApp

/** Notification Cancel action for a model download. Not exported. */
class DownloadCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? VoxApp ?: return
        app.runtime.cancelSetup()
    }
}
