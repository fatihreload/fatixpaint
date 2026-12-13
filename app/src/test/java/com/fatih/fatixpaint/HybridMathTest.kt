package com.fatih.fatixpaint

import com.fatih.fatixpaint.core.HybridMath
import org.junit.Assert.assertEquals
import org.junit.Test

class HybridMathTest {
    @Test fun sameFpsMapsOneToOne() {
        assertEquals(5f, HybridMath.clipFrame(5, 24, 24, 30, true), 0.001f)
    }

    @Test fun differentFpsScalesTime() {
        assertEquals(10f, HybridMath.clipFrame(5, 12, 24, 100, true), 0.001f)
    }

    @Test fun loopWrapsAndNonLoopClamps() {
        assertEquals(2f, HybridMath.clipFrame(26, 24, 24, 24, true), 0.001f)
        assertEquals(23f, HybridMath.clipFrame(40, 24, 24, 24, false), 0.001f)
    }

    @Test fun framesNeededRoundsUp() {
        assertEquals(15, HybridMath.framesNeeded(30, 24, 12))
        assertEquals(13, HybridMath.framesNeeded(25, 24, 12))
    }

    @Test fun cameraKeysInterpolateAndHold() {
        val keys = java.util.concurrent.ConcurrentSkipListMap<Int, FloatArray>()
        assertEquals(null, HybridMath.camAt(keys, 3))
        keys[2] = floatArrayOf(0f, 10f, 4f, 0f, 0f, 0f)
        keys[6] = floatArrayOf(80f, 30f, 8f, 1f, 0f, 0f)
        assertEquals(0f, HybridMath.camAt(keys, 0)!![0], 0.001f)
        assertEquals(40f, HybridMath.camAt(keys, 4)!![0], 0.001f)
        assertEquals(6f, HybridMath.camAt(keys, 4)!![2], 0.001f)
        assertEquals(80f, HybridMath.camAt(keys, 20)!![0], 0.001f)
    }
}
