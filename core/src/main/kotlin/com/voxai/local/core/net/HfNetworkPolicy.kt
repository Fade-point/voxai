package com.voxai.local.core.net

/**
 * Host, scheme, port, and redirect rules for model download.
 *
 * The only hosts are huggingface.co, hf.co, and their real subdomains.
 * A suffix such as `huggingface.co.evil.com` or `evilhf.co` does not match.
 * The HTTP client lives in the app network package and must follow [redirect]
 * instead of accepting an automatic redirect.
 */
object HfNetworkPolicy {
    const val USER_AGENT = "VoxAI/1.2.0"
    const val MAX_REDIRECTS = 5
    val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)

    fun methodAllowed(method: String): Boolean = method == "GET" || method == "HEAD"

    /** Lowercased host with one trailing dot removed, or null when the host is not a DNS name. */
    fun normalizeHost(raw: String): String? {
        var host = raw.trim().lowercase()
        if (host.endsWith(".")) host = host.dropLast(1)
        if (host.isEmpty() || host.length > 253) return null
        if (host.any { it.isWhitespace() || it == '/' || it == '\\' || it == '@' || it == ':' || it == '%' }) {
            return null
        }
        if (host.startsWith(".") || host.contains("..")) return null
        val labels = host.split('.')
        if (labels.size < 2) return null
        if (labels.any { label ->
                label.isEmpty() ||
                    label.length > 63 ||
                    label.startsWith("-") ||
                    label.endsWith("-") ||
                    label.any { char -> !char.isLetterOrDigit() && char != '-' }
            }
        ) {
            return null
        }
        return host
    }

    fun isIpLiteral(host: String): Boolean {
        val normalized = host.trim().lowercase().removeSuffix(".")
        if (normalized.startsWith("[")) return true
        if (':' in normalized) return true
        return IPV4.matches(normalized)
    }

    /** True only for huggingface.co, hf.co, and a dot-separated subdomain of those. */
    fun hostAllowed(host: String): Boolean {
        val normalized = normalizeHost(host) ?: return false
        if (isIpLiteral(normalized)) return false
        return normalized == "huggingface.co" ||
            normalized.endsWith(".huggingface.co") ||
            normalized == "hf.co" ||
            normalized.endsWith(".hf.co")
    }

    fun validate(raw: String): PolicyDecision {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 4096) return PolicyDecision.Deny("empty")
        if (trimmed.any { it == '\u0000' || it == '\\' || it.isISOControl() || it == '@' || it.isWhitespace() }) {
            return PolicyDecision.Deny(if ('@' in trimmed) "userinfo" else "illegal-character")
        }
        val schemeMark = trimmed.indexOf("://")
        if (schemeMark <= 0) return PolicyDecision.Deny("scheme")
        val scheme = trimmed.substring(0, schemeMark).lowercase()
        if (scheme != "https") return PolicyDecision.Deny("scheme")
        val rest = trimmed.substring(schemeMark + 3)
        if (rest.isEmpty()) return PolicyDecision.Deny("host")
        val cut = rest.indexOfAny(charArrayOf('/', '?', '#'))
        val authority = if (cut >= 0) rest.substring(0, cut) else rest
        val tail = if (cut >= 0) rest.substring(cut) else ""
        if (authority.isEmpty() || authority.startsWith("[")) return PolicyDecision.Deny("ip-literal")
        val split = splitPort(authority) ?: return PolicyDecision.Deny("port")
        if (split.second != 443) return PolicyDecision.Deny("port")
        val host = normalizeHost(split.first) ?: return PolicyDecision.Deny("host")
        if (isIpLiteral(host)) return PolicyDecision.Deny("ip-literal")
        if (!hostAllowed(host)) return PolicyDecision.Deny("host")
        if (!pathAllowed(tail)) return PolicyDecision.Deny("path")
        val path = when {
            tail.isEmpty() -> "/"
            tail.startsWith("?") || tail.startsWith("#") -> "/$tail"
            else -> tail
        }
        return PolicyDecision.Allow("https://$host$path", host)
    }

    /**
     * Next request after a redirect.
     *
     * [followed] is how many redirects have already been taken. The cap is
     * [MAX_REDIRECTS]. The location is resolved against [current] and then
     * checked with [validate]. A location that leaves the allowlist is denied.
     */
    fun redirect(current: String, status: Int, location: String?, followed: Int): PolicyDecision {
        if (status !in REDIRECT_STATUSES) return PolicyDecision.Deny("status")
        if (followed >= MAX_REDIRECTS) return PolicyDecision.Deny("redirect-cap")
        if (location.isNullOrBlank()) return PolicyDecision.Deny("location")
        val resolved = resolve(current, location.trim()) ?: return PolicyDecision.Deny("location")
        return when (val decision = validate(resolved)) {
            is PolicyDecision.Allow -> decision
            is PolicyDecision.Deny -> PolicyDecision.Deny("redirect-${decision.reason}")
        }
    }

    fun resolve(base: String, location: String): String? {
        val trimmed = location.trim()
        if (trimmed.contains("://")) return trimmed
        val allowed = validate(base) as? PolicyDecision.Allow ?: return null
        val afterScheme = allowed.url.removePrefix("https://")
        val slash = afterScheme.indexOf('/')
        val host = if (slash >= 0) afterScheme.substring(0, slash) else afterScheme
        val pathAndMore = if (slash >= 0) afterScheme.substring(slash) else "/"
        val pathOnly = pathAndMore.substringBefore('?').substringBefore('#')
        if (trimmed.startsWith("//")) return "https:$trimmed"
        if (trimmed.startsWith("/")) return "https://$host$trimmed"
        if (trimmed.startsWith("?")) return "https://$host$pathOnly$trimmed"
        val dir = pathOnly.trimEnd('/').substringBeforeLast('/', "")
        val prefix = if (dir.isEmpty()) "" else "/$dir"
        return "https://$host$prefix/$trimmed"
    }

    private fun pathAllowed(tail: String): Boolean {
        val path = when {
            tail.isEmpty() -> "/"
            tail.startsWith("?") || tail.startsWith("#") -> "/"
            else -> tail.substringBefore('?').substringBefore('#')
        }
        if (path.contains("//")) return false
        return path.split('/').none { it == "." || it == ".." }
    }

    private fun splitPort(authority: String): Pair<String, Int>? {
        val colon = authority.lastIndexOf(':')
        if (colon < 0) return authority to 443
        val host = authority.substring(0, colon)
        val portText = authority.substring(colon + 1)
        if (host.isEmpty() || portText.isEmpty() || portText.any { !it.isDigit() }) return null
        val port = portText.toIntOrNull() ?: return null
        if (port !in 1..65535) return null
        return host to port
    }

    private val IPV4 = Regex("""^(\d{1,3}\.){3}\d{1,3}$""")
}

sealed class PolicyDecision {
    data class Allow(val url: String, val host: String) : PolicyDecision()
    data class Deny(val reason: String) : PolicyDecision()
}
