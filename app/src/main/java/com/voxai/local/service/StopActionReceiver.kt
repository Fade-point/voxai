package com.voxai.local.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.voxai.local.VoxApp

/** Notification Stop action. Not exported. Forwards to [com.voxai.local.runtime.VoxRuntime.stopListening]. */
class StopActionReceiver : BroadcastReceiver() {
    /** Stop the session when the application object is a [com.voxai.local.VoxApp]. */
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? VoxApp ?: return
        app.runtime.stopListening()
    }
}
