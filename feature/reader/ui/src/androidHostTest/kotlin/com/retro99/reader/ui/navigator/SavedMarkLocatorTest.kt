package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.reader.saved.MarkSelectors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** QA-BUG-0171: a saved mark's locator names the element holding it, so Readium finds the right copy of a repeated paragraph. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SavedMarkLocatorTest {
    private val mark = PageMark(
        id = "h1", href = "OEBPS/ch1.xhtml", quote = "twice", before = "The refrain, ", after = ".", progression = 0.71, tappable = true,
    )

    @Test
    fun `a mark the page located carries the path of its element`() {
        val locator = mark.copy(cssSelector = "body > section > p:nth-child(150)").toLocator()!!
        assertEquals("body > section > p:nth-child(150)", locator.locations.otherLocations["cssSelector"])
        assertEquals("twice", locator.text.highlight)
        assertEquals(0.71, locator.locations.progression)
    }

    @Test
    fun `a mark not yet located is searched by its text alone as before`() {
        val locator = mark.toLocator()!!
        assertNull(locator.locations.otherLocations["cssSelector"])
        assertEquals("The refrain, ", locator.text.before)
    }

    @Test
    fun `a mark whose chapter changed is searched by its text alone again`() {
        val selectors = MarkSelectors()
        selectors.remeasure(listOf(mark), mapOf(mark.id to "body > section > p:nth-child(150)"))
        assertEquals("body > section > p:nth-child(150)", selectors.apply(listOf(mark)).single().toLocator()!!.locations.otherLocations["cssSelector"])

        selectors.remeasure(listOf(mark), emptyMap()) // the page no longer finds the quote where it was

        val locator = selectors.apply(listOf(mark)).single().toLocator()!!
        assertNull(locator.locations.otherLocations["cssSelector"])
        assertEquals("twice", locator.text.highlight)
    }
}
