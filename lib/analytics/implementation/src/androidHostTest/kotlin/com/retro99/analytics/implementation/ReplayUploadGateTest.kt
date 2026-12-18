package com.retro99.analytics.implementation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReplayUploadGateTest {
    private var now = 0L
    private val gate = ReplayUploadGate { now }

    @Test
    fun `a second open while already open keeps a frame queued in this consented session`() {
        now = 100
        gate.open()
        val queuedFrame = 150L
        now = 200
        gate.open() // applyConsent(true) again, no real change
        assertFalse(gate.blocks(queuedFrame))
    }

    @Test
    fun `an opt-out then an opt-in still drops a frame recorded before the opt-out`() {
        now = 100
        gate.open()
        val frame = 150L
        now = 200
        gate.close()
        now = 300
        gate.open()
        assertTrue(gate.blocks(frame))
        assertFalse(gate.blocks(301L))
    }

    @Test
    fun `an open gate lets a batch with no readable timestamp through`() {
        now = 100
        gate.open()
        assertFalse(gate.blocks(null))
    }

    @Test
    fun `a shut gate still blocks a batch with no readable timestamp`() {
        gate.close()
        assertTrue(gate.blocks(null))
    }

    @Test
    fun `only event level timestamps are read`() {
        val body = """{"api_key":"k","batch":[{"event":"${'$'}snapshot","properties":{"${'$'}snapshot_data":[{"data":{"timestamp":"2000-01-01T00:00:00Z"}}]},"timestamp":"2026-11-19T10:00:00.000Z"}]}"""
        assertEquals(java.time.Instant.parse("2026-11-19T10:00:00Z").toEpochMilli(), oldestFrameMs(body))
    }

    @Test
    fun `a bare array body is read too`() {
        assertEquals(1000L, oldestFrameMs("""[{"event":"x","timestamp":"1970-01-01T00:00:01Z"}]"""))
    }

    @Test
    fun `a body with no event timestamp reads as null`() {
        assertEquals(null, oldestFrameMs("""{"batch":[{"event":"x"}]}"""))
        assertEquals(null, oldestFrameMs("not json"))
    }

    @Test
    fun `close waits for the gate monitor so it cannot interleave with open`() {
        val holding = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val holder = Thread { synchronized(gate) { holding.countDown(); release.await(10, java.util.concurrent.TimeUnit.SECONDS) } }
        holder.start()
        assertTrue(holding.await(10, java.util.concurrent.TimeUnit.SECONDS))
        val closer = Thread { gate.close() }
        closer.start()
        closer.join(300)
        val finishedWhileHeld = !closer.isAlive
        release.countDown()
        closer.join(10_000)
        assertFalse(finishedWhileHeld, "close() finished while another thread held the gate monitor, so it is not serialized with open()")
    }
}
