package com.voxai.local.core

import com.voxai.local.core.catalog.GATED_MESSAGE
import com.voxai.local.core.catalog.GgufSelection
import com.voxai.local.core.catalog.HfBlob
import com.voxai.local.core.catalog.HfIndexParser
import com.voxai.local.core.catalog.TEXT_ONLY_WARNING
import com.voxai.local.core.catalog.ZFold8Catalog
import com.voxai.local.core.catalog.formatStorage
import com.voxai.local.core.catalog.hfResolvePath
import com.voxai.local.core.catalog.hfSearchQuery
import com.voxai.local.core.catalog.hfTreePath
import com.voxai.local.core.model.ArchiveEntry
import com.voxai.local.core.model.ArchiveGuard
import com.voxai.local.core.model.DownloadVerifier
import com.voxai.local.core.model.HashDecision
import com.voxai.local.core.model.ModelFiles
import com.voxai.local.core.model.ModelKind
import com.voxai.local.core.model.ModelPathGuard
import com.voxai.local.core.model.Sha256
import com.voxai.local.core.model.StoragePlan
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelContractTest {
    private val pin = "d90633f3d2d145450d332b606a788b53762494450b2a4324082e724d59c1b445"
    private val other = "94a13556cfb9079d96a6e04787e587a18829cbb6b04f42e4831999e72b9777e3"

    @Test
    fun pinnedBundleMatchesTheLiveContract() {
        val bundle = ZFold8Catalog.bundle
        assertTrue(bundle.pinsReady)
        assertEquals(9, bundle.files.size)
        assertEquals(4_209_851_418L, bundle.storageBytes)
        assertEquals("4.21 GB", formatStorage(bundle.storageBytes))
        assertEquals(ZFold8Catalog.SICO_REPO, bundle.files[0].repoId)
        assertEquals(ZFold8Catalog.SICO_REVISION, bundle.files[0].revision)
        assertEquals("Sico-GUI-4B-Q4_K_M.gguf", bundle.files[0].remoteName)
        assertEquals(ModelKind.SICO_GGUF, bundle.files[0].kind)
        assertEquals(2_736_583_264L, bundle.files[0].sizeBytes)
        assertEquals(pin, bundle.files[0].sha256)
        val data = bundle.files.first { it.remoteName == "decoder.int8.onnx.data" }
        assertEquals(ModelKind.FLUID_DECODER_DATA, data.kind)
        assertEquals("632c3cbf59d3eb2d2f7f4dda3bf8e28c045f7a3bb3dbef0f44529ba63926efaa", data.sha256)
        assertEquals(47_251_456L, data.sizeBytes)
        assertTrue(bundle.files.none { it.remoteName.contains("silero") })
        assertEquals(
            "/bartowski/Sico-GUI-4B-GGUF/resolve/${ZFold8Catalog.SICO_REVISION}/Sico-GUI-4B-Q4_K_M.gguf",
            hfResolvePath(ZFold8Catalog.SICO_REPO, ZFold8Catalog.SICO_REVISION, "Sico-GUI-4B-Q4_K_M.gguf"),
        )
        assertNull(hfResolvePath(ZFold8Catalog.SICO_REPO, "../main", "file.gguf"))
        assertNull(hfResolvePath("evil.com/../x", "main", "file.gguf"))
    }

    @Test
    fun sha256MismatchDeletesTheDecision() {
        assertTrue(DownloadVerifier.decide(pin, other, pin) is HashDecision.Match)
        assertEquals("sha256-mismatch", (DownloadVerifier.decide(pin, pin, other) as HashDecision.Mismatch).reason)
        assertEquals("etag-mismatch", (DownloadVerifier.decide(null, other, pin) as HashDecision.Mismatch).reason)
        assertEquals("checksum-missing", (DownloadVerifier.decide("  ", null, pin) as HashDecision.Mismatch).reason)
        assertTrue(DownloadVerifier.decide(null, "\"$pin\"", pin.uppercase()) is HashDecision.Match)
        assertEquals("", DownloadVerifier.normalizeEtag("not-a-hash"))
        assertFalse(Sha256.matches(pin, other))
    }

    @Test
    fun pathTraversalCannotLeaveTheModelsDirectory() {
        val root = File(System.getProperty("java.io.tmpdir"), "vox-models-${System.nanoTime()}").canonicalFile
        root.mkdirs()
        try {
            assertNull(ModelPathGuard.safeFileName("../etc/passwd"))
            assertNull(ModelPathGuard.safeFileName("a/b.gguf"))
            assertNull(ModelPathGuard.safeFileName("a\\b.gguf"))
            assertNull(ModelPathGuard.safeFileName("bad\u0000name.gguf"))
            assertEquals("sico-gui.gguf", ModelPathGuard.safeFileName("sico-gui.gguf"))
            val stored = ModelPathGuard.resolveUnder(root, "fluid/encoder-model.int8.onnx.data")
            assertTrue(stored!!.path.startsWith(root.path + File.separator))
            assertNull(ModelPathGuard.resolveUnder(root, "../outside.gguf"))
            assertNull(ModelPathGuard.resolveUnder(root, "fluid/../../outside.gguf"))
            assertNull(ModelPathGuard.resolveUnder(root, "/etc/passwd"))
            val escaped = ArchiveGuard.problem(
                listOf(ArchiveEntry("../evil.gguf", 10, symlink = false, directory = false)),
                root,
            )
            assertEquals("traversal", escaped)
            assertEquals(
                "symlink",
                ArchiveGuard.problem(listOf(ArchiveEntry("encoder.onnx", 10, symlink = true, directory = false)), root),
            )
            assertNull(
                ArchiveGuard.problem(listOf(ArchiveEntry("encoder.onnx", 32, symlink = false, directory = false)), root),
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun storageHeadroomAndFileSlots() {
        assertFalse(StoragePlan.fits(100, 80, headroomBytes = 64))
        assertTrue(StoragePlan.fits(200, 80, headroomBytes = 64))
        assertEquals(ModelKind.FLUID_ENCODER_DATA, ModelFiles.classify("encoder-model.int8.onnx.data"))
        assertEquals(ModelKind.FLUID_DECODER_DATA, ModelFiles.classify("models/decoder.int8.onnx.data"))
        assertEquals(ModelKind.FLUID_JOINER_DATA, ModelFiles.classify("joiner.int8.onnx.data"))
        assertEquals(ModelKind.FLUID_ENCODER, ModelFiles.classify("encoder-model.int8.onnx"))
        assertEquals(ModelKind.FLUID_TOKENS, ModelFiles.classify("vocab.txt"))
        assertEquals(ModelKind.SICO_MMPROJ, ModelFiles.classify("mmproj-Sico-GUI-4B-f16.gguf"))
        assertEquals(ModelKind.UNKNOWN, ModelFiles.classify("model-00001-of-00003.gguf"))
        assertEquals(ModelKind.UNKNOWN, ModelFiles.classify("model-imatrix.gguf"))
    }

    @Test
    fun searchQueryPairingAndGatedModels() {
        val query = hfSearchQuery("sico gui")
        assertTrue(query.contains("filter=gguf"))
        assertTrue(query.contains("sort=downloads"))
        assertTrue(query.contains("direction=-1"))
        assertTrue(query.contains("limit=20"))
        assertTrue(query.contains("expand%5B%5D=gated"))
        assertTrue(query.contains("expand%5B%5D=downloads"))
        assertTrue(query.contains("expand%5B%5D=likes"))
        assertTrue(query.contains("expand%5B%5D=pipeline_tag"))
        assertTrue(query.contains("expand%5B%5D=tags"))
        assertEquals(
            "/api/models/bartowski/Sico-GUI-4B-GGUF/tree/${ZFold8Catalog.SICO_REVISION}?recursive=true",
            hfTreePath(ZFold8Catalog.SICO_REPO, ZFold8Catalog.SICO_REVISION),
        )

        val cards = HfIndexParser.search(
            """
            [
              {"id":"bartowski/Sico-GUI-4B-GGUF","gated":false,"downloads":10,"likes":2,"pipeline_tag":"image-text-to-text","tags":["gguf"]},
              {"id":"someone/closed","gated":"manual","downloads":1,"likes":0,"pipeline_tag":"text-generation","tags":["gguf"]}
            ]
            """.trimIndent(),
        )
        assertEquals(2, cards.size)
        assertFalse(cards[0].gated)
        assertTrue(cards[1].gated)
        assertEquals(GATED_MESSAGE, GATED_MESSAGE)
        assertTrue(HfIndexParser.blocksDownload(null).not())

        val blobs = listOf(
            HfBlob("Sico-GUI-4B-Q8_0.gguf", 100, "a".repeat(64)),
            HfBlob("Sico-GUI-4B-Q4_K_M.gguf", 90, "b".repeat(64)),
            HfBlob("Sico-GUI-4B-Q4_K_M-00001-of-00002.gguf", 10, "c".repeat(64)),
            HfBlob("mmproj-Sico-GUI-4B-Q8_0.gguf", 20, "d".repeat(64)),
            HfBlob("mmproj-Sico-GUI-4B-f16.gguf", 30, "e".repeat(64)),
            HfBlob("mmproj-Sico-GUI-4B-bf16.gguf", 40, "f".repeat(64)),
            HfBlob("model.imatrix.gguf", 5, "0".repeat(64)),
        )
        val paired = GgufSelection.pair(blobs)
        assertEquals("sico-gui-4b-q4_k_m.gguf", paired.weights?.path?.lowercase())
        assertEquals("mmproj-sico-gui-4b-f16.gguf", paired.projector?.path?.lowercase())
        assertEquals("", paired.warning)
        assertEquals("Q4_K_M", GgufSelection.quantizationLabel("Sico-GUI-4B-Q4_K_M.gguf"))
        val textOnly = GgufSelection.pair(listOf(HfBlob("only-Q4_K_M.gguf", 10, "a".repeat(64))))
        assertEquals(TEXT_ONLY_WARNING, textOnly.warning)
        assertFalse(textOnly.visionReady)
    }
}
