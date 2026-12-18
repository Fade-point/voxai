package com.voxai.local.core.catalog

import java.util.Locale

/** Decimal size label, matching the 4.21 GB bundle total. */
fun formatStorage(bytes: Long): String {
    if (bytes < 0) return "0 B"
    if (bytes < 1000) return "$bytes B"
    val gb = bytes / 1_000_000_000.0
    if (gb >= 1.0) return String.format(Locale.US, "%.2f GB", gb)
    val mb = bytes / 1_000_000.0
    if (mb >= 1.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.1f KB", bytes / 1_000.0)
}
