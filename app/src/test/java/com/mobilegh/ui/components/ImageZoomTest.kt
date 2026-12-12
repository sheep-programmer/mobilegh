package com.mobilegh.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class ImageZoomTest {
    @Test fun wideImageStaysCenteredUntilItFillsScreenHeight() {
        val bounds = IntSize(400, 800)
        val photo = IntSize(400, 100)
        val edge = clampImageOffset(Offset(1600f, -1000f), 3f, bounds, photo)
        assertEquals(400f, edge.x, 0f)
        assertEquals(0f, edge.y, 0f)
        assertEquals(Offset.Zero, clampImageOffset(edge, 1f, bounds, photo))
    }

    @Test fun longPhotoCanReachBothEndsWithoutMovingIntoEmptySpace() {
        val viewport = IntSize(400, 800)
        val photo = IntSize(100, 800)
        val top = clampImageOffset(Offset(5000f, 5000f), 4f, viewport, photo)
        val bottom = clampImageOffset(Offset(-5000f, -5000f), 4f, viewport, photo)
        assertEquals(0f, bottom.x, 0f)
        assertEquals(1200f, top.y, 0f)
        assertEquals(-1200f, bottom.y, 0f)
    }
}
