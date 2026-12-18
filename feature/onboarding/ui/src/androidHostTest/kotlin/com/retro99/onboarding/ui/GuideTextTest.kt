package com.retro99.onboarding.ui

import com.retro99.translations.StringRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import resources.translations.guide_pl_follow
import resources.translations.guide_rd_zones
import resources.translations.guide_rd_zones_screen_reader
import resources.translations.guide_rd_zones_web

/** Screen readers: the tap-zones hint says how a screen reader turns pages instead; other tips read the same. */
class GuideTextTest {
    @Test
    fun theTapZonesHintHasASpokenEquivalentWhenAScreenReaderIsOn() {
        assertEquals(StringRes.guide_rd_zones_screen_reader, guideTextRes("rd-zones", web = false, screenReader = true))
        assertEquals(StringRes.guide_rd_zones_screen_reader, guideTextRes("rd-zones", web = true, screenReader = true))
        assertEquals(StringRes.guide_rd_zones, guideTextRes("rd-zones", web = false))
        assertEquals(StringRes.guide_rd_zones_web, guideTextRes("rd-zones", web = true))
    }

    @Test
    fun otherTipsReadTheSameWithAScreenReader() {
        GuideRegistryIds.filter { it != "rd-zones" }.forEach {
            assertEquals(it, guideTextRes(it, web = false, screenReader = false), guideTextRes(it, web = false, screenReader = true))
        }
        assertNotEquals(StringRes.guide_pl_follow, guideTextRes("rd-zones", web = false, screenReader = true))
    }

    private val GuideRegistryIds get() = com.retro99.onboarding.domain.guide.GuideRegistry.ids
}
