package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.LocalizedString
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.Metadata
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * QA-BUG-0689 on the Samsung S24 (2026-11-18): with Reader settings open the book view is gone, the controller has no
 * publication and reported an empty reading order, so a chapter that ended was not handed on ("handover.begin order=0").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReadingOrderAfterViewTest {

    private val book = Publication(
        Manifest(
            metadata = Metadata(localizedTitle = LocalizedString("A book")),
            readingOrder = listOf(Link(href = Url("ch1.xhtml")!!), Link(href = Url("ch2.xhtml")!!)),
        ),
    )

    @Test
    fun `a shown book gives its own reading order`() {
        assertEquals(listOf("ch1.xhtml", "ch2.xhtml"), book.readingOrderOr(emptyList()))
    }

    @Test
    fun `no book on screen gives the order the last one had`() {
        assertEquals(listOf("ch1.xhtml", "ch2.xhtml"), (null as Publication?).readingOrderOr(listOf("ch1.xhtml", "ch2.xhtml")))
    }
}
