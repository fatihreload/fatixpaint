package com.fatih.fatixpaint

import com.fatih.fatixpaint.core.DeviceProfile
import com.fatih.fatixpaint.core.DeviceProfile.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfileTest {
    @Test fun tiersFollowMemoryClass() {
        assertEquals(Tier.LOW, DeviceProfile.tier(96, false))
        assertEquals(Tier.LOW, DeviceProfile.tier(512, true))
        assertEquals(Tier.MID, DeviceProfile.tier(192, false))
        assertEquals(Tier.HIGH, DeviceProfile.tier(384, false))
    }

    @Test fun limitsGrowWithTier() {
        assertTrue(DeviceProfile.maxDrawingPixels(Tier.LOW) < DeviceProfile.maxDrawingPixels(Tier.HIGH))
        assertTrue(DeviceProfile.maxAnimPixels(Tier.LOW) < DeviceProfile.maxAnimPixels(Tier.HIGH))
        assertTrue(DeviceProfile.undoSteps(Tier.LOW) < DeviceProfile.undoSteps(Tier.HIGH))
        assertTrue(960L * 540L <= DeviceProfile.maxAnimPixels(Tier.LOW))
    }
}
