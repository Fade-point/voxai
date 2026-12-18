package com.voxai.local.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlin.math.max
import kotlin.math.roundToInt

/** Tightly packed RGB24, row-major, no alpha. [bytes] length is `width * height * 3`. */
data class RgbImage(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
)

/** Decodes a PNG screenshot and scales the long edge to at most [MAX_EDGE] pixels. */
object ScreenshotRgb {
    private const val MAX_EDGE = 1440

    /** RGB24 image, or null when the PNG cannot be decoded or has no pixels. */
    fun decode(png: ByteArray): RgbImage? {
        val decoded = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
        val bitmap = scale(decoded)
        if (bitmap !== decoded) decoded.recycle()
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) {
            bitmap.recycle()
            return null
        }
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.recycle()
        val rgb = ByteArray(width * height * 3)
        var offset = 0
        for (pixel in pixels) {
            rgb[offset++] = ((pixel shr 16) and 0xff).toByte()
            rgb[offset++] = ((pixel shr 8) and 0xff).toByte()
            rgb[offset++] = (pixel and 0xff).toByte()
        }
        return RgbImage(rgb, width, height)
    }

    private fun scale(bitmap: Bitmap): Bitmap {
        val edge = max(bitmap.width, bitmap.height)
        if (edge <= MAX_EDGE || edge == 0) return bitmap
        val scale = MAX_EDGE.toFloat() / edge.toFloat()
        val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }
}
