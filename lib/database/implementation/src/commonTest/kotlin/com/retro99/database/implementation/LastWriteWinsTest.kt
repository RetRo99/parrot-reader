package com.retro99.database.implementation

import com.retro99.database.api.sync.remoteWins
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class LastWriteWinsTest {

    @Test
    fun `a newer remote row wins either way a tie goes`() {
        assertTrue(remoteWins(local = 5L, remote = 6L, tieToRemote = false))
        assertTrue(remoteWins(local = 5L, remote = 6L, tieToRemote = true))
    }

    @Test
    fun `an older remote row loses either way a tie goes`() {
        assertFalse(remoteWins(local = 5L, remote = 4L, tieToRemote = false))
        assertFalse(remoteWins(local = 5L, remote = 4L, tieToRemote = true))
    }

    @Test
    fun `an equal time goes where the caller says`() {
        assertTrue(remoteWins(local = 5L, remote = 5L, tieToRemote = true))
        assertFalse(remoteWins(local = 5L, remote = 5L, tieToRemote = false))
    }

    @Test
    fun `no local row means the remote one`() {
        assertTrue(remoteWins(local = null, remote = 0L, tieToRemote = false))
    }

    @Test
    fun `instants compare below the millisecond`() {
        val local = Instant.parse("2026-10-02T10:00:00.000100Z")
        assertTrue(remoteWins(local, Instant.parse("2026-10-02T10:00:00.000200Z"), tieToRemote = false))
        assertFalse(remoteWins(local, Instant.parse("2026-10-02T10:00:00.000100Z"), tieToRemote = false))
    }
}
