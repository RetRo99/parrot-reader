package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class KeepScreenOnCounterTest {
    private val log = mutableListOf<Boolean>()
    private val counter = KeepScreenOnCounter { log += it }

    @Test
    fun `a lone request sets then clears`() {
        counter.acquire()()
        assertEquals(listOf(true, false), log)
    }

    @Test
    fun `first in first out keeps the screen on until the last release`() {
        val a = counter.acquire()
        val b = counter.acquire()
        a()
        assertEquals(listOf(true), log)
        b()
        assertEquals(listOf(true, false), log)
    }

    @Test
    fun `first in last out keeps the screen on until the last release`() {
        val a = counter.acquire()
        val b = counter.acquire()
        b()
        assertEquals(listOf(true), log)
        a()
        assertEquals(listOf(true, false), log)
    }

    @Test
    fun `releasing twice is harmless`() {
        val a = counter.acquire()
        val b = counter.acquire()
        a()
        a()
        assertEquals(listOf(true), log)
        b()
        assertEquals(listOf(true, false), log)
    }

    @Test
    fun `a flag set before the first request stays set after the last release`() {
        val held = KeepScreenOnCounter(alreadyOn = { true }) { log += it }
        val a = held.acquire()
        val b = held.acquire()
        a()
        b()
        assertEquals(listOf(true), log)
    }
}
