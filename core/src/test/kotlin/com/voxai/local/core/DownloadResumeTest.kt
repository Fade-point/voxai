package com.voxai.local.core

import com.voxai.local.core.model.DownloadResume
import com.voxai.local.core.model.ModelKind
import com.voxai.local.core.model.ModelStorage
import com.voxai.local.core.model.ResumeDecision
import com.voxai.local.core.model.Sha256
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DownloadResumeTest {
    private lateinit var root: File
    private lateinit var storage: ModelStorage

    @Before
    fun setUp() {
        root = Files.createTempDirectory("vox-resume").toFile()
        storage = ModelStorage(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun partialContentAppendsAndHashesTheWholeFile() {
        val first = ByteArray(40) { it.toByte() }
        val second = ByteArray(24) { (it + 40).toByte() }
        val whole = first + second
        val part = storage.downloadPartFile(ModelKind.FLUID_TOKENS)
        part.parentFile?.mkdirs()
        part.writeBytes(first)

        assertTrue(DownloadResume.shouldResume(part.length(), whole.size.toLong()))
        assertEquals("bytes=40-", DownloadResume.rangeHeader(part.length()))
        assertEquals(
            ResumeDecision.APPEND,
            DownloadResume.decide(206, 40, whole.size.toLong(), "bytes 40-63/${whole.size}", part.length()),
        )
        part.appendBytes(second)
        assertEquals(whole.size.toLong(), part.length())
        assertEquals(Sha256.hex(whole), hash(part))
        assertArrayEquals(whole, part.readBytes())
    }

    @Test
    fun okWithoutRangeSupportRestartsFromZero() {
        assertEquals(
            ResumeDecision.RESTART,
            DownloadResume.decide(200, 40, 64, null, 40),
        )
        assertEquals(
            ResumeDecision.WRITE_FROM_ZERO,
            DownloadResume.decide(200, 0, 64, null, 0),
        )
        val part = storage.downloadPartFile(ModelKind.FLUID_TOKENS)
        part.parentFile?.mkdirs()
        part.writeBytes(ByteArray(40) { 1 })
        val append = DownloadResume.preparePart(part, ResumeDecision.RESTART)
        assertFalse(append)
        assertEquals(0L, part.length())
        part.writeBytes(ByteArray(64) { 2 })
        assertEquals(64L, part.length())
        assertTrue(part.readBytes().all { it == 2.toByte() })
        assertFalse(part.readBytes().any { it == 1.toByte() })
    }

    @Test
    fun okAfterRangeTruncatesPartAndWritesFromByteZero() {
        val leftover = ByteArray(40) { 7 }
        val whole = ByteArray(64) { 3 }
        val part = storage.downloadPartFile(ModelKind.SICO_GGUF)
        part.parentFile?.mkdirs()
        part.writeBytes(leftover)
        assertEquals(
            ResumeDecision.RESTART,
            DownloadResume.decide(200, leftover.size.toLong(), whole.size.toLong(), null, part.length()),
        )
        val append = DownloadResume.preparePart(part, ResumeDecision.WRITE_FROM_ZERO)
        assertFalse(append)
        assertEquals(0L, part.length())
        part.writeBytes(whole)
        assertArrayEquals(whole, part.readBytes())
        assertEquals(whole.size.toLong(), part.length())
    }

    @Test
    fun rangeNotSatisfiableVerifiesWhenSizeMatchesOtherwiseRestarts() {
        assertEquals(
            ResumeDecision.VERIFY_EXISTING,
            DownloadResume.decide(416, 64, 64, null, 64),
        )
        assertEquals(
            ResumeDecision.RESTART,
            DownloadResume.decide(416, 20, 64, null, 20),
        )
        assertEquals(40L, DownloadResume.contentRangeStart("bytes 40-99/100"))
    }

    @Test
    fun transientFailureKeepsPartWhileCancelAndMismatchDeleteIt() {
        val part = storage.downloadPartFile(ModelKind.SICO_GGUF)
        part.parentFile?.mkdirs()
        part.writeBytes(ByteArray(48) { 9 })

        assertTrue(DownloadResume.keepPart(cancelled = false, hashMismatch = false, corrupt = false))
        storage.sweepPartials()
        assertTrue(part.exists())

        assertFalse(DownloadResume.keepPart(cancelled = true, hashMismatch = false, corrupt = false))
        assertFalse(DownloadResume.keepPart(cancelled = false, hashMismatch = true, corrupt = false))
        storage.sweepDownloadParts()
        assertFalse(part.exists())
    }

    private fun hash(file: File): String {
        file.inputStream().use { input ->
            return Sha256.hexStreaming { buffer -> input.read(buffer) }
        }
    }
}
