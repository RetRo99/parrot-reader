package com.retro99.dictionary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Check for updates" has a state for every outcome, so the screen can answer the tap. */
class DictionaryCheckStateTest {
    private val start = DictionaryPackState(installed = true, bundled = true, error = "old", upToDate = true)

    @Test
    fun checkingClearsTheLastAnswer() {
        val s = start.checking()
        assertTrue(s.checking)
        assertFalse(s.upToDate)
        assertEquals(null, s.error)
    }

    @Test
    fun aCurrentDictionaryIsUpToDate() {
        val s = start.checking().checked(updateAvailable = false, updateSizeBytes = 5)
        assertFalse(s.checking)
        assertTrue(s.upToDate)
        assertFalse(s.updateAvailable)
    }

    @Test
    fun aNewerDictionaryOffersTheUpdate() {
        val s = start.checking().checked(updateAvailable = true, updateSizeBytes = 7)
        assertFalse(s.checking)
        assertFalse(s.upToDate)
        assertTrue(s.updateAvailable)
        assertEquals(7, s.updateSizeBytes)
    }

    @Test
    fun aFailedCheckKeepsTheReason() {
        val s = start.checking().checkFailed(UPDATE_CHECK_FAILED)
        assertFalse(s.checking)
        assertFalse(s.upToDate)
        assertEquals(UPDATE_CHECK_FAILED, s.error)
    }

    @Test
    fun aResultThatArrivesAfterLeavingThePageIsNotShownAsUpToDate() {
        val s = start.checking().checked(updateAvailable = false, updateSizeBytes = 5, pageOpen = false)
        assertFalse(s.checking)
        assertFalse(s.upToDate)
    }
}
