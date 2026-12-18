package com.voxai.local.data

import android.content.Context

/** Remembers that the setup guide was finished. Stored in the private prefs file `voxai_prefs`. */
class OnboardingStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** True after the user finishes the guide. Default is false. */
    fun isDone(): Boolean = prefs.getBoolean(KEY_DONE, false)

    /** Persist the guide flag. `false` shows the guide again from the status card. */
    fun setDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_DONE, done).apply()
    }

    companion object {
        private const val PREFS = "voxai_prefs"
        private const val KEY_DONE = "onboarding_done"
    }
}
