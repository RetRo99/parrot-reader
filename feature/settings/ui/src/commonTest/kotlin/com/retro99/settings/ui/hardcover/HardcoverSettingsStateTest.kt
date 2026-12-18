package com.retro99.settings.ui.hardcover

import com.retro99.hardcover.HardcoverLocal
import com.retro99.hardcover.HardcoverProblem
import com.retro99.hardcover.HardcoverResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HardcoverSettingsStateTest {
    private val connected = HardcoverLocal(connected = true, username = "reader")

    @Test
    fun theRowSaysWhetherHardcoverIsReceiving() {
        assertEquals(HardcoverRowStatus.NotConnected, hardcoverRowStatusOf(HardcoverLocal(), null))
        assertEquals(HardcoverRowStatus.Connected, hardcoverRowStatusOf(connected, null))
        assertEquals(HardcoverRowStatus.Connected, hardcoverRowStatusOf(connected, HardcoverProblem.Offline)) // a network blip is not "not sending"
        assertEquals(HardcoverRowStatus.NotSending, hardcoverRowStatusOf(connected.copy(expired = true), null))
        assertEquals(HardcoverRowStatus.NotSending, hardcoverRowStatusOf(connected, HardcoverProblem.Expired))
        assertEquals(HardcoverRowStatus.NotConnected, hardcoverRowStatusOf(HardcoverLocal(expired = true), null))
    }

    @Test
    fun intentionallyDisabledAndExpiredConnectionsHaveDifferentStates() {
        val disabled = connected.copy(enabled = false)
        assertEquals(HardcoverRowStatus.Off, hardcoverRowStatusOf(disabled, null))
        assertEquals(HardcoverRowStatus.NotSending, hardcoverRowStatusOf(disabled.copy(expired = true), null))
        assertEquals(HardcoverRowStatus.NotSending, hardcoverRowStatusOf(disabled, HardcoverProblem.Expired))
    }

    @Test
    fun theKeptSyncIssueIsShownTranslatedWhenThereIsNoNewerTrouble() {
        assertEquals(HardcoverProblem.Expired, hardcoverProblemToShow(null, "hardcover:Expired"))
        assertEquals(HardcoverProblem.Offline, hardcoverProblemToShow(HardcoverProblem.Offline, "hardcover:Expired")) // this run's pass wins
        assertNull(hardcoverProblemToShow(null, null))
        assertNull(hardcoverProblemToShow(null, "Hardcover: not reachable, will try again")) // words an older build kept: nothing
    }

    @Test
    fun everyWayAConnectCanFailHasItsOwnMessage() {
        assertNull(hardcoverConnectErrorOf(HardcoverResult.Ok(Unit)))
        assertEquals(HardcoverConnectError.Token, hardcoverConnectErrorOf(HardcoverResult.Unauthorized))
        assertEquals(HardcoverConnectError.Scope, hardcoverConnectErrorOf(HardcoverResult.MissingScope("read:me")))
        assertEquals(HardcoverConnectError.Offline, hardcoverConnectErrorOf(HardcoverResult.Offline))
        assertEquals(HardcoverConnectError.Server, hardcoverConnectErrorOf(HardcoverResult.Unavailable))
        assertEquals(HardcoverConnectError.Server, hardcoverConnectErrorOf(HardcoverResult.Unexpected))
        assertEquals(HardcoverConnectError.Server, hardcoverConnectErrorOf(HardcoverResult.RetryAfter(60)))
    }
}
