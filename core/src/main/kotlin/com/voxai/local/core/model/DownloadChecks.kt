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
 * A pinned digest wins. The bytes on disk are the only integrity check.
 * A CDN `ETag` is not a SHA-256: Hugging Face Xet bridges send a 64-hex
 * object hash that is unrelated to the file digest. Only `X-Linked-Etag`
 * from the Hugging Face hop may be treated as a linked SHA-256, and even
 * then the downloaded bytes must still match. When there is no pin, that
 * linked digest must match the bytes. A missing or short checksum fails.
 */
object DownloadVerifier {
    fun decide(pinnedSha256: String?, linkedEtag: String?, actualSha256: String): HashDecision {
        val actual = actualSha256.trim()
        val pin = pinnedSha256?.trim().orEmpty()
        if (pin.isNotEmpty()) {
            return if (Sha256.matches(pin, actual)) HashDecision.Match else HashDecision.Mismatch("sha256-mismatch")
        }
        val etag = linkedSha256(linkedEtag)
        if (etag.isEmpty()) return HashDecision.Mismatch("checksum-missing")
        if (!Sha256.matches(etag, actual)) return HashDecision.Mismatch("etag-mismatch")
        return HashDecision.Match
    }

    /**
     * SHA-256 taken from `X-Linked-Etag` only. A CDN `ETag`, including a
     * 64-hex Xet hash, is ignored so it cannot reject a matching file.
     */
    fun linkedSha256(xLinkedEtag: String?): String = normalizeEtag(xLinkedEtag)

    /**
     * Digest a downloader may keep from response headers.
     * [etag] is accepted only so callers can pass the CDN header through;
     * it is never treated as a content SHA-256.
     */
    fun digestFromHeaders(xLinkedEtag: String?, etag: String?): String? {
        val linked = linkedSha256(xLinkedEtag)
        if (linked.isNotEmpty()) return linked
        // CDN ETag / Xet hash / git SHA-1 must not become a SHA-256 pin.
        if (!etag.isNullOrBlank()) return null
        return null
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

    fun checksumMessage(fileName: String): String {
        val name = fileName.trim().ifEmpty { "model file" }
        return "The download checksum did not match for $name."
    }

    fun sizeMessage(fileName: String): String {
        val name = fileName.trim().ifEmpty { "model file" }
        return "The file size does not match for $name."
    }
}

/** One finished HTTP body plus the headers a checksum gate may inspect. */
data class FinishedDownload(
    val status: Int,
    val sha256: String,
    val bytes: Long,
    val xLinkedEtag: String?,
    val etag: String?,
)

/**
 * Integrity result for one catalog file after the body is on disk.
 * A matching pinned SHA-256 succeeds even when the CDN ETag is a Xet hash.
 */
object DownloadIntegrity {
    fun verify(
        pinnedSha256: String,
        expectedBytes: Long,
        fileName: String,
        download: FinishedDownload,
    ): HashDecision {
        if (expectedBytes > 0L && download.bytes != expectedBytes) {
            return HashDecision.Mismatch(DownloadVerifier.sizeMessage(fileName))
        }
        val linked = DownloadVerifier.digestFromHeaders(download.xLinkedEtag, download.etag)
        return when (DownloadVerifier.decide(pinnedSha256, linked, download.sha256)) {
            is HashDecision.Match -> HashDecision.Match
            is HashDecision.Mismatch -> HashDecision.Mismatch(DownloadVerifier.checksumMessage(fileName))
        }
    }
}

/** Byte-weighted progress for a multi-file bundle. */
object BundleProgress {
    fun fraction(bytesRead: Long, bytesTotal: Long): Float {
        if (bytesTotal <= 0L) return 0f
        return (bytesRead.toDouble() / bytesTotal.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    fun completed(priorBytes: Long, fileBytesRead: Long, fileBytesTotal: Long): Long {
        val current = fileBytesRead.coerceAtLeast(0L).let { read ->
            if (fileBytesTotal > 0L) read.coerceAtMost(fileBytesTotal) else read
        }
        return priorBytes.coerceAtLeast(0L) + current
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
