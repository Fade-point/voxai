package com.voxai.local.data

import android.content.Context
import android.content.SharedPreferences
import com.voxai.local.core.theme.KeyValueStore
import com.voxai.local.core.theme.ThemeMode
import com.voxai.local.core.theme.ThemeSettings

class ThemeStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(LocalPrefs.FILE, Context.MODE_PRIVATE)
    private val settings = ThemeSettings(SharedPrefsStore(prefs))
    private val listeners = LinkedHashSet<SharedPreferences.OnSharedPreferenceChangeListener>()

    fun current(): ThemeMode = settings.get()

    fun update(mode: ThemeMode) {
        settings.set(mode)
    }

    fun listen(onChange: (ThemeMode) -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == ThemeSettings.KEY) onChange(current())
        }
        synchronized(listeners) { listeners.add(listener) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return {
            synchronized(listeners) { listeners.remove(listener) }
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
}

private class SharedPrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun getString(key: String, defaultValue: String?): String? = prefs.getString(key, defaultValue)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }
}
