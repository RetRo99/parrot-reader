package com.retro99.reader.ui.recap

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0239: "Show it when I open a book" stays off-limits while recaps are off. */
class RecapPresentationEnabledTest {
    @Test
    fun `the choice is disabled while recaps are off`() {
        assertFalse(recapPresentationEnabled(consent = false, saving = false))
    }

    @Test
    fun `the choice works once recaps are on and nothing is saving`() {
        assertTrue(recapPresentationEnabled(consent = true, saving = false))
        assertFalse(recapPresentationEnabled(consent = true, saving = true))
    }
}
