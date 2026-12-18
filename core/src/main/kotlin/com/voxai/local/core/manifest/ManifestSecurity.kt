package com.voxai.local.core.manifest

object ManifestSecurity {
    val forbiddenPermissions: List<String> = listOf(
        "android.permission.INTERNET",
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.ACCESS_WIFI_STATE",
        "android.permission.CHANGE_NETWORK_STATE",
        "android.permission.CHANGE_WIFI_STATE",
        "android.permission.CHANGE_WIFI_MULTICAST_STATE",
    )

    fun violations(manifestXml: String): List<String> {
        val found = mutableListOf<String>()
        for (permission in forbiddenPermissions) {
            if (manifestXml.contains(permission)) found += permission
        }
        if (Regex("""android:usesCleartextTraffic\s*=\s*"true"""").containsMatchIn(manifestXml)) {
            found += "usesCleartextTraffic"
        }
        if (Regex("""android:allowBackup\s*=\s*"true"""").containsMatchIn(manifestXml)) {
            found += "allowBackup"
        }
        return found
    }
}
