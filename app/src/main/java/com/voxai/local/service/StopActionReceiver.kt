package com.voxai.local.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.voxai.local.VoxApp

class StopActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? VoxApp ?: return
        app.runtime.stopListening()
    }
}
