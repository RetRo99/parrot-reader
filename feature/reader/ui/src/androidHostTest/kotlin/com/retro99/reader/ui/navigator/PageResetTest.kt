package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0106: only a page that really changed makes the next Play start again. */
class PageResetTest {

    @Test
    fun `the same page reported again while paused keeps Play a resume`() {
        assertFalse(resetsStart(PageChange.Same))
    }

    @Test
    fun `a turned page makes Play start from it`() {
        assertTrue(resetsStart(PageChange.Hand))
        assertTrue(resetsStart(PageChange.Own))
    }
}
