package com.retro99.reader.ui.navigator

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import kotlin.test.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.readium.r2.navigator.epub.css.RsProperties
import org.readium.r2.navigator.preferences.ColumnCount
import org.readium.r2.navigator.preferences.Spread
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.LocalizedString
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.Metadata
import org.readium.r2.shared.publication.Publication

/** What Readium is given for spreads: fixed-layout books by the two-page rule, reflowable books nothing new. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FixedLayoutSpreadPreferencesTest {

    private fun book(layout: Layout?, spread: String? = null) = Publication(
        Manifest(
            metadata = Metadata(
                localizedTitle = LocalizedString("A book"),
                layout = layout,
                otherMetadata = spread?.let { mapOf("http://www.idpf.org/vocab/rendition/#spread" to it) }.orEmpty(),
            ),
        ),
    )

    private val settings = ReaderSettingsUiModel()
    private val sideways = DpSize(1440.dp, 900.dp)
    private val upright = DpSize(900.dp, 1440.dp)
    private val phone = DpSize(411.dp, 914.dp)

    @Test
    fun `a fixed-layout book on a wide landscape window gets two pages`() {
        val spread = book(Layout.FIXED).fixedLayoutSpread(null, sideways)
        assertEquals(Spread.ALWAYS, spread)
        assertEquals(Spread.ALWAYS, settings.toEpubPreferences(spread).spread)
        assertEquals(Spread.ALWAYS, book(Layout.FIXED, "landscape").fixedLayoutSpread(null, DpSize(800.dp, 600.dp)))
    }

    @Test
    fun `a fixed-layout book upright or on a phone sideways or asking for no spreads gets one page`() {
        assertEquals(Spread.NEVER, book(Layout.FIXED).fixedLayoutSpread(null, upright))
        assertEquals(Spread.NEVER, book(Layout.FIXED).fixedLayoutSpread(null, DpSize(914.dp, 411.dp)))
        assertEquals(Spread.NEVER, book(Layout.FIXED, "none").fixedLayoutSpread(null, sideways))
        assertEquals(Spread.NEVER, book(Layout.FIXED).fixedLayoutSpread(1, sideways))
    }

    @Test
    fun `a reflowable book gets the preferences it got before`() {
        for (layout in listOf(Layout.REFLOWABLE, null)) {
            val spread = book(layout).fixedLayoutSpread(null, sideways)
            assertNull(spread)
            assertEquals(settings.toEpubPreferences(), settings.toEpubPreferences(spread))
            assertNull(settings.toEpubPreferences(spread).spread)
        }
    }

    @Test
    fun `a reflowable book on a wide window gets two columns on Auto and the count asked for`() {
        val book = book(Layout.REFLOWABLE)
        assertEquals(ColumnCount.TWO, book.reflowColumns(asked = null, window = sideways))
        assertEquals(ColumnCount.TWO, book.reflowColumns(asked = 2, window = upright))
        assertEquals(ColumnCount.ONE, book.reflowColumns(asked = 1, window = sideways))
        assertEquals(ColumnCount.TWO, settings.toEpubPreferences(columns = ColumnCount.TWO).columnCount)
        assertEquals(ColumnCount.TWO, book(null).reflowColumns(asked = null, window = sideways))
    }

    @Test
    fun `a reflowable book on a phone gets one column whatever was synced`() {
        assertEquals(ColumnCount.ONE, book(Layout.REFLOWABLE).reflowColumns(asked = 2, window = phone))
        assertEquals(ColumnCount.ONE, book(Layout.REFLOWABLE).reflowColumns(asked = null, window = phone))
    }

    @Test
    fun `a fixed-layout book keeps its spread rule and gets no column count`() {
        assertNull(book(Layout.FIXED).reflowColumns(asked = 2, window = sideways))
        assertNull(settings.toEpubPreferences(Spread.ALWAYS).columnCount)
    }

    @OptIn(ExperimentalReadiumApi::class)
    @Test
    fun `only two columns override Readium CSS so one column keeps its own layout`() {
        val two = readiumCssFor(ColumnCount.TWO).toCssProperties()
        assertEquals("var(--USER__colCount, 1)", two["--RS__colCount"])
        assertEquals("auto", two["--RS__colWidth"])
        assertEquals(RsProperties(), readiumCssFor(ColumnCount.ONE))
        assertEquals(RsProperties(), readiumCssFor(null))
    }
}
