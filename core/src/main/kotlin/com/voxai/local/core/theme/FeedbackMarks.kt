package com.voxai.local.core.theme

object FeedbackMarks {
    const val TAP_FILL = 0xFF2F6BFF.toInt()
    const val TAP_STROKE = 0xFFFFFFFF.toInt()
    const val HALO = 0xFF12151C.toInt()
    const val LOCATE_RING = 0xFFFF2D2D.toInt()
    const val ARROW = 0xFFFFD84A.toInt()
    const val LIGHT_BACKDROP = 0xFFFFFFFF.toInt()
    const val DARK_BACKDROP = 0xFF000000.toInt()

    fun gaps(): List<ContrastGap> {
        val pairs = listOf(
            Triple("tap stroke vs halo", TAP_STROKE to HALO, Contrast.UI),
            Triple("halo vs light backdrop", HALO to LIGHT_BACKDROP, Contrast.UI),
            Triple("tap stroke vs dark backdrop", TAP_STROKE to DARK_BACKDROP, Contrast.UI),
            Triple("tap fill vs stroke", TAP_FILL to TAP_STROKE, Contrast.UI),
            Triple("tap fill vs light backdrop", TAP_FILL to LIGHT_BACKDROP, Contrast.UI),
            Triple("tap fill vs dark backdrop", TAP_FILL to DARK_BACKDROP, Contrast.UI),
            Triple("locate ring vs halo", LOCATE_RING to HALO, Contrast.UI),
            Triple("locate ring vs light backdrop", LOCATE_RING to LIGHT_BACKDROP, Contrast.UI),
            Triple("locate ring vs dark backdrop", LOCATE_RING to DARK_BACKDROP, Contrast.UI),
            Triple("arrow vs halo", ARROW to HALO, Contrast.UI),
        )
        return pairs.mapNotNull { (name, colors, minimum) ->
            val ratio = Contrast.ratio(colors.first, colors.second)
            if (ratio < minimum) ContrastGap(name, ratio, minimum) else null
        }
    }
}
