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
    UNKNOWN,
}

/** Classifies a picker file name. A GGUF whose name contains `mmproj` is the projector. */
object ModelFiles {
    /** Order matters: mmproj is tested before the generic GGUF rule, tokens before ONNX names. */
    fun classify(fileName: String): ModelKind {
        val name = fileName.lowercase()
        return when {
            "mmproj" in name && name.endsWith(".gguf") -> ModelKind.SICO_MMPROJ
            name.endsWith(".gguf") -> ModelKind.SICO_GGUF
            "token" in name -> ModelKind.FLUID_TOKENS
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
 * Whether all four Fluid Speech Pro files are trusted.
 * [complete] is required before sherpa-onnx takes the microphone.
 */
data class FluidSet(
    val encoder: Boolean,
    val decoder: Boolean,
    val joiner: Boolean,
    val tokens: Boolean,
) {
    val complete: Boolean = encoder && decoder && joiner && tokens
}
