package com.voxai.local.core.theme

interface KeyValueStore {
    fun getString(key: String, defaultValue: String?): String?
    fun putString(key: String, value: String)
}

class ThemeSettings(private val store: KeyValueStore) {
    fun get(): ThemeMode = ThemeMode.fromStored(store.getString(KEY, null))

    fun set(mode: ThemeMode) {
        store.putString(KEY, mode.stored)
    }

    companion object {
        const val KEY = "theme_mode"
    }
}
