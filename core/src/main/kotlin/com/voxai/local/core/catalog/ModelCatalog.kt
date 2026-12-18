package com.voxai.local.core.catalog

import com.voxai.local.core.model.ModelKind
import com.voxai.local.core.model.Sha256
import java.util.Locale

/**
 * One file in the Galaxy Z Fold 8 default bundle.
 *
 * [remoteName] is the object name on the model host. [kind] is the local slot
 * the bytes are renamed into after the digest matches.
 */
data class PinnedFile(
    val repoId: String,
    val revision: String,
    val remoteName: String,
    val kind: ModelKind,
    val sizeBytes: Long,
    val sha256: String,
)

/** The recommended on-device set for this phone. */
data class RecommendedBundle(
    val deviceLabel: String,
    val title: String,
    val files: List<PinnedFile>,
) {
    val storageBytes: Long = files.sumOf { it.sizeBytes }

    val pinsReady: Boolean = files.isNotEmpty() && files.all { file ->
        file.repoId.isNotBlank() &&
            file.revision.isNotBlank() &&
            file.remoteName.isNotBlank() &&
            file.sizeBytes > 0 &&
            Sha256.matches(file.sha256, file.sha256)
    }
}

/**
 * Live pins for Sico-GUI-4B and Fluid Speech Pro.
 *
 * Revisions, names, sizes, and digests are the ML contract. Silero VAD is
 * already in app assets and is not listed here.
 */
object ZFold8Catalog {
    const val SICO_REPO = "bartowski/Sico-GUI-4B-GGUF"
    const val SICO_REVISION = "6624cc9393e036c7d9eec0fefb7b960ef28f6ba7"
    const val FLUID_REPO = "FluidVoice-Labs/fluid-speech-pro-onnx"
    const val FLUID_REVISION = "fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581"

    val bundle = RecommendedBundle(
        deviceLabel = "Galaxy Z Fold 8",
        title = "Sico-GUI-4B + Fluid Speech Pro",
        files = listOf(
            pin(SICO_REPO, SICO_REVISION, "Sico-GUI-4B-Q4_K_M.gguf", ModelKind.SICO_GGUF, 2_736_583_264L, "d90633f3d2d145450d332b606a788b53762494450b2a4324082e724d59c1b445"),
            pin(SICO_REPO, SICO_REVISION, "mmproj-Sico-GUI-4B-f16.gguf", ModelKind.SICO_MMPROJ, 672_423_552L, "94a13556cfb9079d96a6e04787e587a18829cbb6b04f42e4831999e72b9777e3"),
            pin(FLUID_REPO, FLUID_REVISION, "encoder-model.int8.onnx", ModelKind.FLUID_ENCODER, 955_592L, "07ad77459bd3bb165c2c53e978ed1dfd64c6e129b18af2ec5ee38343be1d4451"),
            pin(FLUID_REPO, FLUID_REVISION, "encoder-model.int8.onnx.data", ModelKind.FLUID_ENCODER_DATA, 745_971_712L, "d2f8bfbb1fa399f207cde85aa3fabee0d67f6730cb31cbf31832c10de69f9c3c"),
            pin(FLUID_REPO, FLUID_REVISION, "decoder.int8.onnx", ModelKind.FLUID_DECODER, 4_797L, "0bd3e225124a8a90373e500f62516270fd85fdf42237aa569489b232d21cac08"),
            pin(FLUID_REPO, FLUID_REVISION, "decoder.int8.onnx.data", ModelKind.FLUID_DECODER_DATA, 47_251_456L, "632c3cbf59d3eb2d2f7f4dda3bf8e28c045f7a3bb3dbef0f44529ba63926efaa"),
            pin(FLUID_REPO, FLUID_REVISION, "joiner.int8.onnx", ModelKind.FLUID_JOINER, 2_754L, "c0e995b659ed5e15fc0c38408ee56cd9a03e6d3329f304c32b9d5017c8cdd381"),
            pin(FLUID_REPO, FLUID_REVISION, "joiner.int8.onnx.data", ModelKind.FLUID_JOINER_DATA, 6_564_352L, "7473427ab99417fae8cf7025ba11507cb5dcc223194bae2f79064dde0936d0af"),
            pin(FLUID_REPO, FLUID_REVISION, "vocab.txt", ModelKind.FLUID_TOKENS, 93_939L, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
        ),
    )

    private fun pin(
        repoId: String,
        revision: String,
        remoteName: String,
        kind: ModelKind,
        sizeBytes: Long,
        sha256: String,
    ) = PinnedFile(repoId, revision, remoteName, kind, sizeBytes, sha256)
}

/** Decimal size label, matching the 4.21 GB bundle total. */
fun formatStorage(bytes: Long): String {
    if (bytes < 0) return "0 B"
    if (bytes < 1000) return "$bytes B"
    val gb = bytes / 1_000_000_000.0
    if (gb >= 1.0) return String.format(Locale.US, "%.2f GB", gb)
    val mb = bytes / 1_000_000.0
    if (mb >= 1.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.1f KB", bytes / 1_000.0)
}
