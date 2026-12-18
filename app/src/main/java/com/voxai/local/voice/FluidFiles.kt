package com.voxai.local.voice

/**
 * Absolute paths of the four Fluid Speech Pro graph files.
 *
 * External weights are not included. They must already sit in the encoder
 * file's directory under `encoder-model.int8.onnx.data`, `decoder.int8.onnx.data`,
 * and `joiner.int8.onnx.data`, which is what the ONNX graphs reference.
 */
data class FluidFiles(
    val encoder: String,
    val decoder: String,
    val joiner: String,
    val tokens: String,
)
