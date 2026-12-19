package com.voxai.local

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import com.voxai.local.runtime.VoxRuntime

/**
 * Process owner for [runtime].
 *
 * The activity can be recreated. The runtime, and the listening session it
 * tracks, stay with the application. Low-memory callbacks drop the vision cache.
 */
class VoxApp : Application() {
    lateinit var runtime: VoxRuntime
        private set
    private var lastWidthDp = -1
    private var lastHeightDp = -1

    override fun onCreate() {
        super.onCreate()
        runtime = VoxRuntime(this)
        lastWidthDp = resources.configuration.screenWidthDp
        lastHeightDp = resources.configuration.screenHeightDp
        registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) {
                val sizeChanged = newConfig.screenWidthDp != lastWidthDp || newConfig.screenHeightDp != lastHeightDp
                lastWidthDp = newConfig.screenWidthDp
                lastHeightDp = newConfig.screenHeightDp
                if (sizeChanged) runtime.onDisplayChanged()
            }

            override fun onLowMemory() {
                runtime.onLowMemory()
            }

            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) runtime.onLowMemory()
            }
        })
    }
}
