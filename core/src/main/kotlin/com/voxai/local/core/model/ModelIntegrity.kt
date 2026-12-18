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
    FLUID_DECODER,
    FLUID_JOINER,
    FLUID_TOKENS,
    FLUID_ENCODER_DATA,
    FLUID_DECODER_DATA,
    FLUID_JOINER_DATA,
    UNKNOWN,
}

/**
 * Classifies a picker or archive entry name.
 *
 * External-data names are matched before generic ONNX names, because those
 * filenames contain both `int8` and `.onnx`. Split GGUF shards and imatrix
 * files are not weights.
 */
object ModelFiles {
    fun classify(fileName: String): ModelKind {
        val name = fileName.substringAfterLast('/').substringAfterLast('\\').lowercase()
        return when {
            "mmproj" in name && name.endsWith(".gguf") -> ModelKind.SICO_MMPROJ
            name.endsWith(".gguf") && "imatrix" !in name && !isSplitGguf(name) -> ModelKind.SICO_GGUF
            name == "encoder-model.int8.onnx.data" -> ModelKind.FLUID_ENCODER_DATA
            name == "decoder.int8.onnx.data" -> ModelKind.FLUID_DECODER_DATA
            name == "joiner.int8.onnx.data" -> ModelKind.FLUID_JOINER_DATA
            name == "vocab.txt" || "token" in name -> ModelKind.FLUID_TOKENS
            "joiner" in name && name.endsWith(".onnx") -> ModelKind.FLUID_JOINER
            "decoder" in name && name.endsWith(".onnx") -> ModelKind.FLUID_DECODER
            ("encoder" in name || name.endsWith(".int8.onnx")) && name.endsWith(".onnx") -> ModelKind.FLUID_ENCODER
            else -> ModelKind.UNKNOWN
        }
    }

    /** True for llama.cpp split shards such as `model-00001-of-00003.gguf`. */
    fun isSplitGguf(name: String): Boolean = SPLIT.containsMatchIn(name.lowercase())

    private val SPLIT = Regex("-\\d{5}-of-\\d{5}")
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
 * Whether Fluid Speech Pro can start.
 *
 * The four graph files must be trusted, and so must the external-data files
 * the graphs reference by their upstream names. Silero VAD is bundled and is
 * not part of this set.
 */
data class FluidSet(
    val encoder: Boolean,
    val decoder: Boolean,
    val joiner: Boolean,
    val tokens: Boolean,
    val encoderData: Boolean = false,
    val decoderData: Boolean = false,
    val joinerData: Boolean = false,
) {
    val complete: Boolean =
        encoder && decoder && joiner && tokens && encoderData && decoderData && joinerData
}
