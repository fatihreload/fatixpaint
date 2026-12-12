package com.fatih.fatixpaint

import com.fatih.fatixpaint.core.PixelOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelOpsTest {
    @Test fun floodFillStaysInsideWall() {
        val w = 5; val h = 5
        val px = IntArray(w * h) // transparent
        for (y in 0 until h) px[y * w + 2] = 0xFF000000.toInt() // vertical wall
        val fill = 0xFFFF0000.toInt()
        assertTrue(PixelOps.floodFill(px, w, h, 0, 0, fill, 0))
        assertEquals(fill, px[0]); assertEquals(fill, px[1 * w + 1])
        assertEquals(0, px[3]); assertEquals(0xFF000000.toInt(), px[2])
    }

    @Test fun floodFillSameColorNoChange() {
        val px = IntArray(4) { 0xFF00FF00.toInt() }
        assertFalse(PixelOps.floodFill(px, 2, 2, 0, 0, 0xFF00FF00.toInt(), 0))
    }

    @Test fun hexRoundTrip() {
        assertEquals(0xFF8B5CF6.toInt(), PixelOps.parseHex("#8b5cf6"))
        assertEquals("8B5CF6", PixelOps.toHex(0xFF8B5CF6.toInt()))
        assertNull(PixelOps.parseHex("xyz"))
    }
}
