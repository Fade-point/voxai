package com.voxai.local.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.voxai.local.MainActivity
import com.voxai.local.R
import com.voxai.local.VoxApp
import android.content.pm.PackageManager
import android.graphics.drawable.Icon

/**
 * Quick Settings tile.
 *
 * Starts or stops listening. Without microphone permission it opens [com.voxai.local.MainActivity]
 * instead of starting the foreground service.
 */
class VoxTileService : TileService() {
    /** Refresh the tile when the shade is shown. */
    override fun onStartListening() {
        refresh()
    }

    /** Toggle the session, or open the activity when the microphone is not granted. */
    override fun onClick() {
        val runtime = (application as VoxApp).runtime
        if (runtime.state.value.listening) {
            runtime.stopListening()
        } else if (
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pending = PendingIntent.getActivity(this, 2, intent, PendingIntent.FLAG_IMMUTABLE)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } else {
            runtime.startListening()
        }
        refresh()
    }

    private fun refresh() {
        val listening = (application as VoxApp).runtime.state.value.listening
        qsTile?.apply {
            label = getString(R.string.tile_label)
            icon = Icon.createWithResource(this@VoxTileService, R.drawable.ic_stat)
            state = if (listening) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            subtitle = if (listening) "Listening" else "Off"
            updateTile()
        }
    }
}
