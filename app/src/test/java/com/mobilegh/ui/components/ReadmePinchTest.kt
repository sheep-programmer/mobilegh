package com.mobilegh.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadmePinchTest {
    @Test fun jitterAndCloselySpacedFingersDoNotCauseABigJump() {
        val pinch = ReadmePinch(span = 12f, scale = 1f, slop = 8f, padding = 24f)
        assertEquals(1f, pinch.scaleAt(18f), 0f)
        assertEquals(1f, pinch.scaleAt(6f), 0f)
        assertEquals(1f, pinch.scaleAt(20f), 0f)
        assertTrue(pinch.scaleAt(24f) in 1.05f..1.15f)
        assertEquals(1f, pinch.scaleAt(12f), 0f)
    }

    @Test fun scaleIsIndependentOfHowManyMoveEventsAreDelivered() {
        val sparse = ReadmePinch(72f, 1f, 8f, 24f)
        val dense = ReadmePinch(72f, 1f, 8f, 24f)
        for (distance in 73..196) dense.scaleAt(distance.toFloat())
        assertEquals(sparse.scaleAt(197f), dense.scaleAt(197f), 0.001f)
    }

    @Test fun reversingFromEitherLimitRespondsWithoutRetracingOvershoot() {
        val pinch = ReadmePinch(80f, 2f, 8f, 24f)
        assertEquals(4f, pinch.scaleAt(250f), 0f)
        assertTrue(pinch.scaleAt(240f) < 4f)
        assertEquals(1f, pinch.scaleAt(20f), 0f)
        assertTrue(pinch.scaleAt(30f) > 1f)
    }
}
