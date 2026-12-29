package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.PositionUiModel
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderOpeningLocatorTest {
    private val saved = PositionUiModel(
        href = "OEBPS/s0007.xhtml", type = "application/xhtml+xml", title = null, createdAt = null,
        progression = 0.0, position = null, totalProgression = null, chapterIndex = null, totalChapters = null,
    )

    @Test
    fun `a chapter opening matches the loaded spine resource and retains its exact anchor`() {
        val locator = saved.copy(href = "OEBPS/s0007.xhtml#filepos112821").toAndroidLocator()!!
        assertEquals(Url(saved.href), locator.href)
        assertEquals(listOf("filepos112821"), locator.locations.fragments)
    }

    @Test
    fun `a saved place without an anchor keeps its progression and selector`() {
        val locator = saved.copy(progression = 0.6, cssSelector = "#p3").toAndroidLocator(atElement = true)!!
        assertEquals(Url(saved.href), locator.href)
        assertEquals(emptyList(), locator.locations.fragments)
        assertEquals(0.6, locator.locations.progression)
        assertEquals("#p3", locator.locations.otherLocations["cssSelector"])
        assertEquals("", locator.text.highlight)
    }

    @Test
    fun `a place with no media type still opens at its chapter`() {
        // An Audiobookshelf CFI place has a chapter but no media type; without a locator the reader opened on the cover.
        val locator = saved.copy(type = "", progression = null, totalProgression = 0.5).toAndroidLocator()
        assertEquals(Url(saved.href), locator!!.href)
        assertEquals(0.5, locator.locations.totalProgression)
    }
}
