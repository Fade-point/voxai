package com.voxai.local.data

import android.content.Context

class OnboardingStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(LocalPrefs.FILE, Context.MODE_PRIVATE)

    fun isDone(): Boolean = prefs.getBoolean(KEY_DONE, false)

    fun setDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_DONE, done).apply()
    }

    companion object {
        private const val KEY_DONE = "onboarding_done"
    }
}
