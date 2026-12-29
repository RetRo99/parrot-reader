package com.retro99.server.api

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DetachedSetupTest {
    @Test
    fun `a live row for the setup's own address is joined`() = assertTrue(DetachedSetup.joins(rowIsLive = true, rowFp = "fp-a", ownFp = "fp-a"))

    @Test
    fun `a live row for another address is not joined`() = assertFalse(DetachedSetup.joins(rowIsLive = true, rowFp = "fp-b", ownFp = "fp-a"))

    @Test
    fun `a removed row is not joined even for the same address`() = assertFalse(DetachedSetup.joins(rowIsLive = false, rowFp = "fp-a", ownFp = "fp-a"))

    @Test
    fun `a row with no fingerprint is not joined`() = assertFalse(DetachedSetup.joins(rowIsLive = true, rowFp = null, ownFp = "fp-a"))

    @Test
    fun `saving the same address after a removal starts a new row`() = assertTrue(DetachedSetup.savesNewRow(addressChanged = false, leftByRemoval = true))

    @Test
    fun `saving the same address after a move starts no row`() = assertFalse(DetachedSetup.savesNewRow(addressChanged = false, leftByRemoval = false))

    @Test
    fun `saving another address starts a new row after a removal or a move`() {
        assertTrue(DetachedSetup.savesNewRow(addressChanged = true, leftByRemoval = true))
        assertTrue(DetachedSetup.savesNewRow(addressChanged = true, leftByRemoval = false))
    }

    @Test
    fun `of two rows for one address the larger id yields to the smaller and never the other way`() {
        assertTrue(DetachedSetup.yieldsTo(ownId = "ff", otherId = "00"))
        assertFalse(DetachedSetup.yieldsTo(ownId = "00", otherId = "ff"))
        assertFalse(DetachedSetup.yieldsTo(ownId = "aa", otherId = "aa"))
    }
}
