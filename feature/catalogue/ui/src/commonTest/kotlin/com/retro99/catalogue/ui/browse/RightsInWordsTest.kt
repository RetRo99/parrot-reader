package com.retro99.catalogue.ui.browse

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** QA-BUG-2277: a rights line reads as words, never as a web address. */
class RightsInWordsTest {
    @Test
    fun `a Creative Commons address becomes its name and version`() {
        assertEquals("Creative Commons Attribution-ShareAlike 3.0", rightsInWords("http://creativecommons.org/licenses/by-sa/3.0"))
        assertEquals("Creative Commons Attribution-NonCommercial-NoDerivs 4.0", rightsInWords("https://creativecommons.org/licenses/by-nc-nd/4.0/"))
    }

    @Test
    fun `the public domain addresses become words`() {
        assertEquals("CC0 public domain dedication", rightsInWords("https://creativecommons.org/publicdomain/zero/1.0/"))
        assertEquals("Public domain", rightsInWords("https://creativecommons.org/publicdomain/mark/1.0/"))
    }

    @Test
    fun `a web address with no name reads as the publisher's terms`() {
        assertEquals("See the publisher's terms", rightsInWords("https://example.org/terms"))
        assertEquals("See the publisher's terms", rightsInWords("http://rightsstatements.org/vocab/InC/1.0/"))
        assertEquals("See the publisher's terms", rightsInWords("https://creativecommons.org/licenses/unknown-kind/2.0/"))
    }

    @Test
    fun `text the catalogue wrote in words is kept`() {
        assertEquals("Public domain in the USA", rightsInWords("  Public domain in the USA "))
        assertNull(rightsInWords("   "))
        assertNull(rightsInWords(null))
    }
}
