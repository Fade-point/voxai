package com.voxai.local.core.model

/**
 * License of a pinned catalog file.
 * [spdx] is the identifier shown next to a download.
 */
enum class ModelLicense(val spdx: String) {
    MIT("MIT"),
    CC_BY_4_0("CC-BY-4.0"),
}

/**
 * One pinned file in [DefaultModelCatalog].
 *
 * [fileName] is the upstream name. [storedRelativePath] is where [ModelStorage]
 * keeps it. Weight files use the same name in both places.
 */
data class CatalogArtifact(
    val kind: ModelKind,
    val repoId: String,
    val revision: String,
    val fileName: String,
    val bytes: Long,
    val sha256: String,
    val license: ModelLicense,
) {
    /** Hugging Face resolve URL. This string is not opened here. */
    val resolveUrl: String
        get() = DefaultModelCatalog.resolveUrl(repoId, revision, fileName)

    /** Path under `filesDir/models`, matching [ModelSlots.relativePath]. */
    val storedRelativePath: String
        get() = ModelSlots.relativePath(kind)
}

/** One pinned repository and the files VoxAI installs from it. */
data class PinnedRepo(
    val repoId: String,
    val revision: String,
    val license: ModelLicense,
    val artifacts: List<CatalogArtifact>,
)

/**
 * Pinned model manifest for the on-device slots.
 *
 * Sico-GUI is `bartowski/Sico-GUI-4B-GGUF` at `6624cc9393e036c7d9eec0fefb7b960ef28f6ba7` (MIT).
 * Fluid Speech Pro int8 is `FluidVoice-Labs/fluid-speech-pro-onnx` at
 * `fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581` (CC-BY-4.0).
 * Resolve URLs are `https://huggingface.co/<repoId>/resolve/<revision>/<fileName>`.
 * This object does not open a connection. A downloader reads [artifacts], fetches
 * the bytes elsewhere, and passes them to [ModelStorage.commit] with [CatalogArtifact.sha256].
 */
object DefaultModelCatalog {
    const val HUGGING_FACE_HOST: String = "https://huggingface.co"

    val sico: PinnedRepo = repo(
        repoId = "bartowski/Sico-GUI-4B-GGUF",
        revision = "6624cc9393e036c7d9eec0fefb7b960ef28f6ba7",
        license = ModelLicense.MIT,
        files = listOf(
            pin(
                ModelKind.SICO_GGUF,
                "Sico-GUI-4B-Q4_K_M.gguf",
                2736583264L,
                "d90633f3d2d145450d332b606a788b53762494450b2a4324082e724d59c1b445",
            ),
            pin(
                ModelKind.SICO_MMPROJ,
                "mmproj-Sico-GUI-4B-f16.gguf",
                672423552L,
                "94a13556cfb9079d96a6e04787e587a18829cbb6b04f42e4831999e72b9777e3",
            ),
        ),
    )

    val fluid: PinnedRepo = repo(
        repoId = "FluidVoice-Labs/fluid-speech-pro-onnx",
        revision = "fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581",
        license = ModelLicense.CC_BY_4_0,
        files = listOf(
            pin(
                ModelKind.FLUID_ENCODER,
                "encoder-model.int8.onnx",
                955592L,
                "07ad77459bd3bb165c2c53e978ed1dfd64c6e129b18af2ec5ee38343be1d4451",
            ),
            pin(
                ModelKind.FLUID_ENCODER_DATA,
                "encoder-model.int8.onnx.data",
                745971712L,
                "d2f8bfbb1fa399f207cde85aa3fabee0d67f6730cb31cbf31832c10de69f9c3c",
            ),
            pin(
                ModelKind.FLUID_DECODER,
                "decoder.int8.onnx",
                4797L,
                "0bd3e225124a8a90373e500f62516270fd85fdf42237aa569489b232d21cac08",
            ),
            pin(
                ModelKind.FLUID_DECODER_DATA,
                "decoder.int8.onnx.data",
                47251456L,
                "632c3cbf59d3e52d2f7f4dda3bf8e28c045f7a3bb3dbef0f44529ba63926efaa",
            ),
            pin(
                ModelKind.FLUID_JOINER,
                "joiner.int8.onnx",
                2754L,
                "c0e995b659ed5e15fc0c38408ee56cd9a03e6d3329f304c32b9d5017c8cdd381",
            ),
            pin(
                ModelKind.FLUID_JOINER_DATA,
                "joiner.int8.onnx.data",
                6564352L,
                "7473427ab99417fae8cf7025ba11507cb5dcc223194bae2f79064dde0936d0af",
            ),
            pin(
                ModelKind.FLUID_TOKENS,
                "vocab.txt",
                93939L,
                "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d",
            ),
        ),
    )

    /** Sico files first, then Fluid, in [ModelSlots.ordered] order. */
    val artifacts: List<CatalogArtifact> = sico.artifacts + fluid.artifacts

    /** Build the resolve URL for one pinned file. Does not open a connection. */
    fun resolveUrl(repoId: String, revision: String, fileName: String): String {
        return "$HUGGING_FACE_HOST/$repoId/resolve/$revision/$fileName"
    }

    /** The pin for [kind], or null for [ModelKind.UNKNOWN]. */
    fun artifactFor(kind: ModelKind): CatalogArtifact? = artifacts.firstOrNull { it.kind == kind }

    /** Match an upstream file name, ignoring directories and case. */
    fun artifactForFileName(fileName: String): CatalogArtifact? {
        val base = fileName.replace('\\', '/').substringAfterLast('/')
        return artifacts.firstOrNull { it.fileName.equals(base, ignoreCase = true) }
    }

    private fun repo(
        repoId: String,
        revision: String,
        license: ModelLicense,
        files: List<Pin>,
    ): PinnedRepo {
        val artifacts = files.map { file ->
            CatalogArtifact(
                kind = file.kind,
                repoId = repoId,
                revision = revision,
                fileName = file.fileName,
                bytes = file.bytes,
                sha256 = file.sha256,
                license = license,
            )
        }
        return PinnedRepo(repoId, revision, license, artifacts)
    }

    private fun pin(kind: ModelKind, fileName: String, bytes: Long, sha256: String): Pin {
        return Pin(kind, fileName, bytes, sha256)
    }

    private data class Pin(
        val kind: ModelKind,
        val fileName: String,
        val bytes: Long,
        val sha256: String,
    )
}
