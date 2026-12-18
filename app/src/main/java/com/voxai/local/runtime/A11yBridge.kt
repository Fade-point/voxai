package com.voxai.local.runtime

import com.voxai.local.core.command.ScrollDirection
import com.voxai.local.core.tree.RectI
import com.voxai.local.core.tree.UiNode

sealed class CaptureResult {
    data class Image(val png: ByteArray) : CaptureResult()
    data object Secure : CaptureResult()
    data object Unavailable : CaptureResult()
}

interface A11yBridge {
    fun global(action: Int): Boolean
    fun tree(): List<UiNode>
    fun click(node: UiNode): Boolean
    fun tap(x: Int, y: Int): Boolean
    fun setText(node: UiNode, text: String): Boolean
    fun scroll(direction: ScrollDirection): Boolean
    fun annotate(bounds: RectI)
    fun flash()
    fun currentPackage(): String
    fun probeSecure(): Boolean
    fun capture(): CaptureResult
    fun screenSize(): Pair<Int, Int>
}

interface SessionHost {
    fun shutdown()
}
