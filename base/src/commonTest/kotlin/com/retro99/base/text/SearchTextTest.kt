package com.retro99.base.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SearchTextTest {
    @Test
    fun `folding drops case and accents one char for one`() {
        assertEquals("zoe stefanescu tara", "Zoë Ștefănescu Țara".foldForSearch())
        assertEquals("Æsop Straße".length, "Æsop Straße".foldForSearch().length)
        assertEquals("asop strase", "Æsop Straße".foldForSearch())
        assertEquals("hhjklllln w", "ĥħĵķĺļľŀŉ ŵ".foldForSearch())
    }

    @Test
    fun `a query matches without its outer spaces and accents`() {
        assertTrue("Zoë and the Sea".containsSearch("zoe "))
        assertTrue("Zoe".containsSearch("Zoë"))
        assertTrue("J. R. R. Tolkien".containsSearch(" Tolkien  "))
        assertFalse("Tolkien".containsSearch("Tolkien x"))
        assertFalse(null.containsSearch("a"))
    }

    @Test
    fun `a folded match sits at the same place in the original`() {
        val title = "Ma Zoë Straße"
        val at = title.foldForSearch().indexOf("zoe")
        assertEquals("Zoë", title.substring(at, at + 3))
        val street = title.foldForSearch().indexOf("stras")
        assertEquals("Straß", title.substring(street, street + 5))
    }

    @Test
    fun `whitespace runs become one space`() {
        assertEquals("a b c", "  a \n\tb   c ".collapseWhitespace())
    }
}
