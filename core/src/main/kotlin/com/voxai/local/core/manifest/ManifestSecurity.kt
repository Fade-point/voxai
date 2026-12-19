package com.voxai.local.core.manifest

/**
 * Exact permission allowlist for the release manifest.
 *
 * Microphone, overlay, and settings permissions stay. Model download may add
 * only [INTERNET] and [ACCESS_NETWORK_STATE]. A background download may add
 * `FOREGROUND_SERVICE_DATA_SYNC`. Anything else is a violation.
 * Backup, cleartext, debuggable, and the network security config are required
 * to be the hardened values.
 */
object ManifestSecurity {
    const val INTERNET = "android.permission.INTERNET"
    const val ACCESS_NETWORK_STATE = "android.permission.ACCESS_NETWORK_STATE"

    val allowedPermissions: List<String> = listOf(
        INTERNET,
        ACCESS_NETWORK_STATE,
        "android.permission.RECORD_AUDIO",
        "android.permission.FOREGROUND_SERVICE",
        "android.permission.FOREGROUND_SERVICE_MICROPHONE",
        "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.SYSTEM_ALERT_WINDOW",
        "android.permission.MODIFY_AUDIO_SETTINGS",
        "android.permission.WRITE_SETTINGS",
        // AndroidX adds this signature permission so its receivers stay unexported.
        "com.voxai.local.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
    )

    private val permissionPattern =
        Regex("""<uses-permission(?:-sdk-\d+)?\b[^>]*\bandroid:name\s*=\s*"([^"]+)"""")

    /**
     * Problems in [manifestXml]. An empty list means the snippet matches the
     * allowlist and the hardened application flags.
     */
    fun violations(manifestXml: String): List<String> {
        val found = mutableListOf<String>()
        for (match in permissionPattern.findAll(manifestXml)) {
            val name = match.groupValues[1]
            if (name !in allowedPermissions) found += name
        }
        if (!Regex("""android:allowBackup\s*=\s*"false"""").containsMatchIn(manifestXml)) {
            found += "allowBackup"
        }
        val cleartextTrue = Regex("""android:usesCleartextTraffic\s*=\s*"true"""").containsMatchIn(manifestXml)
        val cleartextFalse = Regex("""android:usesCleartextTraffic\s*=\s*"false"""").containsMatchIn(manifestXml)
        if (cleartextTrue || !cleartextFalse) found += "usesCleartextTraffic"
        if (Regex("""android:debuggable\s*=\s*"true"""").containsMatchIn(manifestXml)) {
            found += "debuggable"
        }
        if (!Regex("""android:debuggable\s*=\s*"false"""").containsMatchIn(manifestXml)) {
            found += "debuggable"
        }
        if (!Regex("""android:networkSecurityConfig\s*=\s*"@xml/network_security_config"""").containsMatchIn(manifestXml)) {
            found += "networkSecurityConfig"
        }
        return found.distinct()
    }
}
