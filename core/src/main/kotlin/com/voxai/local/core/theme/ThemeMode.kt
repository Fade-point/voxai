package com.voxai.local.core.theme

enum class ThemeMode(val stored: String) {
    BRIGHT("bright"),
    DARK("dark"),
    SYSTEM("system"),
    ;

    fun resolveDark(systemDark: Boolean): Boolean = when (this) {
        BRIGHT -> false
        DARK -> true
        SYSTEM -> systemDark
    }

    companion object {
        fun fromStored(raw: String?): ThemeMode {
            val key = raw?.trim()?.lowercase() ?: return SYSTEM
            return entries.firstOrNull { it.stored == key } ?: SYSTEM
        }
    }
}

fun isSystemDark(uiMode: Int): Boolean = (uiMode and NIGHT_MASK) == NIGHT_YES

private const val NIGHT_MASK = 0x30
private const val NIGHT_YES = 0x20
