package com.voxai.local.core.model

import java.security.MessageDigest

/** SHA-256 helpers for model files. Digests are lowercase hex. Comparison is case-insensitive. */
object Sha256 {
    /** Hash of an in-memory buffer, including the system prompt bytes. */
    fun hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    /**
     * Hash a stream. [read] returns the count copied into the buffer, 0 to retry,
     * or a negative value at end of file. Matches [java.io.InputStream.read].
     */
    fun hexStreaming(read: (ByteArray) -> Int): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            if (count == 0) continue
            digest.update(buffer, 0, count)
        }
        return digest.digest().toHex()
    }

    /** True only when both strings are 64 hex characters and equal, ignoring case. */
    fun matches(expected: String, actual: String): Boolean {
        if (!expected.matches(SHA256_PATTERN) || !actual.matches(SHA256_PATTERN)) return false
        return expected.equals(actual, ignoreCase = true)
    }

    private fun ByteArray.toHex(): String = joinToString("") { byte -> "%02x".format(byte) }

    private val SHA256_PATTERN = Regex("^[0-9a-fA-F]{64}$")
}

/** GGUF magic and version. Versions outside 1..6 are rejected before a file is kept. */
object GgufHeader {
    /** True when [version] returns a supported GGUF version. */
    fun isValid(header: ByteArray): Boolean = version(header) != null

    /** Little-endian version after the `GGUF` magic, or null when the header is too short or wrong. */
    fun version(header: ByteArray): Int? {
        if (header.size < 8) return null
        if (header[0] != 'G'.code.toByte() ||
            header[1] != 'G'.code.toByte() ||
            header[2] != 'U'.code.toByte() ||
            header[3] != 'F'.code.toByte()
        ) {
            return null
        }
        val version = (header[4].toInt() and 0xFF) or
            ((header[5].toInt() and 0xFF) shl 8) or
            ((header[6].toInt() and 0xFF) shl 16) or
            ((header[7].toInt() and 0xFF) shl 24)
        return version.takeIf { it in 1..6 }
    }
}

/** Import slot. [UNKNOWN] is refused by the repository. */
enum class ModelKind {
    SICO_GGUF,
    SICO_MMPROJ,
    FLUID_ENCODER,
    /** External weights. The encoder graph references `encoder-model.int8.onnx.data`. */
    FLUID_ENCODER_DATA,
    FLUID_DECODER,
    /** External weights. The decoder graph references `decoder.int8.onnx.data`. */
    FLUID_DECODER_DATA,
    FLUID_JOINER,
    /** External weights. The joiner graph references `joiner.int8.onnx.data`. */
    FLUID_JOINER_DATA,
    FLUID_TOKENS,
    UNKNOWN,
}

/**
 * On-disk names under `filesDir/models`.
 *
 * Graph files are stored under short names because sherpa is given those paths.
 * `.onnx.data` files keep the upstream filename. ONNX resolves that name next
 * to the graph, so renaming a weight file would make the graph fail to load.
 */
object ModelSlots {
    /** Row order on the models screen. */
    val ordered: List<ModelKind> = listOf(
        ModelKind.SICO_GGUF,
        ModelKind.SICO_MMPROJ,
        ModelKind.FLUID_ENCODER,
        ModelKind.FLUID_ENCODER_DATA,
        ModelKind.FLUID_DECODER,
        ModelKind.FLUID_DECODER_DATA,
        ModelKind.FLUID_JOINER,
        ModelKind.FLUID_JOINER_DATA,
        ModelKind.FLUID_TOKENS,
    )

    /** Path relative to the models directory. */
    fun relativePath(kind: ModelKind): String = when (kind) {
        ModelKind.SICO_GGUF -> "sico-gui.gguf"
        ModelKind.SICO_MMPROJ -> "sico-gui.mmproj"
        ModelKind.FLUID_ENCODER -> "fluid/encoder.onnx"
        ModelKind.FLUID_ENCODER_DATA -> "fluid/encoder-model.int8.onnx.data"
        ModelKind.FLUID_DECODER -> "fluid/decoder.onnx"
        ModelKind.FLUID_DECODER_DATA -> "fluid/decoder.int8.onnx.data"
        ModelKind.FLUID_JOINER -> "fluid/joiner.onnx"
        ModelKind.FLUID_JOINER_DATA -> "fluid/joiner.int8.onnx.data"
        ModelKind.FLUID_TOKENS -> "fluid/tokens.txt"
        ModelKind.UNKNOWN -> "unused.bin"
    }

    /** Label for one models-screen row. */
    fun title(kind: ModelKind): String = when (kind) {
        ModelKind.SICO_GGUF -> "Sico-GUI weights"
        ModelKind.SICO_MMPROJ -> "Sico-GUI mmproj"
        ModelKind.FLUID_ENCODER -> "Fluid encoder"
        ModelKind.FLUID_ENCODER_DATA -> "Fluid encoder weights"
        ModelKind.FLUID_DECODER -> "Fluid decoder"
        ModelKind.FLUID_DECODER_DATA -> "Fluid decoder weights"
        ModelKind.FLUID_JOINER -> "Fluid joiner"
        ModelKind.FLUID_JOINER_DATA -> "Fluid joiner weights"
        ModelKind.FLUID_TOKENS -> "Fluid tokens"
        ModelKind.UNKNOWN -> "Unknown"
    }
}

/**
 * Classifies a file name from the picker or a download.
 * A GGUF whose name contains `mmproj` is the projector.
 * `.onnx.data` is classified before `.onnx`, so a weight file is not stored as a graph.
 */
object ModelFiles {
    /**
     * Order matters: mmproj before the generic GGUF rule, external data before
     * graphs, and `vocab.txt` / token names before ONNX names.
     */
    fun classify(fileName: String): ModelKind {
        val name = fileName.replace('\\', '/').substringAfterLast('/').lowercase()
        return when {
            "mmproj" in name && name.endsWith(".gguf") -> ModelKind.SICO_MMPROJ
            name.endsWith(".gguf") -> ModelKind.SICO_GGUF
            name.endsWith(".onnx.data") -> when {
                "joiner" in name -> ModelKind.FLUID_JOINER_DATA
                "decoder" in name -> ModelKind.FLUID_DECODER_DATA
                "encoder" in name -> ModelKind.FLUID_ENCODER_DATA
                else -> ModelKind.UNKNOWN
            }
            name == "vocab.txt" || "token" in name -> ModelKind.FLUID_TOKENS
            "joiner" in name && name.endsWith(".onnx") -> ModelKind.FLUID_JOINER
            "decoder" in name && name.endsWith(".onnx") -> ModelKind.FLUID_DECODER
            ("encoder" in name || "int8" in name) && name.endsWith(".onnx") -> ModelKind.FLUID_ENCODER
            else -> ModelKind.UNKNOWN
        }
    }
}

/**
 * Whether both Sico-GUI files are present and their sidecar hashes matched.
 * [ready] is the gate before a screenshot is sent to llama.cpp.
 */
data class SicoSet(
    val weights: Boolean,
    val mmproj: Boolean,
    val weightsHashOk: Boolean,
    val mmprojHashOk: Boolean,
) {
    val ready: Boolean = weights && mmproj && weightsHashOk && mmprojHashOk
}

/**
 * Whether the Fluid Speech Pro files are trusted.
 *
 * The pinned int8 package is seven files. Each graph is small and names its
 * weights with an exact filename (`encoder-model.int8.onnx.data`,
 * `decoder.int8.onnx.data`, `joiner.int8.onnx.data`). [complete] is true only
 * when the four graph and token files and those three weight files are trusted.
 * A self-contained ONNX can still be copied into a graph slot, but it does not
 * pass this check. One rule covers picker import and [ModelStorage.commit].
 * [complete] is required before sherpa-onnx takes the microphone.
 */
data class FluidSet(
    val encoder: Boolean,
    val decoder: Boolean,
    val joiner: Boolean,
    val tokens: Boolean,
    val encoderData: Boolean,
    val decoderData: Boolean,
    val joinerData: Boolean,
) {
    /** Encoder, decoder, joiner, and tokens, without the external weight files. */
    val graphsTrusted: Boolean = encoder && decoder && joiner && tokens

    /** The three `.onnx.data` files. */
    val weightsTrusted: Boolean = encoderData && decoderData && joinerData

    val complete: Boolean = graphsTrusted && weightsTrusted
}
