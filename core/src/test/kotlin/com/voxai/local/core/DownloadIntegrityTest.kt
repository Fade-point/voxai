package com.voxai.local.core

import com.voxai.local.core.model.BundleProgress
import com.voxai.local.core.model.DefaultModelCatalog
import com.voxai.local.core.model.DownloadIntegrity
import com.voxai.local.core.model.DownloadResume
import com.voxai.local.core.model.DownloadVerifier
import com.voxai.local.core.model.FinishedDownload
import com.voxai.local.core.model.HashDecision
import com.voxai.local.core.model.ModelKind
import com.voxai.local.core.model.ModelStorage
import com.voxai.local.core.model.Sha256
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DownloadIntegrityTest {
    private lateinit var root: File
    private lateinit var storage: ModelStorage

    private val pin = "d90633f3d2d145450d332b606a788b53762494450b2a4324082e724d59c1b445"
    private val xet = "dbb02ab2b8a85c1b91a068878f822ebc29d70665357bc28733534a22e5734546"
    private val fileName = "Sico-GUI-4B-Q4_K_M.gguf"

    @Before
    fun setUp() {
        root = Files.createTempDirectory("vox-integrity").toFile()
        storage = ModelStorage(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun cdnXetEtagDoesNotRejectMatchingBytesOn200Or206() {
        assertEquals(xet, DownloadVerifier.normalizeEtag("\"$xet\""))
        assertNull(DownloadVerifier.digestFromHeaders(xLinkedEtag = null, etag = "\"$xet\""))
        assertEquals(pin, DownloadVerifier.digestFromHeaders("\"$pin\"", "\"$xet\""))

        for (status in listOf(200, 206)) {
            val decision = DownloadIntegrity.verify(
                pinnedSha256 = pin,
                expectedBytes = 64,
                fileName = fileName,
                download = FinishedDownload(
                    status = status,
                    sha256 = pin,
                    bytes = 64,
                    xLinkedEtag = null,
                    etag = "\"$xet\"",
                ),
            )
            assertTrue("status $status should accept matching bytes", decision is HashDecision.Match)
        }
    }

    @Test
    fun pinnedSha256WinsOverAMismatchedLinkedHeader() {
        val decision = DownloadIntegrity.verify(
            pinnedSha256 = pin,
            expectedBytes = 12,
            fileName = fileName,
            download = FinishedDownload(200, pin, 12, xLinkedEtag = xet, etag = "\"$xet\""),
        )
        assertTrue(decision is HashDecision.Match)
        assertTrue(DownloadVerifier.decide(pin, xet, pin) is HashDecision.Match)
    }

    @Test
    fun leftoverCorruptPartIsDeletedAndCleanRetrySucceeds() {
        val good = ByteArray(48) { it.toByte() }
        val digest = Sha256.hex(good)
        val part = storage.downloadPartFile(ModelKind.FLUID_TOKENS)
        part.parentFile?.mkdirs()
        part.writeBytes(ByteArray(48) { 9 })

        val first = DownloadIntegrity.verify(
            pinnedSha256 = digest,
            expectedBytes = good.size.toLong(),
            fileName = "vocab.txt",
            download = FinishedDownload(200, Sha256.hex(part.readBytes()), part.length(), null, "\"$xet\""),
        )
        assertTrue(first is HashDecision.Mismatch)
        assertEquals(DownloadVerifier.checksumMessage("vocab.txt"), (first as HashDecision.Mismatch).reason)
        assertTrue(DownloadResume.shouldCleanRetry(attempt = 0, integrityFailed = true))
        part.delete()
        assertFalse(part.exists())

        part.writeBytes(good)
        val retry = DownloadIntegrity.verify(
            pinnedSha256 = digest,
            expectedBytes = good.size.toLong(),
            fileName = "vocab.txt",
            download = FinishedDownload(200, Sha256.hex(part.readBytes()), part.length(), null, "\"$xet\""),
        )
        assertTrue(retry is HashDecision.Match)
        assertFalse(DownloadResume.shouldCleanRetry(attempt = 1, integrityFailed = false))
    }

    @Test
    fun persistentChecksumMismatchDeletesPartAndNamesTheFile() {
        val part = storage.downloadPartFile(ModelKind.FLUID_DECODER)
        part.parentFile?.mkdirs()
        part.writeBytes(ByteArray(16) { 4 })
        val bad = Sha256.hex(part.readBytes())
        val pinLocal = Sha256.hex(ByteArray(16) { 5 })

        repeat(2) { attempt ->
            val decision = DownloadIntegrity.verify(
                pinnedSha256 = pinLocal,
                expectedBytes = 16,
                fileName = "decoder.int8.onnx",
                download = FinishedDownload(200, bad, 16, null, "\"$xet\""),
            )
            assertTrue(decision is HashDecision.Mismatch)
            part.delete()
            assertFalse(part.exists())
            if (DownloadResume.shouldCleanRetry(attempt, integrityFailed = true)) {
                part.writeBytes(ByteArray(16) { 4 })
            } else {
                assertEquals(
                    "The download checksum did not match for decoder.int8.onnx.",
                    (decision as HashDecision.Mismatch).reason,
                )
            }
        }
        assertFalse(part.exists())
    }

    @Test
    fun recommendedBundleProgressIsWeightedByBytes() {
        val files = DefaultModelCatalog.artifacts
        val total = files.sumOf { it.bytes }
        assertEquals(4_209_851_418L, total)
        val afterFirst = BundleProgress.fraction(files[0].bytes, total)
        assertTrue(afterFirst > 0.64f && afterFirst < 0.66f)
        val halfwayFirst = BundleProgress.completed(0L, files[0].bytes / 2, files[0].bytes)
        val mid = BundleProgress.fraction(halfwayFirst, total)
        assertTrue(mid > 0.32f && mid < 0.33f)
        assertEquals(1f, BundleProgress.fraction(total, total))
        assertEquals(0f, BundleProgress.fraction(0L, 0L))
    }
}
