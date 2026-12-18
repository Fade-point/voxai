package com.voxai.local.util

import android.util.Log

object SafeLog {
    private val code = Regex("[A-Za-z0-9_.:-]{1,64}")

    fun code(event: String) {
        if (!code.matches(event)) return
        Log.i("VoxAI", event)
    }
}
