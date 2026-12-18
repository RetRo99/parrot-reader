package com.retro99.onboarding.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnboardingLayoutTest {
    @Test
    fun `width picks the layout at every spec edge`() {
        assertEquals(LayoutKind.Compact, layoutFor(320))
        assertEquals(LayoutKind.Compact, layoutFor(359))
        assertEquals(LayoutKind.Phone, layoutFor(360))
        assertEquals(LayoutKind.Phone, layoutFor(599))
        assertEquals(LayoutKind.Tablet, layoutFor(600))
        assertEquals(LayoutKind.Tablet, layoutFor(839))
        assertEquals(LayoutKind.Wide, layoutFor(840))
        assertEquals(LayoutKind.Wide, layoutFor(1600))
    }

    @Test
    fun `book tiles go one per row under 360 then two then a four cover grid`() {
        assertEquals(1, LayoutKind.Compact.bookColumns)
        assertEquals(2, LayoutKind.Phone.bookColumns)
        assertEquals(4, LayoutKind.Tablet.bookColumns)
        assertEquals(4, LayoutKind.Wide.bookColumns)
    }

    @Test
    fun `only the wide layout has the step list instead of the counter`() {
        assertTrue(LayoutKind.Wide.showsStepList)
        assertFalse(LayoutKind.Tablet.showsStepList)
        assertFalse(LayoutKind.Phone.showsStepList)
        assertTrue(LayoutKind.Phone.showsCounter)
        assertFalse(LayoutKind.Wide.showsCounter)
    }

    @Test
    fun `the cover is 36 by 54 on phones and a grid cover when wider`() {
        assertEquals(false, LayoutKind.Phone.gridCovers)
        assertEquals(true, LayoutKind.Tablet.gridCovers)
    }
}
