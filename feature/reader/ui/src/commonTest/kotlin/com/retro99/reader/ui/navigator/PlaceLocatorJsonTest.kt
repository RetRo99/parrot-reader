package com.retro99.reader.ui.navigator

import com.retro99.server.api.TextAnchor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0165 on iPhone: the place sent back after a reflow kept its words but not its element. */
class PlaceLocatorJsonTest {
    private val anchor = TextAnchor.of(before = "peeped into the", after = (1..20).joinToString(" ") { "w$it" })!!

    @Test
    fun `the element the page starts in goes with the words`() {
        val json = placeLocatorJson("OEBPS/c1.xhtml", "application/xhtml+xml", 0.65, ":root > :nth-child(2) > :nth-child(94)", anchor)
        assertTrue("\"cssSelector\":\":root > :nth-child(2) > :nth-child(94)\"" in json, json)
        assertTrue("\"before\":\"peeped into the\"" in json, json)
    }

    @Test
    fun `without an element the locator has none`() {
        assertFalse("cssSelector" in placeLocatorJson("c1.xhtml", "application/xhtml+xml", null, null, anchor))
    }

    @Test
    fun `the place keeps twelve words`() {
        val json = placeLocatorJson("c1.xhtml", "application/xhtml+xml", 0.5, null, anchor)
        assertEquals(true, "\"highlight\":\"${(1..12).joinToString(" ") { "w$it" }}\"" in json, json)
    }
}
