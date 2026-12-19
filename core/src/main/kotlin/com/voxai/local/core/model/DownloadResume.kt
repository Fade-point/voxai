package com.voxai.local.core.model

/**
 * HTTP Range resume rules for a `.part` download.
 *
 * Offset 0 is a fresh GET. A partial file sends `Range: bytes=<offset>-`.
 * 206 appends, 200 restarts from byte 0, and 416 verifies when the size
 * already matches. Transient failures keep the `.part` file.
 */
object DownloadResume {
    const val PART_SUFFIX = ".part"

    fun shouldResume(offset: Long, expectedBytes: Long): Boolean {
        if (offset <= 0L) return false
        if (expectedBytes > 0L && offset >= expectedBytes) return false
        return true
    }

    fun rangeHeader(offset: Long): String = "bytes=$offset-"

    /** Start byte from `Content-Range: bytes start-end/total`, or null. */
    fun contentRangeStart(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val trimmed = header.trim()
        if (!trimmed.startsWith("bytes", ignoreCase = true)) return null
        val spec = trimmed.substring(5).trim()
        val startText = spec.substringBefore('-').trim()
        return startText.toLongOrNull()?.takeIf { it >= 0L }
    }

    fun decide(
        status: Int,
        offset: Long,
        expectedBytes: Long,
        contentRange: String?,
        partBytes: Long,
    ): ResumeDecision {
        if (offset > 0L && expectedBytes > 0L && offset > expectedBytes) {
            return ResumeDecision.RESTART
        }
        return when (status) {
            206 -> {
                val start = contentRangeStart(contentRange)
                if (start != null && start == offset) ResumeDecision.APPEND
                else ResumeDecision.RESTART
            }
            200 -> if (offset > 0L) ResumeDecision.RESTART else ResumeDecision.WRITE_FROM_ZERO
            416 -> {
                if (expectedBytes > 0L && partBytes == expectedBytes) ResumeDecision.VERIFY_EXISTING
                else ResumeDecision.RESTART
            }
            in 200..299 -> ResumeDecision.WRITE_FROM_ZERO
            else -> ResumeDecision.FAIL
        }
    }

    /** Keep `.part` after a drop or pause. Delete only on cancel or a bad hash. */
    fun keepPart(cancelled: Boolean, hashMismatch: Boolean, corrupt: Boolean): Boolean {
        return !cancelled && !hashMismatch && !corrupt
    }
}

enum class ResumeDecision {
    WRITE_FROM_ZERO,
    APPEND,
    RESTART,
    VERIFY_EXISTING,
    FAIL,
}
