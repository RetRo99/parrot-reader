package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals

/** The iPhone's land (go to a place, again once it has settled) drops what it searches by only when the page was loaded and the search failed there. */
class LandNextTest {
    @Test
    fun `a chapter that is slow to load keeps its selector and its id`() {
        assertEquals(LandNext.KEEP, landNext(resourceShown = false, goSucceeded = false, hasSelector = true, hasId = true, idPresent = null))
        assertEquals(LandNext.KEEP, landNext(resourceShown = false, goSucceeded = false, hasSelector = true, hasId = false, idPresent = null))
    }

    @Test
    fun `an id the loaded chapter does not have goes to the chapter start`() {
        assertEquals(LandNext.CHAPTER_START, landNext(resourceShown = true, goSucceeded = true, hasSelector = false, hasId = true, idPresent = false))
        assertEquals(LandNext.CHAPTER_START, landNext(resourceShown = true, goSucceeded = false, hasSelector = true, hasId = true, idPresent = false))
    }

    @Test
    fun `an id the chapter has is kept`() {
        assertEquals(LandNext.KEEP, landNext(resourceShown = true, goSucceeded = true, hasSelector = false, hasId = true, idPresent = true))
    }

    @Test
    fun `a selector the search did not find in the loaded chapter is dropped`() {
        assertEquals(LandNext.DROP_SELECTOR, landNext(resourceShown = true, goSucceeded = false, hasSelector = true, hasId = false, idPresent = null))
    }

    @Test
    fun `a search that landed keeps its selector`() {
        assertEquals(LandNext.KEEP, landNext(resourceShown = true, goSucceeded = true, hasSelector = true, hasId = false, idPresent = null))
    }

    @Test
    fun `a failed go without a selector is left to try again`() {
        assertEquals(LandNext.KEEP, landNext(resourceShown = true, goSucceeded = false, hasSelector = false, hasId = false, idPresent = null))
    }

    @Test
    fun `a link whose go never succeeded ends at the chapter start`() {
        assertEquals(LandNext.CHAPTER_START, landAfterRetries(hasId = true))
    }

    @Test
    fun `a place without an id that never landed is left where it is`() {
        assertEquals(LandNext.KEEP, landAfterRetries(hasId = false))
    }
}
