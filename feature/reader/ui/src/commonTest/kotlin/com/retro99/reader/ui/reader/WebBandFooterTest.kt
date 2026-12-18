package com.retro99.reader.ui.reader

import com.retro99.reader.domain.model.ProgressBarPosition
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// The web's bottom band holds the progress bar when it is set to the bottom and not Never; On tap
// then shows it with the controls, so a mouse move that brings them up brings it up too.
class WebBandFooterTest {
    private fun settings(show: Boolean?, position: ProgressBarPosition) =
        ReaderSettingsUiModel(showProgressBar = show, progressBarPosition = position)

    @Test
    fun alwaysAtTheBottomIsInTheBand() = assertTrue(webBandFooter(settings(true, ProgressBarPosition.BOTTOM)))

    @Test
    fun onTapAtTheBottomIsInTheBand() = assertTrue(webBandFooter(settings(null, ProgressBarPosition.BOTTOM)))

    @Test
    fun neverIsNotInTheBand() = assertFalse(webBandFooter(settings(false, ProgressBarPosition.BOTTOM)))

    @Test
    fun atTheTopIsNotInTheBand() {
        assertFalse(webBandFooter(settings(true, ProgressBarPosition.TOP)))
        assertFalse(webBandFooter(settings(null, ProgressBarPosition.TOP)))
    }
}

// The web band's strip keeps the controls' centred column: Always as on main (the band passed true),
// and On tap also while it slides out (the controls are already hidden by then).
class WebBandStripCapTest {
    private fun bandCapped(show: Boolean?, controlsVisible: Boolean): Boolean {
        val settings = ReaderSettingsUiModel(showProgressBar = show, progressBarPosition = ProgressBarPosition.BOTTOM)
        return stripCapped(settings, webBandControlsVisible(settings, controlsVisible))
    }

    @Test
    fun alwaysKeepsTheColumnWithTheControlsUp() = assertTrue(bandCapped(true, controlsVisible = true))

    @Test
    fun alwaysKeepsTheColumnWithTheControlsHidden() = assertTrue(bandCapped(true, controlsVisible = false))

    @Test
    fun onTapKeepsTheColumnWithTheControlsUp() = assertTrue(bandCapped(null, controlsVisible = true))

    @Test
    fun onTapKeepsTheColumnWhileItSlidesOut() = assertTrue(bandCapped(null, controlsVisible = false))

    // The other call sites (Android, iPhone, the strip-alone screenshot) are unchanged.
    @Test
    fun alwaysAloneOutsideTheBandSpansTheWindow() =
        assertFalse(stripCapped(ReaderSettingsUiModel(showProgressBar = true), areControlsVisible = false))
}
