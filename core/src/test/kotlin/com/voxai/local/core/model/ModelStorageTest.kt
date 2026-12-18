package com.voxai.local.core.model

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ModelFilesTest {
    @Test
    fun classifiesOnnxDataBeforeGraphs() {
        assertEquals(ModelKind.FLUID_ENCODER_DATA, ModelFiles.classify("encoder-model.int8.onnx.data"))
        assertEquals(ModelKind.FLUID_DECODER_DATA, ModelFiles.classify("decoder.int8.onnx.data"))
        assertEquals(ModelKind.FLUID_JOINER_DATA, ModelFiles.classify("joiner.int8.onnx.data"))
        assertEquals(
            ModelKind.FLUID_ENCODER_DATA,
            ModelFiles.classify("models/fluid/Encoder-Model.Int8.ONNX.DATA"),
        )
        assertEquals(ModelKind.FLUID_ENCODER, ModelFiles.classify("encoder-model.int8.onnx"))
        assertEquals(ModelKind.FLUID_DECODER, ModelFiles.classify("decoder.int8.onnx"))
        assertEquals(ModelKind.FLUID_JOINER, ModelFiles.classify("joiner.int8.onnx"))
        assertEquals(ModelKind.FLUID_ENCODER, ModelFiles.classify("encoder.onnx"))
        assertEquals(ModelKind.UNKNOWN, ModelFiles.classify("foo.int8.onnx.data"))
        assertEquals(ModelKind.FLUID_ENCODER, ModelFiles.classify("foo.int8.onnx"))
        assertEquals(ModelKind.UNKNOWN, ModelFiles.classify("encoder.onnx.partial"))
        assertEquals(ModelKind.UNKNOWN, ModelFiles.classify("encoder-model.int8.onnx.data.sha256"))
    }

    @Test
    fun classifiesVocabAndTokensAndGguf() {
        assertEquals(ModelKind.FLUID_TOKENS, ModelFiles.classify("vocab.txt"))
        assertEquals(ModelKind.FLUID_TOKENS, ModelFiles.classify("VOCAB.TXT"))
        assertEquals(ModelKind.FLUID_TOKENS, ModelFiles.classify("tokens.txt"))
        assertEquals(ModelKind.SICO_GGUF, ModelFiles.classify("Sico-GUI-4B-Q4_K_M.gguf"))
        assertEquals(ModelKind.SICO_MMPROJ, ModelFiles.classify("mmproj-Sico-GUI-4B-f16.gguf"))
        assertEquals(ModelKind.SICO_MMPROJ, ModelFiles.classify("Sico-GUI-4B-mmproj-f16.gguf"))
        assertEquals(ModelKind.UNKNOWN, ModelFiles.classify("readme.md"))
    }

    @Test
    fun weightSlotsKeepUpstreamFileNames() {
        assertEquals("fluid/encoder-model.int8.onnx.data", ModelSlots.relativePath(ModelKind.FLUID_ENCODER_DATA))
        assertEquals("fluid/decoder.int8.onnx.data", ModelSlots.relativePath(ModelKind.FLUID_DECODER_DATA))
        assertEquals("fluid/joiner.int8.onnx.data", ModelSlots.relativePath(ModelKind.FLUID_JOINER_DATA))
        assertEquals("fluid/encoder.onnx", ModelSlots.relativePath(ModelKind.FLUID_ENCODER))
        assertEquals("fluid/decoder.onnx", ModelSlots.relativePath(ModelKind.FLUID_DECODER))
        assertEquals("fluid/joiner.onnx", ModelSlots.relativePath(ModelKind.FLUID_JOINER))
        assertEquals("fluid/tokens.txt", ModelSlots.relativePath(ModelKind.FLUID_TOKENS))
    }
}

class ModelStorageTest {
    private lateinit var root: File
    private lateinit var storage: ModelStorage

    @Before
    fun setUp() {
        root = Files.createTempDirectory("vox-models").toFile()
        storage = ModelStorage(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun commitStagedPartialStoresDataFileAndSidecar() {
        val bytes = payload(64, 7)
        val sha = Sha256.hex(bytes)
        val staged = stage(ModelKind.FLUID_ENCODER_DATA, bytes)
        val result = storage.commit(ModelKind.FLUID_ENCODER_DATA, staged, sha.uppercase())
        val stored = result as ImportResult.Stored
        val dest = File(root, "fluid/encoder-model.int8.onnx.data")
        val side = File(root, "fluid/encoder-model.int8.onnx.data.sha256")

        assertEquals(sha, stored.sha256)
        assertEquals(bytes.size.toLong(), stored.bytes)
        assertArrayEquals(bytes, dest.readBytes())
        assertEquals(sha, side.readText())
        assertFalse(staged.exists())
        assertFalse(File(root, "fluid/encoder.onnx.data").exists())
        assertTrue(storage.snapshot().rows.first { it.kind == ModelKind.FLUID_ENCODER_DATA }.trusted)

        val restarted = ModelStorage(root)
        assertFalse(restarted.snapshot().rows.first { it.kind == ModelKind.FLUID_ENCODER_DATA }.trusted)
        restarted.verifyOrDelete()
        assertTrue(restarted.snapshot().rows.first { it.kind == ModelKind.FLUID_ENCODER_DATA }.trusted)
        assertTrue(dest.exists())
    }

    @Test
    fun commitFromAnotherDirectoryAndFromStream() {
        val bytes = payload(48, 3)
        val sha = Sha256.hex(bytes)
        val incoming = File(root, "incoming.bin")
        incoming.writeBytes(bytes)
        val moved = storage.commit(ModelKind.FLUID_DECODER_DATA, incoming, "  $sha  ") as ImportResult.Stored
        assertEquals(sha, moved.sha256)
        assertFalse(incoming.exists())
        assertArrayEquals(bytes, File(root, "fluid/decoder.int8.onnx.data").readBytes())

        val joiner = payload(40, 9)
        val joinerSha = Sha256.hex(joiner)
        val streamed = storage.commit(
            ModelKind.FLUID_JOINER_DATA,
            ByteArrayInputStream(joiner),
            joinerSha,
        ) as ImportResult.Stored
        assertEquals(joinerSha, streamed.sha256)
        assertArrayEquals(joiner, File(root, "fluid/joiner.int8.onnx.data").readBytes())
        assertEquals(joinerSha, File(root, "fluid/joiner.int8.onnx.data.sha256").readText())
    }

    @Test
    fun shaMismatchDeletesPartialAndKeepsPreviousFile() {
        val first = payload(40, 1)
        val firstSha = Sha256.hex(first)
        storage.commit(ModelKind.FLUID_ENCODER_DATA, stage(ModelKind.FLUID_ENCODER_DATA, first), firstSha)
        val second = payload(40, 2)
        val staged = stage(ModelKind.FLUID_ENCODER_DATA, second)
        val result = storage.commit(ModelKind.FLUID_ENCODER_DATA, staged, firstSha) as ImportResult.Failed

        assertEquals("SHA-256 does not match the file.", result.message)
        assertFalse(staged.exists())
        assertArrayEquals(first, File(root, "fluid/encoder-model.int8.onnx.data").readBytes())
        assertEquals(firstSha, File(root, "fluid/encoder-model.int8.onnx.data.sha256").readText())
        assertTrue(storage.snapshot().rows.first { it.kind == ModelKind.FLUID_ENCODER_DATA }.trusted)
    }

    @Test
    fun badHashStringDoesNotDeleteStagedFile() {
        val staged = stage(ModelKind.FLUID_JOINER_DATA, payload(32, 4))
        val bad = storage.commit(ModelKind.FLUID_JOINER_DATA, staged, "not-a-hash") as ImportResult.Failed
        val unknown = File(root, "keep.bin")
        unknown.writeBytes(payload(32, 5))
        val refused = storage.commit(ModelKind.UNKNOWN, unknown, Sha256.hex(unknown.readBytes())) as ImportResult.Failed

        assertEquals("SHA-256 must be 64 hex characters.", bad.message)
        assertEquals("Choose a model slot first.", refused.message)
        assertTrue(staged.isFile)
        assertTrue(unknown.isFile)
        assertFalse(File(root, "fluid/joiner.int8.onnx.data").exists())
    }

    @Test
    fun rejectsShortFilesAndInvalidGguf() {
        val short = stage(ModelKind.FLUID_TOKENS, payload(31, 1))
        val empty = storage.commit(ModelKind.FLUID_TOKENS, short, Sha256.hex(short.readBytes())) as ImportResult.Failed
        assertEquals("That file looks empty.", empty.message)
        assertFalse(short.exists())
        assertFalse(storage.slotFile(ModelKind.FLUID_TOKENS).exists())

        val kept = gguf(version = 3, fill = 8)
        storage.commit(ModelKind.SICO_GGUF, stage(ModelKind.SICO_GGUF, kept), Sha256.hex(kept))
        val fake = payload(64, 2)
        val fakeSha = Sha256.hex(fake)
        val staged = stage(ModelKind.SICO_GGUF, fake)
        val rejected = storage.commit(ModelKind.SICO_GGUF, staged, fakeSha) as ImportResult.Failed
        assertEquals("That file is not a GGUF model.", rejected.message)
        assertFalse(staged.exists())
        assertArrayEquals(kept, storage.slotFile(ModelKind.SICO_GGUF).readBytes())

        val version0 = gguf(version = 0, fill = 6)
        val tooNew = storage.commit(ModelKind.SICO_MMPROJ, stage(ModelKind.SICO_MMPROJ, version0), Sha256.hex(version0))
        assertTrue(tooNew is ImportResult.Failed)
        assertFalse(storage.slotFile(ModelKind.SICO_MMPROJ).exists())

        val version1 = gguf(version = 1, fill = 5)
        val ok = storage.commit(ModelKind.SICO_MMPROJ, ByteArrayInputStream(version1), Sha256.hex(version1))
        assertTrue(ok is ImportResult.Stored)
        assertTrue(storage.snapshot().sico.mmprojHashOk)
    }

    @Test
    fun importStreamWithoutExpectedHashStillWritesSidecar() {
        val bytes = payload(36, 11)
        val result = storage.importStream(ModelKind.FLUID_ENCODER, ByteArrayInputStream(bytes), "  ") as ImportResult.Stored
        assertEquals(Sha256.hex(bytes), result.sha256)
        assertEquals(Sha256.hex(bytes), File(root, "fluid/encoder.onnx.sha256").readText())
        assertTrue(storage.snapshot().rows.first { it.kind == ModelKind.FLUID_ENCODER }.trusted)

        val wrong = storage.importStream(ModelKind.FLUID_ENCODER, ByteArrayInputStream(payload(36, 12)), Sha256.hex(bytes))
        assertTrue(wrong is ImportResult.Failed)
        assertArrayEquals(bytes, File(root, "fluid/encoder.onnx").readBytes())
    }

    @Test
    fun verifyOrDeleteDropsMissingOrCorruptedDataSidecarsOnly() {
        installFluid()
        assertTrue(storage.snapshot().fluid.complete)
        assertTrue(storage.snapshot().fluid.graphsTrusted)
        assertTrue(storage.snapshot().fluid.weightsTrusted)

        val encoderData = storage.slotFile(ModelKind.FLUID_ENCODER_DATA)
        val encoderSide = File(encoderData.parentFile, encoderData.name + ".sha256")
        encoderSide.delete()
        storage.verifyOrDelete()
        assertFalse(encoderData.exists())
        assertFalse(encoderSide.exists())
        assertTrue(storage.slotFile(ModelKind.FLUID_ENCODER).isFile)
        assertFalse(storage.snapshot().fluid.complete)
        assertTrue(storage.snapshot().rows.first { it.kind == ModelKind.FLUID_ENCODER }.trusted)

        installOne(ModelKind.FLUID_ENCODER_DATA, 70)
        val decoderData = storage.slotFile(ModelKind.FLUID_DECODER_DATA)
        val decoderSide = File(decoderData.parentFile, decoderData.name + ".sha256")
        decoderSide.writeText("ab")
        val joinerData = storage.slotFile(ModelKind.FLUID_JOINER_DATA)
        val joinerSide = File(joinerData.parentFile, joinerData.name + ".sha256")
        joinerSide.writeText("0".repeat(64))
        storage.verifyOrDelete()

        assertFalse(decoderData.exists())
        assertFalse(decoderSide.exists())
        assertFalse(joinerData.exists())
        assertFalse(joinerSide.exists())
        assertTrue(storage.slotFile(ModelKind.FLUID_DECODER).isFile)
        assertTrue(storage.slotFile(ModelKind.FLUID_JOINER).isFile)
        assertTrue(storage.snapshot().rows.first { it.kind == ModelKind.FLUID_DECODER }.trusted)
        assertTrue(storage.snapshot().rows.first { it.kind == ModelKind.FLUID_JOINER }.trusted)
        assertFalse(storage.snapshot().fluid.weightsTrusted)
        assertTrue(storage.snapshot().fluid.graphsTrusted)
    }

    @Test
    fun verifyOrDeleteRemovesSidecarWhenDataFileIsMissing() {
        installOne(ModelKind.FLUID_JOINER_DATA, 80)
        val file = storage.slotFile(ModelKind.FLUID_JOINER_DATA)
        val side = File(file.parentFile, file.name + ".sha256")
        assertTrue(file.delete())
        assertTrue(side.isFile)
        storage.verifyOrDelete()
        assertFalse(file.exists())
        assertFalse(side.exists())
        assertFalse(storage.snapshot().rows.first { it.kind == ModelKind.FLUID_JOINER_DATA }.present)
    }

    @Test
    fun graphsWithoutWeightFilesAreNotReady() {
        listOf(
            ModelKind.FLUID_ENCODER,
            ModelKind.FLUID_DECODER,
            ModelKind.FLUID_JOINER,
            ModelKind.FLUID_TOKENS,
        ).forEach { installOne(it, 33) }
        val snap = storage.snapshot()
        assertTrue(snap.fluid.graphsTrusted)
        assertFalse(snap.fluid.weightsTrusted)
        assertFalse(snap.fluid.complete)
        assertEquals(ModelSlots.ordered.map { ModelSlots.title(it) }, snap.rows.map { it.title })
    }

    @Test
    fun sweepDropsPartialsAndRestoresInterruptedRename() {
        installOne(ModelKind.FLUID_ENCODER_DATA, 90)
        val dest = storage.slotFile(ModelKind.FLUID_ENCODER_DATA)
        val partial = storage.partialFile(ModelKind.FLUID_ENCODER_DATA)
        partial.writeBytes(payload(32, 1))
        val backup = File(dest.parentFile, dest.name + ".replacing")
        val side = File(dest.parentFile, dest.name + ".sha256")
        val sideBackup = File(dest.parentFile, dest.name + ".sha256.replacing")
        val good = dest.readBytes()
        val goodSha = side.readText()
        assertTrue(dest.renameTo(backup))
        assertTrue(side.renameTo(sideBackup))
        storage.sweepPartials()

        assertFalse(partial.exists())
        assertFalse(backup.exists())
        assertFalse(sideBackup.exists())
        assertArrayEquals(good, dest.readBytes())
        assertEquals(goodSha, side.readText())
        storage.verifyOrDelete()
        assertTrue(storage.snapshot().rows.first { it.kind == ModelKind.FLUID_ENCODER_DATA }.trusted)
    }

    @Test
    fun sweepRestoresBackupWhenNewFileHasNoSidecar() {
        val good = payload(32, 4)
        val goodSha = Sha256.hex(good)
        val dest = storage.slotFile(ModelKind.FLUID_DECODER_DATA)
        dest.parentFile?.mkdirs()
        dest.writeBytes(payload(32, 5))
        val backup = File(dest.parentFile, dest.name + ".replacing")
        val sideBackup = File(dest.parentFile, dest.name + ".sha256.replacing")
        backup.writeBytes(good)
        sideBackup.writeText(goodSha)
        storage.sweepPartials()
        assertArrayEquals(good, dest.readBytes())
        assertEquals(goodSha, File(dest.parentFile, dest.name + ".sha256").readText())
        assertFalse(backup.exists())
    }

    private fun installFluid() {
        fluidKinds.forEachIndexed { index, kind -> installOne(kind, 32 + index) }
    }

    private fun installOne(kind: ModelKind, fill: Int) {
        val bytes = payload(ModelStorage.MIN_BYTES.toInt(), fill)
        val result = storage.commit(kind, stage(kind, bytes), Sha256.hex(bytes))
        assertTrue(result is ImportResult.Stored)
    }

    private fun stage(kind: ModelKind, bytes: ByteArray): File {
        val file = storage.partialFile(kind)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        return file
    }

    private fun payload(size: Int, fill: Int): ByteArray = ByteArray(size) { (fill + it).toByte() }

    private fun gguf(version: Int, fill: Int): ByteArray {
        val bytes = ByteArray(64) { (fill + it).toByte() }
        bytes[0] = 'G'.code.toByte()
        bytes[1] = 'G'.code.toByte()
        bytes[2] = 'U'.code.toByte()
        bytes[3] = 'F'.code.toByte()
        bytes[4] = (version and 0xFF).toByte()
        bytes[5] = ((version ushr 8) and 0xFF).toByte()
        bytes[6] = ((version ushr 16) and 0xFF).toByte()
        bytes[7] = ((version ushr 24) and 0xFF).toByte()
        return bytes
    }

    private val fluidKinds = listOf(
        ModelKind.FLUID_ENCODER,
        ModelKind.FLUID_ENCODER_DATA,
        ModelKind.FLUID_DECODER,
        ModelKind.FLUID_DECODER_DATA,
        ModelKind.FLUID_JOINER,
        ModelKind.FLUID_JOINER_DATA,
        ModelKind.FLUID_TOKENS,
    )
}
