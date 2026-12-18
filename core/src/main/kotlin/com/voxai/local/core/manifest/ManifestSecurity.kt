package com.voxai.local.core.manifest

/**
 * Pure check of a manifest XML string.
 *
 * The Gradle task `verifyNoForbiddenPermissions` enforces the same permission
 * list and the same backup and cleartext flags on the merged release manifest.
 */
object ManifestSecurity {
    val forbiddenPermissions: List<String> = listOf(
        "android.permission.INTERNET",
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.ACCESS_WIFI_STATE",
        "android.permission.CHANGE_NETWORK_STATE",
        "android.permission.CHANGE_WIFI_STATE",
        "android.permission.CHANGE_WIFI_MULTICAST_STATE",
    )

    /**
     * Names of forbidden permissions found in [manifestXml], plus
     * `usesCleartextTraffic` or `allowBackup` when those attributes are true.
     * An empty list means the snippet passed.
     */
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
