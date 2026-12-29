package com.retro99.reader.ui.navigator

import com.retro99.server.api.TextAnchor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.LocalizedString
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.Metadata
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** QA-BUG-0165: the place kept across a reflow must say which element the page starts in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReflowPlaceTest {
    private val locator = Locator(href = Url("c1.xhtml")!!, mediaType = MediaType.XHTML)
    private val anchor = TextAnchor.of(before = "bank, and of", after = "book her sister was reading, but it had no pictures or conversations in it")!!

    @Test
    fun `a capture from an intermediate page is not current after a jump lands`() {
        val intermediate = locator.copy(locations = Locator.Locations(progression = 0.0))
        val landed = locator.copy(locations = Locator.Locations(progression = 0.291666))
        assertFalse(currentCapture(intermediate, landed))
        assertTrue(currentCapture(landed, landed))
        assertTrue(currentCapture(reflowPlaceLocator(landed, anchor, "p"), landed))
    }

    @Test
    fun `a control tap keeps the reflow anchor only while the reader remains on that page`() {
        val beforeReflow = locator.copy(locations = Locator.Locations(progression = 0.2241))
        val afterReflow = locator.copy(locations = Locator.Locations(progression = 0.2265))
        val nextPage = locator.copy(locations = Locator.Locations(progression = 0.25))
        assertTrue(canRestorePlace(beforeReflow, afterReflow, held = false, releasedAt = afterReflow))
        assertFalse(canRestorePlace(beforeReflow, nextPage, held = false, releasedAt = afterReflow))
        assertFalse(canRestorePlace(beforeReflow, afterReflow, held = false, releasedAt = null))
        assertTrue(canRestorePlace(beforeReflow, afterReflow, held = true, releasedAt = null))
        assertEquals(afterReflow, touchPage(afterReflow, afterReflow, moved = false))
        assertNull(touchPage(afterReflow, nextPage, moved = false))
        assertNull(touchPage(afterReflow, afterReflow, moved = true))
        assertNull(touchPage(null, afterReflow, moved = false))
    }

    @Test
    fun `the place names the element the page starts in so repeated text finds the right copy`() {
        val place = reflowPlaceLocator(locator, anchor, "body > section > p:nth-child(94)")
        assertEquals("body > section > p:nth-child(94)", place.locations.otherLocations["cssSelector"])
    }

    @Test
    fun `the place keeps the words first on the page`() {
        val place = reflowPlaceLocator(locator, anchor, null)
        assertEquals("bank, and of", place.text.before)
        assertEquals("book her sister was reading, but it had no pictures or conversations", place.text.highlight) // the first 12 words
        assertNull(place.locations.otherLocations["cssSelector"])
    }

    /** QA-BUG-2499: a reader covered by the details page reflowed; the saved page must stay the held place's. */
    private val kept = reflowPlaceLocator(locator.copy(locations = Locator.Locations(progression = 0.7692)), anchor, null)

    @Test
    fun `a held place keeps its own progression when the reflowed page reports an earlier one`() {
        assertEquals(0.7692, savedProgression(rawProgression = 0.7333, kept = kept, isHeld = true))
    }

    @Test
    fun `a place released by a page turn is not saved over the page the reader turned to`() {
        assertEquals(0.8, savedProgression(rawProgression = 0.8, kept = kept, isHeld = false))
    }

    @Test
    fun `reading into a single chapter advances book progress within the first position`() {
        val book = book(Layout.REFLOWABLE, "c1.xhtml")

        assertEquals(1.0 / 6, book.bookProgressFor("c1.xhtml", 1.0 / 6, reportedTotal = 0.0))
        assertEquals(0.7692, book.bookProgressFor("c1.xhtml", savedProgression(0.7333, kept, isHeld = true), reportedTotal = 0.0))
    }

    @Test
    fun `another resource fixed layout or absent chapter progression uses the reported total`() {
        val single = book(null, "c1.xhtml")
        val multi = book(Layout.REFLOWABLE, "c1.xhtml", "c2.xhtml")
        val fixed = book(Layout.FIXED, "c1.xhtml")

        assertEquals(0.3, single.bookProgressFor("appendix.xhtml", 0.7, 0.3))
        assertEquals(0.3, single.bookProgressFor("c1.xhtml", null, 0.3))
        assertEquals(0.3, multi.bookProgressFor("c1.xhtml", 0.7, 0.3))
        assertEquals(0.3, fixed.bookProgressFor("c1.xhtml", 0.7, 0.3))
    }

    private fun book(layout: Layout?, vararg files: String) = Publication(
        Manifest(
            metadata = Metadata(localizedTitle = LocalizedString("A test book"), layout = layout),
            readingOrder = files.map { Link(href = checkNotNull(Url(it))) },
        ),
    )

    @Test
    fun `without a kept place the reported progression is saved`() {
        assertEquals(0.7333, savedProgression(rawProgression = 0.7333, kept = null, isHeld = true))
    }
}
