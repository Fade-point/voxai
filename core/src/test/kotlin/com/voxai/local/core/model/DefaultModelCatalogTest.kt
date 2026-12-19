package com.voxai.local.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultModelCatalogTest {
    @Test
    fun pinsSicoAndFluidArtifacts() {
        assertEquals(expected.size, DefaultModelCatalog.artifacts.size)
        assertEquals(expected.map { it.kind }, DefaultModelCatalog.artifacts.map { it.kind })
        expected.zip(DefaultModelCatalog.artifacts).forEach { (want, got) ->
            assertEquals(want.kind, got.kind)
            assertEquals(want.repoId, got.repoId)
            assertEquals(want.revision, got.revision)
            assertEquals(want.fileName, got.fileName)
            assertEquals(want.bytes, got.bytes)
            assertEquals(want.sha256, got.sha256)
            assertEquals(want.license, got.license)
            assertEquals(want.stored, got.storedRelativePath)
            assertEquals(ModelSlots.relativePath(want.kind), got.storedRelativePath)
            assertEquals(want.kind, ModelFiles.classify(got.fileName))
            assertEquals(
                "https://huggingface.co/${want.repoId}/resolve/${want.revision}/${want.fileName}",
                got.resolveUrl,
            )
            assertEquals(got.resolveUrl, DefaultModelCatalog.resolveUrl(got.repoId, got.revision, got.fileName))
        }
    }

    @Test
    fun reposShareRevisionAndLicense() {
        assertEquals("bartowski/Sico-GUI-4B-GGUF", DefaultModelCatalog.sico.repoId)
        assertEquals("6624cc9393e036c7d9eec0fefb7b960ef28f6ba7", DefaultModelCatalog.sico.revision)
        assertEquals(ModelLicense.MIT, DefaultModelCatalog.sico.license)
        assertEquals("MIT", DefaultModelCatalog.sico.license.spdx)
        assertEquals(2, DefaultModelCatalog.sico.artifacts.size)

        assertEquals("FluidVoice-Labs/fluid-speech-pro-onnx", DefaultModelCatalog.fluid.repoId)
        assertEquals("fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581", DefaultModelCatalog.fluid.revision)
        assertEquals(ModelLicense.CC_BY_4_0, DefaultModelCatalog.fluid.license)
        assertEquals("CC-BY-4.0", DefaultModelCatalog.fluid.license.spdx)
        assertEquals(7, DefaultModelCatalog.fluid.artifacts.size)

        assertTrue(DefaultModelCatalog.sico.artifacts.all { it.revision == DefaultModelCatalog.sico.revision })
        assertTrue(DefaultModelCatalog.fluid.artifacts.all { it.license == ModelLicense.CC_BY_4_0 })
        assertEquals(DefaultModelCatalog.sico.artifacts + DefaultModelCatalog.fluid.artifacts, DefaultModelCatalog.artifacts)
    }

    @Test
    fun dataFilesKeepUpstreamNamesAndGraphsAreRenamed() {
        val data = DefaultModelCatalog.fluid.artifacts.filter { it.kind.name.endsWith("_DATA") }
        assertEquals(3, data.size)
        data.forEach { artifact ->
            assertTrue(artifact.fileName.endsWith(".onnx.data"))
            assertEquals("fluid/${artifact.fileName}", artifact.storedRelativePath)
        }
        val renamed = DefaultModelCatalog.artifacts.filter { !it.fileName.endsWith(".onnx.data") }
        assertEquals(6, renamed.size)
        renamed.forEach { artifact ->
            assertTrue(artifact.storedRelativePath.endsWith(".gguf") ||
                artifact.storedRelativePath.endsWith(".mmproj") ||
                artifact.storedRelativePath.endsWith(".onnx") ||
                artifact.storedRelativePath.endsWith("tokens.txt"))
            assertFalse(artifact.storedRelativePath.endsWith(artifact.fileName))
        }
        assertEquals(
            DefaultModelCatalog.artifactFor(ModelKind.FLUID_TOKENS)?.fileName,
            "vocab.txt",
        )
        assertEquals("fluid/tokens.txt", DefaultModelCatalog.artifactFor(ModelKind.FLUID_TOKENS)?.storedRelativePath)
    }

    @Test
    fun hashesSizesAndLookupAreWellFormed() {
        val hashes = DefaultModelCatalog.artifacts.map { it.sha256 }
        val names = DefaultModelCatalog.artifacts.map { it.fileName }
        assertEquals(hashes.size, hashes.toSet().size)
        assertEquals(names.size, names.toSet().size)
        assertEquals(ModelKind.entries.filter { it != ModelKind.UNKNOWN }.toSet(), hashes.indices.map { expected[it].kind }.toSet())
        DefaultModelCatalog.artifacts.forEach { artifact ->
            assertTrue(artifact.bytes > 0L)
            assertTrue(artifact.sha256.matches(Regex("^[0-9a-f]{64}$")))
            assertTrue(Sha256.matches(artifact.sha256, artifact.sha256))
            assertTrue(artifact.resolveUrl.isNotBlank())
            assertEquals(artifact, DefaultModelCatalog.artifactFor(artifact.kind))
            assertEquals(artifact, DefaultModelCatalog.artifactForFileName("dir/${artifact.fileName.uppercase()}"))
            assertTrue(artifact.resolveUrl.startsWith("https://huggingface.co/"))
            assertTrue(artifact.resolveUrl.contains("/resolve/"))
            assertFalse(artifact.resolveUrl.contains(" "))
        }
        assertEquals(9, DefaultModelCatalog.artifacts.size)
        assertEquals(4_209_851_418L, DefaultModelCatalog.artifacts.sumOf { it.bytes })
        assertNull(DefaultModelCatalog.artifactFor(ModelKind.UNKNOWN))
        assertNull(DefaultModelCatalog.artifactForFileName("missing.bin"))
    }

    private data class Expected(
        val kind: ModelKind,
        val repoId: String,
        val revision: String,
        val fileName: String,
        val bytes: Long,
        val sha256: String,
        val license: ModelLicense,
        val stored: String,
    )

    private val expected = listOf(
        Expected(
            ModelKind.SICO_GGUF,
            "bartowski/Sico-GUI-4B-GGUF",
            "6624cc9393e036c7d9eec0fefb7b960ef28f6ba7",
            "Sico-GUI-4B-Q4_K_M.gguf",
            2736583264L,
            "d90633f3d2d145450d332b606a788b53762494450b2a4324082e724d59c1b445",
            ModelLicense.MIT,
            "sico-gui.gguf",
        ),
        Expected(
            ModelKind.SICO_MMPROJ,
            "bartowski/Sico-GUI-4B-GGUF",
            "6624cc9393e036c7d9eec0fefb7b960ef28f6ba7",
            "mmproj-Sico-GUI-4B-f16.gguf",
            672423552L,
            "94a13556cfb9079d96a6e04787e587a18829cbb6b04f42e4831999e72b9777e3",
            ModelLicense.MIT,
            "sico-gui.mmproj",
        ),
        Expected(
            ModelKind.FLUID_ENCODER,
            "FluidVoice-Labs/fluid-speech-pro-onnx",
            "fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581",
            "encoder-model.int8.onnx",
            955592L,
            "07ad77459bd3bb165c2c53e978ed1dfd64c6e129b18af2ec5ee38343be1d4451",
            ModelLicense.CC_BY_4_0,
            "fluid/encoder.onnx",
        ),
        Expected(
            ModelKind.FLUID_ENCODER_DATA,
            "FluidVoice-Labs/fluid-speech-pro-onnx",
            "fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581",
            "encoder-model.int8.onnx.data",
            745971712L,
            "d2f8bfbb1fa399f207cde85aa3fabee0d67f6730cb31cbf31832c10de69f9c3c",
            ModelLicense.CC_BY_4_0,
            "fluid/encoder-model.int8.onnx.data",
        ),
        Expected(
            ModelKind.FLUID_DECODER,
            "FluidVoice-Labs/fluid-speech-pro-onnx",
            "fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581",
            "decoder.int8.onnx",
            4797L,
            "0bd3e225124a8a90373e500f62516270fd85fdf42237aa569489b232d21cac08",
            ModelLicense.CC_BY_4_0,
            "fluid/decoder.onnx",
        ),
        Expected(
            ModelKind.FLUID_DECODER_DATA,
            "FluidVoice-Labs/fluid-speech-pro-onnx",
            "fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581",
            "decoder.int8.onnx.data",
            47251456L,
            "632c3cbf59d3e52d2f7f4dda3bf8e28c045f7a3bb3dbef0f44529ba63926efaa",
            ModelLicense.CC_BY_4_0,
            "fluid/decoder.int8.onnx.data",
        ),
        Expected(
            ModelKind.FLUID_JOINER,
            "FluidVoice-Labs/fluid-speech-pro-onnx",
            "fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581",
            "joiner.int8.onnx",
            2754L,
            "c0e995b659ed5e15fc0c38408ee56cd9a03e6d3329f304c32b9d5017c8cdd381",
            ModelLicense.CC_BY_4_0,
            "fluid/joiner.onnx",
        ),
        Expected(
            ModelKind.FLUID_JOINER_DATA,
            "FluidVoice-Labs/fluid-speech-pro-onnx",
            "fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581",
            "joiner.int8.onnx.data",
            6564352L,
            "7473427ab99417fae8cf7025ba11507cb5dcc223194bae2f79064dde0936d0af",
            ModelLicense.CC_BY_4_0,
            "fluid/joiner.int8.onnx.data",
        ),
        Expected(
            ModelKind.FLUID_TOKENS,
            "FluidVoice-Labs/fluid-speech-pro-onnx",
            "fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581",
            "vocab.txt",
            93939L,
            "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d",
            ModelLicense.CC_BY_4_0,
            "fluid/tokens.txt",
        ),
    )
}
