package com.voxai.local.net

import com.voxai.local.core.io.BoundedIo
import com.voxai.local.core.model.Sha256
import com.voxai.local.core.net.HfNetworkPolicy
import com.voxai.local.core.net.PolicyDecision
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** One completed GET. [linkedEtag] is the content digest header when the host sent one. */
data class HfDownload(
    val sha256: String,
    val bytes: Long,
    val linkedEtag: String?,
)

/**
 * GET and HEAD against the model host.
 *
 * Redirects are not followed by the platform. Each hop is checked again.
 * The only request header that identifies the app is the static user agent.
 */
class HfHttpClient {
    fun getText(url: String, cancelled: () -> Boolean = { false }): String {
        val connection = open(url, "GET", cancelled)
        return try {
            val status = connection.responseCode
            if (status !in 200..299) error("status-$status")
            connection.inputStream.bufferedReader().use { BoundedIo.readChars(it, MAX_TEXT) }
        } finally {
            connection.disconnect()
        }
    }

    fun download(url: String, dest: File, cancelled: () -> Boolean, onRead: (Long) -> Unit): HfDownload {
        val connection = open(url, "GET", cancelled)
        try {
            val status = connection.responseCode
            if (status !in 200..299) error("status-$status")
            val etag = connection.getHeaderField("X-Linked-Etag") ?: connection.getHeaderField("ETag")
            dest.parentFile?.mkdirs()
            if (dest.exists()) dest.delete()
            var total = 0L
            connection.inputStream.use { input ->
                dest.outputStream().use { output ->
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
            val digest = hash(dest)
            return HfDownload(digest, total, etag)
        } catch (error: Exception) {
            dest.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String, method: String, cancelled: () -> Boolean): HttpURLConnection {
        if (!HfNetworkPolicy.methodAllowed(method)) error("method")
        var current = url
        var followed = 0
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
                connectTimeout = 20_000
                readTimeout = 60_000
                useCaches = false
            }
            val status = connection.responseCode
            if (status !in HfNetworkPolicy.REDIRECT_STATUSES) return connection
            val location = connection.getHeaderField("Location")
            connection.disconnect()
            val next = HfNetworkPolicy.redirect(allowed.url, status, location, followed)
            if (next is PolicyDecision.Deny) error(next.reason)
            followed += 1
            current = (next as PolicyDecision.Allow).url
        }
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
