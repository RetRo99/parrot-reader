package com.retro99.saved.ui.library

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** QA-BUG-0115 (check 32): the web's wide Saved page title sits on the site column, 24 in and centred at y 110. */
class SavedTitleInsetsTest {
    @Test
    fun `the wide web page title is 17 below the header and 24 in from the site column`() {
        assertEquals(SavedTitleInsets(top = 17.dp, horizontal = 24.dp), savedTitleInsets(pageTitle = true))
    }

    @Test
    fun `any other Saved title keeps the plain top bar insets`() {
        assertEquals(SavedTitleInsets(top = 0.dp, horizontal = 20.dp), savedTitleInsets(pageTitle = false))
    }

    // pageTitle needs wideNotesLayout, which only the web defines: Android never gets the page-title insets.
    @Test
    fun `Android has no wide notes layout so its Saved title never takes the page title insets`() {
        assertNull(wideNotesLayout)
    }
}
