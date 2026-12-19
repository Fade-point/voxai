package com.voxai.local.core

import com.voxai.local.core.fold.FoldNav
import com.voxai.local.core.fold.Hinge
import com.voxai.local.core.fold.HingeOrientation
import com.voxai.local.core.fold.HingeState
import com.voxai.local.core.fold.NavChrome
import com.voxai.local.core.fold.ZFold8
import com.voxai.local.core.io.BoundedIo
import com.voxai.local.core.io.BoundedIoException
import com.voxai.local.core.model.ArchiveGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader

class BoundedIoTest {
    @Test
    fun readCharsStopsAtTheCapWithoutConsumingTheContract() {
        val text = "abcdefghij"
        val read = BoundedIo.readChars(StringReader(text), 4)
        assertEquals("abcd", read)
        assertEquals("short", BoundedIo.readChars(StringReader("short"), 20))
        assertEquals("", BoundedIo.readChars(StringReader("anything"), 0))
    }

    @Test
    fun copyCappedWritesUntilTheCapAndRejectsALyingStream() {
        val payload = ByteArray(100) { it.toByte() }
        val ok = ByteArrayOutputStream()
        val written = BoundedIo.copyCapped(ByteArrayInputStream(payload), ok, 100)
        assertEquals(100L, written)
        assertEquals(100, ok.size())

        try {
            BoundedIo.copyCapped(ByteArrayInputStream(payload), ByteArrayOutputStream(), 40)
            fail("expected cap")
        } catch (error: BoundedIoException) {
            assertEquals("too-large", error.message)
        }
        assertTrue(ArchiveGuard.MAX_TOTAL_BYTES > 0)
    }

    @Test
    fun coverAndInnerScreenBothUseTheTopCornerMenu() {
        val coverW = ZFold8.coverWidthDp()
        val coverH = ZFold8.coverHeightDp()
        assertEquals(NavChrome.MENU, FoldNav.chrome(coverW, coverH, hinge = null))

        val innerW = ZFold8.innerWidthDp()
        val innerH = ZFold8.innerHeightDp()
        assertEquals(NavChrome.MENU, FoldNav.chrome(innerW, innerH, hinge = null))

        val book = Hinge(HingeOrientation.VERTICAL, HingeState.HALF_OPENED, separating = true)
        assertEquals(NavChrome.MENU, FoldNav.chrome(innerW, innerH, book))

        val tabletop = Hinge(HingeOrientation.HORIZONTAL, HingeState.HALF_OPENED, separating = true)
        assertEquals(NavChrome.MENU, FoldNav.chrome(innerW, innerH, tabletop))
    }
}
