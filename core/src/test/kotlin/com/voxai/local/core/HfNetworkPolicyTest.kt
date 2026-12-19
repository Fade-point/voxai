package com.voxai.local.core

import com.voxai.local.core.net.HfNetworkPolicy
import com.voxai.local.core.net.PolicyDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HfNetworkPolicyTest {
    @Test
    fun allowsHuggingFaceAndXetHosts() {
        val allowed = listOf(
            "https://huggingface.co/bartowski/Sico-GUI-4B-GGUF/resolve/main/file.gguf",
            "https://www.huggingface.co/api/models",
            "https://huggingface.co./api/models",
            "https://hf.co/FluidVoice-Labs/fluid-speech-pro-onnx",
            "https://us.aws.cdn.hf.co/lfs/ab",
            "https://cas-bridge.xethub.hf.co/x",
            "https://cdn-lfs.hf.co/repos/ab/def",
            "https://cdn-lfs-us-1.hf.co/repos/ab",
            "https://huggingface.co:443/api/models",
        )
        for (url in allowed) {
            val decision = HfNetworkPolicy.validate(url)
            assertTrue(url, decision is PolicyDecision.Allow)
        }
    }

    @Test
    fun rejectsSchemePortUserinfoAndIpLiterals() {
        assertDeny("http://huggingface.co/a", "scheme")
        assertDeny("file:///tmp/model.gguf", "scheme")
        assertDeny("https://user:pass@huggingface.co/a", "userinfo")
        assertDeny("https://huggingface.co@evil.com/a", "userinfo")
        assertDeny("https://1.2.3.4/model", "ip-literal")
        assertDeny("https://8.8.8.8/", "ip-literal")
        assertDeny("https://[2001:db8::1]/", "ip-literal")
        assertDeny("https://huggingface.co:8443/a", "port")
        assertDeny("https://huggingface.co:444/a", "port")
        assertTrue(HfNetworkPolicy.isIpLiteral("1.2.3.4"))
        assertFalse(HfNetworkPolicy.methodAllowed("POST"))
        assertTrue(HfNetworkPolicy.methodAllowed("GET"))
        assertTrue(HfNetworkPolicy.methodAllowed("HEAD"))
        assertEquals("VoxAI/1.3.0", HfNetworkPolicy.USER_AGENT)
    }

    @Test
    fun rejectsSuffixSpoofs() {
        assertDeny("https://huggingface.co.evil.com/a", "host")
        assertDeny("https://evilhf.co/a", "host")
        assertDeny("https://nothuggingface.co/a", "host")
        assertDeny("https://hf.co.evil.com/a", "host")
        assertDeny("https://evil.hf.co.attacker.com/a", "host")
        assertDeny("https://huggingface.co.hf.co.evil.com/a", "host")
        assertFalse(HfNetworkPolicy.hostAllowed("huggingface.co.evil.com"))
        assertFalse(HfNetworkPolicy.hostAllowed("evilhf.co"))
        assertTrue(HfNetworkPolicy.hostAllowed("cdn-lfs.hf.co."))
    }

    @Test
    fun followsAllowlistedRedirectsAndStopsTheRest() {
        val start = "https://huggingface.co/bartowski/Sico-GUI-4B-GGUF/resolve/main/file.gguf"
        val next = HfNetworkPolicy.redirect(start, 302, "https://cdn-lfs.hf.co/repos/obj", 0)
        assertTrue(next is PolicyDecision.Allow)
        assertEquals("cdn-lfs.hf.co", (next as PolicyDecision.Allow).host)

        val relative = HfNetworkPolicy.redirect("https://huggingface.co/api/models", 307, "/api/models?search=sico", 1)
        assertEquals(
            "https://huggingface.co/api/models?search=sico",
            (relative as PolicyDecision.Allow).url,
        )

        val evil = HfNetworkPolicy.redirect(start, 301, "https://evil.example/steal", 0)
        assertEquals("redirect-host", (evil as PolicyDecision.Deny).reason)

        val httpHop = HfNetworkPolicy.redirect(start, 302, "http://huggingface.co/a", 0)
        assertEquals("redirect-scheme", (httpHop as PolicyDecision.Deny).reason)

        val capped = HfNetworkPolicy.redirect(start, 308, "https://hf.co/a", HfNetworkPolicy.MAX_REDIRECTS)
        assertEquals("redirect-cap", (capped as PolicyDecision.Deny).reason)

        val fifth = HfNetworkPolicy.redirect(start, 303, "https://cas-bridge.xethub.hf.co/x", 4)
        assertTrue(fifth is PolicyDecision.Allow)
    }

    private fun assertDeny(url: String, reason: String) {
        val decision = HfNetworkPolicy.validate(url)
        assertTrue("$url -> $decision", decision is PolicyDecision.Deny)
        assertEquals(reason, (decision as PolicyDecision.Deny).reason)
    }
}
