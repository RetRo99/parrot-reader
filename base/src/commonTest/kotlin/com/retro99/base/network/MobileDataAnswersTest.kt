package com.retro99.base.network

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0343: "Download now" on mobile data is remembered per kind of download. */
class MobileDataAnswersTest {

    @Test
    fun `nothing is accepted before an answer`() {
        assertFalse(MobileDataAnswers().isAccepted("ebook"))
    }

    @Test
    fun `an accepted kind stays accepted`() {
        val answers = MobileDataAnswers().apply { accept("ebook") }
        assertTrue(answers.isAccepted("ebook"))
        assertTrue(answers.isAccepted("ebook"))
    }

    @Test
    fun `another kind still asks`() {
        val answers = MobileDataAnswers().apply { accept("ebook") }
        assertFalse(answers.isAccepted("audiobook"))
    }
}
