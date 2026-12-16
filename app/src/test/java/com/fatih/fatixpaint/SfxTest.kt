package com.fatih.fatixpaint

import com.fatih.fatixpaint.core.Sfx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SfxTest {
    @Test fun everyEffectIsAWavWithSound() {
        Sfx.values().forEach { s ->
            val b = s.wav()
            assertEquals("RIFF", String(b, 0, 4))
            assertEquals("WAVE", String(b, 8, 4))
            assertTrue(s.label, b.drop(44).any { it != 0.toByte() })
        }
    }
}
