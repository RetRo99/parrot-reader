package com.retro99.reader.ui.reader

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * QA-BUG-2733 and QA-BUG-2730: the band under the page must not change over one listening session, or paged text is cut again
 * and the paused sentence leaves the page. The numbers are the ones the device log showed (footer 78 dp with the return pill,
 * 30 dp without it, the mini player 84 dp).
 */
class JourneyMiniReserveTest {
    private val mini = 84.dp

    /** One reader session: the largest band seen while listening is what [journeyBottomBand] is given as `peak`, as the overlay does. */
    private class Session(private val mini: Dp, private val firstJourney: Boolean = true) {
        private var peak = 0.dp
        private var listenedBefore = false

        fun band(listening: Boolean, sheetOpen: Boolean, footer: Dp, findBarOpen: Boolean = false, player: ListenPlayer? = null): Dp {
            val shown = player ?: listenPlayer(isListening = listening, sheetOpen = sheetOpen, web = false, panelShown = false)
            val band = journeyBottomBand(firstJourney, findBarOpen, listening, listenedBefore, shown, footer, mini, peak)
            if (firstJourney && (listening || listenedBefore) && !findBarOpen) peak = maxOf(peak, band)
            if (listening) listenedBefore = true
            return band
        }
    }

    @Test fun playFromTheOpenSheetTakesTheWholeBandAtOnceAndKeepsIt() {
        val s = Session(mini)
        val sheetOpenedSilent = s.band(listening = false, sheetOpen = true, footer = 78.dp) // the return pill is up
        val play = s.band(listening = true, sheetOpen = true, footer = 30.dp) // Play: the pill is cleared
        val pause = s.band(listening = true, sheetOpen = true, footer = 30.dp)
        val close = s.band(listening = true, sheetOpen = false, footer = 30.dp) // the mini player comes back
        assertEquals(1, listOf(play, pause, close).distinct().size, "the band changed during one listening session: ${listOf(play, pause, close)}")
        assertEquals(114.dp, close)
        assertEquals(78.dp, sheetOpenedSilent, "before Play the footer alone, no band for a reader who never listens")
    }

    @Test fun playThenPauseThenCloseThenOpenAgainKeepsTheBand() {
        val s = Session(mini)
        s.band(listening = false, sheetOpen = true, footer = 30.dp)
        val steps = listOf(
            s.band(listening = true, sheetOpen = true, footer = 30.dp), // Play
            s.band(listening = true, sheetOpen = true, footer = 30.dp), // Pause (still listening: paused)
            s.band(listening = true, sheetOpen = false, footer = 30.dp), // Close
            s.band(listening = true, sheetOpen = true, footer = 30.dp), // open again
            s.band(listening = true, sheetOpen = false, footer = 30.dp), // Close
        )
        assertEquals(1, steps.distinct().size, "the band changed: $steps")
    }

    @Test fun stopDoesNotChangeTheBandEvenWhenTheReturnPillComesBack() {
        val s = Session(mini)
        s.band(listening = false, sheetOpen = true, footer = 78.dp)
        val playing = s.band(listening = true, sheetOpen = false, footer = 30.dp)
        val stopped = s.band(listening = false, sheetOpen = false, footer = 78.dp) // the mini player is gone, the pill is back
        assertEquals(playing, stopped)
        assertEquals(playing, s.band(listening = false, sheetOpen = true, footer = 30.dp), "a sheet opened after Stop")
    }

    @Test fun aSilentSheetPeekDoesNotChangeTheBand() {
        val s = Session(mini)
        val before = s.band(listening = false, sheetOpen = false, footer = 78.dp)
        val open = s.band(listening = false, sheetOpen = true, footer = 78.dp)
        val closed = s.band(listening = false, sheetOpen = false, footer = 78.dp)
        assertEquals(listOf(78.dp, 78.dp, 78.dp), listOf(before, open, closed))
    }

    @Test fun aFooterWithoutAReturnPillTakesNoExtraBandBeforeListening() {
        assertEquals(30.dp, Session(mini).band(listening = false, sheetOpen = false, footer = 30.dp))
    }

    @Test fun theCardAndTheBarKeepTheirOwnSpaceAndReserveNoMiniBand() {
        for (player in listOf(ListenPlayer.CARD, ListenPlayer.BAR)) {
            val s = Session(mini, firstJourney = false)
            assertEquals(0.dp, s.band(listening = true, sheetOpen = false, footer = 0.dp, player = player), "$player")
            assertEquals(0.dp, s.band(listening = true, sheetOpen = true, footer = 0.dp, player = player), "$player with the sheet open")
        }
        // inside the journey too, only the mini player's band is ever reserved
        for (player in listOf(ListenPlayer.CARD, ListenPlayer.BAR)) {
            assertEquals(30.dp, Session(mini).band(listening = true, sheetOpen = false, footer = 30.dp, player = player), "$player")
        }
    }

    @Test fun theMiniPlayersBandIsAsBeforeWhileListeningWithTheSheetClosed() {
        assertEquals(114.dp, Session(mini).band(listening = true, sheetOpen = false, footer = 30.dp))
    }

    @Test fun theFindBarTakesTheBandAway() {
        assertEquals(30.dp, Session(mini).band(listening = true, sheetOpen = false, footer = 30.dp, findBarOpen = true))
    }
}
