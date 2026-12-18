package com.retro99.server.kosync

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TEN = "2026-11-12T10:00:00Z"

/** "Last synced" on the settings screen and the book page: the adapter writes when the server last took or gave a place. */
class KosyncLastExchangeTest {

    @Test
    fun `a close the server took is written as the last exchange`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.adapter.clockMillis = { 1_000_000L }
        phone.read("ch2.xhtml", 0.5, TEN)

        phone.close()

        assertEquals(listOf(1_000_000L), phone.registry.updates.map { it.lastConnectedAt })
        assertEquals(SERVER_ID, phone.registry.updates.single().id)
    }

    @Test
    fun `an open that asked the server is written too`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.adapter.clockMillis = { 2_000_000L }

        phone.open()

        assertEquals(listOf(2_000_000L), phone.registry.updates.map { it.lastConnectedAt })
    }

    @Test
    fun `a server that did not answer writes nothing`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        phone.server.mode = FakeKosyncServer.Mode.Offline
        phone.read("ch2.xhtml", 0.5, TEN)

        phone.close()

        assertTrue(phone.registry.updates.isEmpty())
    }

    @Test
    fun `a run that exchanged nothing writes nothing`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")

        phone.close()

        assertTrue(phone.registry.updates.isEmpty())
    }

    @Test
    fun `the time is written once a minute and not on every close`() = runTest {
        val phone = KosyncInstall(FakeKosyncServer(), "parrot-a")
        var now = 1_000_000L
        phone.adapter.clockMillis = { now }
        phone.read("ch2.xhtml", 0.5, TEN)
        phone.close()
        now += 30_000L
        phone.read("ch2.xhtml", 0.6, TEN)
        phone.close()
        assertEquals(1, phone.registry.updates.size)

        now += 31_000L
        phone.read("ch2.xhtml", 0.7, TEN)
        phone.close()

        assertEquals(listOf(1_000_000L, 1_061_000L), phone.registry.updates.map { it.lastConnectedAt })
    }
}
