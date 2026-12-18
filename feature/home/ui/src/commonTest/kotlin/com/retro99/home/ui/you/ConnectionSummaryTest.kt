package com.retro99.home.ui.you

import com.retro99.settings.ui.sources.SourceState
import com.retro99.settings.ui.hardcover.hardcoverRowStatusOf
import com.retro99.hardcover.HardcoverLocal
import com.retro99.hardcover.HardcoverProblem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ConnectionSummaryTest {
    @Test
    fun showsTheProblemFirstAndCountsOnlyConnectedAccounts() {
        val cloud = NamedConnection("Parrot Cloud", SourceState.Connected)
        val failure = NamedConnection("Audiobookshelf", SourceState.Offline)
        val overview = connectionSummary(cloud, listOf(
            failure,
            NamedConnection("Readwise", SourceState.Syncing),
            NamedConnection("Hardcover", SourceState.NotSetUp),
        ))
        assertEquals(failure, overview.problem)
        assertEquals(listOf("Parrot Cloud", "Readwise"), overview.connected)
    }

    @Test
    fun defaultSummaryReportsOnlyOtherConnectionsAfterCloudStatus() {
        val overview = connectionSummary(
            NamedConnection("Parrot Cloud", SourceState.Connected),
            listOf(NamedConnection("KOReader sync", SourceState.SignedOut), NamedConnection("Hardcover", SourceState.Connected)),
        )
        assertNull(overview.problem)
        assertEquals(listOf("Hardcover"), overview.connected)
    }

    @Test
    fun anIntentionalHardcoverPauseIsNeitherAProblemNorSending() {
        val hardcover = hardcoverRowStatusOf(HardcoverLocal(connected = true, enabled = false), null)
        val overview = connectionSummary(NamedConnection("Parrot Cloud", SourceState.Connected),
            listOf(NamedConnection("Hardcover", hardcover.summaryState())),
        )
        assertNull(overview.problem)
        assertEquals(emptyList(), overview.connected)
    }

    @Test
    fun anExpiredHardcoverTokenIsAProblemEvenWhileSendingIsOff() {
        val hardcover = hardcoverRowStatusOf(HardcoverLocal(connected = true, enabled = false), HardcoverProblem.Expired)
        val overview = connectionSummary(NamedConnection("Parrot Cloud", SourceState.Connected),
            listOf(NamedConnection("Hardcover", hardcover.summaryState())),
        )
        assertEquals(NamedConnection("Hardcover", SourceState.Failed), overview.problem)
        assertEquals(listOf("Parrot Cloud"), overview.connected)
    }
}
