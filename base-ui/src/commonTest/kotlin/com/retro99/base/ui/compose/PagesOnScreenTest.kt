package com.retro99.base.ui.compose

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PagesOnScreenTest {
    private val phoneUpright = DpSize(411.dp, 914.dp)
    private val lenovoUpright = DpSize(900.dp, 1440.dp)
    private val lenovoSideways = DpSize(1440.dp, 900.dp)

    @Test
    fun theSettingIsOfferedFromTheWebReadersTwoPageWidth() {
        assertFalse(offersPagesOnScreen(phoneUpright))
        assertFalse(offersPagesOnScreen(DpSize(899.9.dp, 1440.dp)))
        assertTrue(offersPagesOnScreen(lenovoUpright))
        assertTrue(offersPagesOnScreen(lenovoSideways))
    }

    @Test
    fun aLargePhoneOnItsSideIsNotOfferedTheSetting() {
        assertFalse(offersPagesOnScreen(DpSize(932.dp, 430.dp))) // iPhone Pro Max sideways
        assertFalse(offersPagesOnScreen(DpSize(960.dp, 599.dp)))
        assertTrue(offersPagesOnScreen(DpSize(960.dp, 600.dp)))
        assertEquals(1, reflowPagesOnScreen(asked = null, window = DpSize(932.dp, 430.dp)))
        assertEquals(1, reflowPagesOnScreen(asked = 2, window = DpSize(932.dp, 430.dp)))
    }

    @Test
    fun autoShowsTwoPagesOnAWideWindowAndOneOnANarrowOne() {
        assertEquals(2, reflowPagesOnScreen(asked = null, window = lenovoUpright))
        assertEquals(2, reflowPagesOnScreen(asked = null, window = lenovoSideways))
        assertEquals(1, reflowPagesOnScreen(asked = null, window = DpSize(899.dp, 1200.dp)))
        assertEquals(1, reflowPagesOnScreen(asked = null, window = phoneUpright))
    }

    @Test
    fun oneAndTwoForceTheCountWhereTheSettingIsOffered() {
        assertEquals(1, reflowPagesOnScreen(asked = 1, window = lenovoSideways))
        assertEquals(1, reflowPagesOnScreen(asked = 1, window = lenovoUpright))
        assertEquals(2, reflowPagesOnScreen(asked = 2, window = lenovoUpright))
    }

    @Test
    fun aSyncedTwoShowsOnePageOnAPhoneThatDoesNotOfferTheSetting() {
        assertEquals(1, reflowPagesOnScreen(asked = 2, window = phoneUpright))
        assertEquals(1, reflowPagesOnScreen(asked = 2, window = DpSize(899.dp, 1200.dp)))
    }

    @Test
    fun anUnknownCountIsTakenForAuto() {
        assertEquals(2, reflowPagesOnScreen(asked = 3, window = lenovoSideways))
        assertEquals(1, reflowPagesOnScreen(asked = 0, window = phoneUpright))
    }

    @Test
    fun aFixedLayoutBookOnATabletSidewaysShowsTwoPages() {
        assertEquals(2, fixedPagesOnScreen(asked = null, window = lenovoSideways, spread = null))
        assertEquals(2, fixedPagesOnScreen(asked = 2, window = DpSize(800.dp, 600.dp), spread = "landscape"))
    }

    @Test
    fun aFixedLayoutBookOnAPhoneSidewaysShowsOnePage() {
        assertEquals(1, fixedPagesOnScreen(asked = null, window = DpSize(914.dp, 411.dp), spread = null))
        assertEquals(1, fixedPagesOnScreen(asked = 2, window = DpSize(932.dp, 430.dp), spread = "both"))
        assertEquals(1, fixedPagesOnScreen(asked = null, window = DpSize(960.dp, 599.dp), spread = null))
    }

    @Test
    fun aFixedLayoutBookUprightOrAskingForNoSpreadsShowsOnePage() {
        assertEquals(1, fixedPagesOnScreen(asked = null, window = lenovoUpright, spread = null))
        assertEquals(1, fixedPagesOnScreen(asked = null, window = lenovoSideways, spread = "none"))
        assertEquals(1, fixedPagesOnScreen(asked = null, window = lenovoSideways, spread = " None "))
        for (spread in listOf(null, "auto", "landscape", "both", "portrait", "")) {
            assertEquals(2, fixedPagesOnScreen(asked = null, window = lenovoSideways, spread = spread), "$spread")
        }
    }

    @Test
    fun onePageOnScreenIsKeptForAFixedLayoutBookWhereTheSettingIsOffered() {
        assertEquals(1, fixedPagesOnScreen(asked = 1, window = lenovoSideways, spread = null))
        // A tablet too narrow to offer the setting cannot change a choice synced from a wider screen.
        assertEquals(2, fixedPagesOnScreen(asked = 1, window = DpSize(800.dp, 600.dp), spread = null))
    }

    @Test
    fun aComicFitsTwoPagesOnlyOnATabletSideways() {
        assertTrue(fitsTwoFixedPages(DpSize(1280.dp, 720.dp)))
        assertFalse(fitsTwoFixedPages(DpSize(914.dp, 411.dp)))
        assertFalse(fitsTwoFixedPages(DpSize(720.dp, 1280.dp)))
    }
}
