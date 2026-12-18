package com.voxai.local.core.model

import java.io.File

/** Result of comparing a download to a pinned digest or a linked etag. */
sealed class HashDecision {
    data object Match : HashDecision()
    data class Mismatch(val reason: String) : HashDecision()
}

/**
 * SHA-256 gate for a finished download.
 *
 * A pinned digest wins. When there is no pin, the 64-hex linked etag (the
 * LFS object id) must match the bytes. A missing or short checksum fails.
 */
object DownloadVerifier {
    fun decide(pinnedSha256: String?, linkedEtag: String?, actualSha256: String): HashDecision {
        val actual = actualSha256.trim()
        val pin = pinnedSha256?.trim().orEmpty()
        if (pin.isNotEmpty()) {
            return if (Sha256.matches(pin, actual)) HashDecision.Match else HashDecision.Mismatch("sha256-mismatch")
        }
        val etag = normalizeEtag(linkedEtag)
        if (etag.isEmpty()) return HashDecision.Mismatch("checksum-missing")
        if (!Sha256.matches(etag, actual)) return HashDecision.Mismatch("etag-mismatch")
        return HashDecision.Match
    }

    /** Header or LFS oid, without quotes or a `sha256:` prefix. Empty when it is not 64 hex chars. */
    fun normalizeEtag(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var value = raw.trim()
        if (value.startsWith("W/", ignoreCase = true)) value = value.substring(2).trim()
        value = value.trim('"').trim()
        if (value.startsWith("sha256:", ignoreCase = true)) value = value.substring(7)
        return if (Sha256.matches(value, value)) value.lowercase() else ""
    }
}

/** Free-space check before a multi-gigabyte model download. */
object StoragePlan {
    const val HEADROOM_BYTES = 64L * 1024 * 1024

    fun fits(availableBytes: Long, neededBytes: Long, headroomBytes: Long = HEADROOM_BYTES): Boolean {
        if (neededBytes < 0 || availableBytes < 0) return false
        return availableBytes >= neededBytes + headroomBytes
    }
}

/**
 * Rejects a model filename or relative path that could escape `filesDir/models`.
 *
 * Remote names are a single safe segment. Local slots may use `fluid/` plus
 * one safe segment. `..`, separators inside a segment, and NUL are refused.
 */
object ModelPathGuard {
    private val SEGMENT = Regex("^[A-Za-z0-9._-]{1,180}$")

    fun safeFileName(raw: String): String? {
        if (raw.isEmpty() || raw.length > 180) return null
        if (raw.any { it == '/' || it == '\\' || it == '\u0000' }) return null
        if (raw.contains("..") || raw == "." || raw == "..") return null
        if (!SEGMENT.matches(raw)) return null
        return raw
    }

    /**
     * Canonical file for [relative] under [modelsDir], or null when the path
     * would leave that directory.
     */
    fun resolveUnder(modelsDir: File, relative: String): File? {
        if (relative.isEmpty() || relative.length > 240) return null
        if (relative.any { it == '\\' || it == '\u0000' }) return null
        if (relative.startsWith("/") || relative.contains("..")) return null
        val parts = relative.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." || !SEGMENT.matches(it) }) return null
        val root = modelsDir.canonicalFile
        val target = File(root, relative).canonicalFile
        val prefix = root.path + File.separator
        if (!target.path.startsWith(prefix)) return null
        return target
    }
}

/** One archive member before it is written. */
data class ArchiveEntry(
    val name: String,
    val size: Long,
    val symlink: Boolean,
    val directory: Boolean,
)

/**
 * Zip-slip and tar-slip checks.
 *
 * Every file member must canonicalize under [destDir]. Symlinks, absolute
 * names, `..`, and archives over the entry or byte cap are rejected.
 */
object ArchiveGuard {
    const val MAX_ENTRIES = 64
    const val MAX_TOTAL_BYTES = 8L * 1024 * 1024 * 1024

    /** Null when the archive may be extracted. Otherwise a short reason code. */
    fun problem(entries: List<ArchiveEntry>, destDir: File): String? {
        if (entries.size > MAX_ENTRIES) return "too-many-entries"
        val files = entries.filter { !it.directory }
        if (files.sumOf { it.size.coerceAtLeast(0) } > MAX_TOTAL_BYTES) return "too-large"
        val root = destDir.canonicalFile
        val prefix = root.path + File.separator
        for (entry in entries) {
            if (entry.symlink) return "symlink"
            if (entry.size < 0) return "size"
            val relative = entry.name.replace('\\', '/')
            if (relative.isEmpty() || relative.contains('\u0000')) return "name"
            if (relative.startsWith("/") || relative.startsWith("../") || relative == ".." || relative.contains("/../") || relative.endsWith("/..")) {
                return "traversal"
            }
            if (relative.split('/').any { it == ".." || it == "." }) return "traversal"
            if (!entry.directory) {
                val target = File(root, relative).canonicalFile
                if (!target.path.startsWith(prefix)) return "traversal"
            }
        }
        return null
    }
}
