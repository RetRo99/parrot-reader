package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PronunciationWordTest {
    @Test
    fun `a selected word loses the punctuation round it and a closing possessive`() {
        assertEquals("Hermione", pronunciationWordOf("Hermione"))
        assertEquals("Hermione", pronunciationWordOf("  “Hermione,” "))
        assertEquals("Hermione", pronunciationWordOf("Hermione's"))
        assertEquals("Hermione", pronunciationWordOf("Hermione’s"))
    }

    @Test
    fun `a short name of up to three words is offered`() {
        assertEquals("Mr. Darcy", pronunciationWordOf("Mr. Darcy"))
        assertEquals("Fitzwilliam Darcy Esq", pronunciationWordOf("Fitzwilliam\n Darcy   Esq"))
    }

    @Test
    fun `a long selection or one without a letter is not offered`() {
        assertNull(pronunciationWordOf("Lady Catherine de Bourgh"))
        assertNull(pronunciationWordOf("It was a truth universally acknowledged"))
        assertNull(pronunciationWordOf("1813"))
        assertNull(pronunciationWordOf("..."))
        assertNull(pronunciationWordOf(""))
    }
}
