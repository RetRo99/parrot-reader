package com.retro99.g2p

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CmudictTest {
    @Test
    fun `the fallback keeps the first convertible pronunciation for uncovered words`() {
        val dictionary = """
            already K AE1 T
            cat UNKNOWN
            cat K AE1 T # The first valid pronunciation.
            cat K IH1 T
            cat(2) K AH1 T
            spacing K  AE1 T
            empty
            empty K AE1 T
        """.trimIndent()

        val us = Cmudict(dictionary, british = false) { it == "already" }
        val gb = Cmudict(dictionary, british = true) { it == "already" }
        assertEquals("kˈæt", us["cat"])
        assertEquals("kˈat", gb["cat"])
        assertNull(us["already"])
        assertNull(us["cat(2)"])
        assertNull(us["spacing"])
        assertEquals("", us["empty"])
    }
}
