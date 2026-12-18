package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.ReaderThemeUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShownPlaceTest {

    @Test
    fun aPageShownReplacesThePlace() {
        val place = ShownPlace<String>()
        place.shown("ch1", "Yours etc")
        assertEquals("Well my dear", place.shown("ch1", "Well my dear"))
        assertEquals("Well my dear", place.place)
    }

    @Test
    fun aHeldPlaceSurvivesThePagesAReflowLandsOn() {
        val place = ShownPlace<String>()
        place.shown("ch1", "Yours etc")
        place.hold()
        assertEquals("Yours etc", place.shown("ch1", "contrivance Breakfast"))
        assertEquals("Yours etc", place.shown("ch1", "She did at last extort"))
        assertEquals("Yours etc", place.place)
    }

    @Test
    fun theReadersOwnMoveReleasesTheHold() {
        val place = ShownPlace<String>()
        place.shown("ch1", "Yours etc")
        place.hold()
        place.release()
        assertEquals("next page", place.shown("ch1", "next page"))
    }

    @Test
    fun anotherChapterReleasesTheHold() {
        val place = ShownPlace<String>()
        place.shown("ch1", "Yours etc")
        place.hold()
        assertEquals("Chapter VIII", place.shown("ch2", "Chapter VIII"))
        assertEquals("next", place.shown("ch2", "next"))
    }

    @Test
    fun aJumpForgetsThePlace() {
        val place = ShownPlace<String>()
        place.shown("ch1", "Yours etc")
        place.hold()
        place.forget()
        assertNull(place.place)
        assertEquals("landed", place.shown("ch1", "landed"))
    }

    @Test
    fun holdingNothingHoldsNothing() {
        val place = ShownPlace<String>()
        place.hold()
        assertEquals("first", place.shown("ch1", "first"))
        assertEquals("second", place.shown("ch1", "second"))
    }

    @Test
    fun textSizeFontLineHeightAndMarginsReflow() {
        val old = ReaderSettingsUiModel()
        assertTrue(old.copy(fontSize = 1.15).reflowsFrom(old))
        assertTrue(old.copy(fontFamily = "serif").reflowsFrom(old))
        assertTrue(old.copy(lineHeight = 1.8f).reflowsFrom(old))
        assertTrue(old.copy(marginHorizontal = 32).reflowsFrom(old))
        assertTrue(old.copy(fontWeight = 1.3).reflowsFrom(old))
    }

    @Test
    fun themeAndColoursDoNotReflow() {
        val old = ReaderSettingsUiModel()
        assertFalse(old.copy(theme = ReaderThemeUi.entries.last()).reflowsFrom(old))
        assertFalse(old.copy(highlightColor = 0x123456).reflowsFrom(old))
        assertFalse(old.reflowsFrom(old))
    }
}
