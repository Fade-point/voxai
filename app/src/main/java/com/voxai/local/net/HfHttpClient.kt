package com.voxai.local.net

import com.voxai.local.core.io.BoundedIo
import com.voxai.local.core.model.DownloadResume
import com.voxai.local.core.model.DownloadVerifier
import com.voxai.local.core.model.ResumeDecision
import com.voxai.local.core.model.Sha256
import com.voxai.local.core.net.HfNetworkPolicy
import com.voxai.local.core.net.PolicyDecision
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** One completed GET. [linkedEtag] is the Hugging Face `X-Linked-Etag` when it is a SHA-256. */
data class HfDownload(
    val sha256: String,
    val bytes: Long,
    val linkedEtag: String?,
    val status: Int = 200,
    val cdnEtag: String? = null,
)

private data class OpenedHop(
    val connection: HttpURLConnection,
    val linkedEtag: String?,
)

/**
 * GET and HEAD against the model host.
 *
 * Redirects are not followed by the platform. Each hop is checked again.
 * The only request header that identifies the app is the static user agent.
 * A `.part` file resumes with `Range` when the offset is inside the expected size.
 * `X-Linked-Etag` is remembered across hops. A CDN `ETag` is never a SHA-256.
 */
class HfHttpClient {
    fun getText(url: String, cancelled: () -> Boolean = { false }): String {
        val opened = open(url, "GET", cancelled, rangeStart = 0L)
        val connection = opened.connection
        return try {
            val status = connection.responseCode
            if (status !in 200..299) error("status-$status")
            connection.inputStream.bufferedReader().use { BoundedIo.readChars(it, MAX_TEXT) }
        } finally {
            connection.disconnect()
        }
    }

    fun download(
        url: String,
        dest: File,
        expectedBytes: Long,
        cancelled: () -> Boolean,
        onRead: (Long) -> Unit,
        allowResume: Boolean = true,
    ): HfDownload {
        dest.parentFile?.mkdirs()
        if (!allowResume && dest.exists()) DownloadResume.truncate(dest)
        var offset = if (dest.isFile) dest.length() else 0L
        if (expectedBytes > 0L && offset > expectedBytes) {
            DownloadResume.truncate(dest)
            offset = 0L
        }
        if (expectedBytes > 0L && offset == expectedBytes && dest.isFile) {
            val digest = hash(dest)
            onRead(offset)
            return HfDownload(digest, offset, null)
        }
        val resume = allowResume && DownloadResume.shouldResume(offset, expectedBytes)
        val opened = open(url, "GET", cancelled, rangeStart = if (resume) offset else 0L)
        val connection = opened.connection
        try {
            val status = connection.responseCode
            val contentRange = connection.getHeaderField("Content-Range")
            val decision = DownloadResume.decide(status, if (resume) offset else 0L, expectedBytes, contentRange, dest.length())
            when (decision) {
                ResumeDecision.VERIFY_EXISTING -> {
                    val digest = hash(dest)
                    onRead(dest.length())
                    return finished(digest, dest.length(), opened, connection, status)
                }
                ResumeDecision.FAIL -> error("status-$status")
                ResumeDecision.RESTART -> {
                    DownloadResume.preparePart(dest, decision)
                    connection.disconnect()
                    return downloadFresh(url, dest, cancelled, onRead)
                }
                ResumeDecision.APPEND, ResumeDecision.WRITE_FROM_ZERO -> {
                    val append = DownloadResume.preparePart(dest, decision)
                    copyBody(connection, dest, append, cancelled, onRead)
                }
            }
            val digest = hash(dest)
            return finished(digest, dest.length(), opened, connection, status)
        } catch (error: Exception) {
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadFresh(
        url: String,
        dest: File,
        cancelled: () -> Boolean,
        onRead: (Long) -> Unit,
    ): HfDownload {
        val opened = open(url, "GET", cancelled, rangeStart = 0L)
        val connection = opened.connection
        try {
            val status = connection.responseCode
            if (status !in 200..299) error("status-$status")
            DownloadResume.truncate(dest)
            copyBody(connection, dest, append = false, cancelled, onRead)
            return finished(hash(dest), dest.length(), opened, connection, status)
        } catch (error: Exception) {
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun copyBody(
        connection: HttpURLConnection,
        dest: File,
        append: Boolean,
        cancelled: () -> Boolean,
        onRead: (Long) -> Unit,
    ) {
        var total = if (append && dest.isFile) dest.length() else 0L
        connection.inputStream.use { input ->
            FileOutputStream(dest, append).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    if (cancelled()) error("cancelled")
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    output.write(buffer, 0, count)
                    total += count
                    onRead(total)
                }
            }
        }
    }

    private fun open(url: String, method: String, cancelled: () -> Boolean, rangeStart: Long): OpenedHop {
        if (!HfNetworkPolicy.methodAllowed(method)) error("method")
        var current = url
        var followed = 0
        var linkedEtag: String? = null
        while (true) {
            if (cancelled()) error("cancelled")
            val decision = HfNetworkPolicy.validate(current)
            if (decision is PolicyDecision.Deny) error(decision.reason)
            val allowed = decision as PolicyDecision.Allow
            val connection = (URL(allowed.url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = method
                setRequestProperty("User-Agent", HfNetworkPolicy.USER_AGENT)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Encoding", "identity")
                if (rangeStart > 0L) setRequestProperty("Range", DownloadResume.rangeHeader(rangeStart))
                connectTimeout = 20_000
                readTimeout = 60_000
                useCaches = false
            }
            val status = connection.responseCode
            val hopLinked = connection.getHeaderField("X-Linked-Etag")
            if (!hopLinked.isNullOrBlank()) linkedEtag = hopLinked
            if (status !in HfNetworkPolicy.REDIRECT_STATUSES) {
                return OpenedHop(connection, linkedEtag)
            }
            val location = connection.getHeaderField("Location")
            connection.disconnect()
            val next = HfNetworkPolicy.redirect(allowed.url, status, location, followed)
            if (next is PolicyDecision.Deny) error(next.reason)
            followed += 1
            current = (next as PolicyDecision.Allow).url
        }
    }

    private fun finished(
        digest: String,
        bytes: Long,
        opened: OpenedHop,
        connection: HttpURLConnection,
        status: Int,
    ): HfDownload {
        val linked = DownloadVerifier.digestFromHeaders(
            opened.linkedEtag ?: connection.getHeaderField("X-Linked-Etag"),
            connection.getHeaderField("ETag"),
        )
        return HfDownload(
            sha256 = digest,
            bytes = bytes,
            linkedEtag = linked,
            status = status,
            cdnEtag = connection.getHeaderField("ETag"),
        )
    }

    private fun hash(file: File): String {
        file.inputStream().use { input ->
            return Sha256.hexStreaming { buffer -> input.read(buffer) }
        }
    }

    private companion object {
        const val MAX_TEXT = 2_000_000
    }
}
