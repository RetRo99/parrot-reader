package com.retro99.books.ui.positions

import com.retro99.books.ui.components.localPositionSource
import com.retro99.base.formatClockTime
import com.retro99.books.ui.components.displayPercentOf
import com.retro99.reader.domain.model.PositionDomainModel
import kotlin.test.Test
import kotlin.test.assertEquals

class PositionPresentationTest {
    @Test fun `quote is the sentence crossing the anchor without surrounding markers`() {
        assertEquals("It was not mine to open, he said at last.", positionSentence(
            "Earlier words. It was not mine", " to open, he said at last. Another sentence."))
    }
    @Test fun `audio clock retains seconds and book hours`() {
        assertEquals("4:12:08", formatClockTime(15_128_000))
    }
    @Test fun `audio clock under an hour reads like every other clock in the app`() {
        assertEquals("3:05", formatClockTime(185_000))
        assertEquals("0:00", formatClockTime(-1))
    }
    @Test fun `a cloud-pulled local position is not called this phone`() {
        val place = PositionDomainModel("book", "server", null, null, null, "chapter.xhtml",
            "application/xhtml+xml", "Chapter 8", null, null, 7, .2, 12, null, .62, null)
        assertEquals("This phone", localPositionSource(place, "This phone", "Parrot Cloud"))
        val pulled = place.copy(origin = com.retro99.server.api.PositionOrigin.Remote)
        assertEquals("Parrot Cloud", localPositionSource(pulled, "This phone", "Parrot Cloud"))
        assertEquals("Pixel 8", localPositionSource(pulled.copy(deviceName = "Pixel 8"), "This phone", "Parrot Cloud"))
    }
    @Test fun `card percent floors like the library - so 71 point 6 reads 71`() {
        val place = PositionDomainModel("book", "server", null, null, null, "chapter.xhtml",
            "application/xhtml+xml", "Chapter 8", null, null, 7, .2, 12, null, .62, null)
        assertEquals(71, displayPercentOf(place.copy(totalProgression = 0.716)))
    }
    @Test fun `card percent at the last story page of a Gutenberg book reads 100`() {
        val place = PositionDomainModel("book", "server", null, null, null, "chapter.xhtml",
            "application/xhtml+xml", "Chapter 8", null, null, 7, .2, 12, null, 2_207.0 / 5_115, null)
        val magi = com.retro99.books.domain.BookLength(words = 5_115, backMatterWords = 2_908)
        assertEquals(100, displayPercentOf(place, magi))
        assertEquals(43, displayPercentOf(place))
    }
}
