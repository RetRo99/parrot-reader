package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals

class IosSelectionRectTest {
    @Test fun growsByOneLineAboveAndBelow() {
        assertEquals(PageRect(40.0, 72.0, 90.0, 152.0), PageRect(40.0, 100.0, 90.0, 124.0).withNeighbourLines(28.0))
    }

    @Test fun unknownLineHeightKeepsTheRect() {
        val rect = PageRect(40.0, 100.0, 90.0, 124.0)
        assertEquals(rect, rect.withNeighbourLines(0.0))
        assertEquals(rect, rect.withNeighbourLines(Double.NaN))
    }
}
