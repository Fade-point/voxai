package com.voxai.local.core.model

import java.security.MessageDigest

object Sha256 {
    fun hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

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

    fun matches(expected: String, actual: String): Boolean {
        if (!expected.matches(SHA256_PATTERN) || !actual.matches(SHA256_PATTERN)) return false
        return expected.equals(actual, ignoreCase = true)
    }

    private fun ByteArray.toHex(): String = joinToString("") { byte -> "%02x".format(byte) }

    private val SHA256_PATTERN = Regex("^[0-9a-fA-F]{64}$")
}

object GgufHeader {
    fun isValid(header: ByteArray): Boolean = version(header) != null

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

enum class ModelKind {
    SICO_GGUF,
    SICO_MMPROJ,
    FLUID_ENCODER,
    FLUID_DECODER,
    FLUID_JOINER,
    FLUID_TOKENS,
    UNKNOWN,
}

object ModelFiles {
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

data class SicoSet(
    val weights: Boolean,
    val mmproj: Boolean,
    val weightsHashOk: Boolean,
    val mmprojHashOk: Boolean,
) {
    val ready: Boolean = weights && mmproj && weightsHashOk && mmprojHashOk
}

data class FluidSet(
    val encoder: Boolean,
    val decoder: Boolean,
    val joiner: Boolean,
    val tokens: Boolean,
) {
    val complete: Boolean = encoder && decoder && joiner && tokens
}
