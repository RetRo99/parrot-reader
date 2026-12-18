package com.retro99.books.ui.list

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class SettledSearchReportTest {

    private fun TestScope.reporter(sent: MutableList<String>) =
        SettledSearchReport<String>(this, settleMs = 700) { sent += it }

    @Test
    fun severalEmissionsForOneSearchSendOneEvent() = runTest {
        val sent = mutableListOf<String>()
        val r = reporter(sent)
        r.offer("a:0"); advanceTimeBy(150)
        r.offer("ab:0"); advanceTimeBy(150)
        r.offer("abc:3"); advanceTimeBy(100)
        r.offer("abc:3"); advanceTimeBy(100)
        advanceTimeBy(2_000)
        assertEquals(listOf("abc:3"), sent)
    }

    @Test
    fun aNewQueryAfterTheFirstSettledSendsAnotherEvent() = runTest {
        val sent = mutableListOf<String>()
        val r = reporter(sent)
        r.offer("abc:3"); advanceTimeBy(1_000)
        r.offer("abd:1"); advanceTimeBy(1_000)
        assertEquals(listOf("abc:3", "abd:1"), sent)
    }

    @Test
    fun theSameResultOfferedAgainAfterSettlingSendsNothing() = runTest {
        val sent = mutableListOf<String>()
        val r = reporter(sent)
        r.offer("abc:3"); advanceTimeBy(1_000)
        r.offer("abc:3"); advanceTimeBy(1_000)
        assertEquals(listOf("abc:3"), sent)
    }

    @Test
    fun flushSendsAtOnceAndTheSettledOfferDoesNotRepeatIt() = runTest {
        val sent = mutableListOf<String>()
        val r = reporter(sent)
        r.offer("abc:3"); advanceTimeBy(100)
        r.flush("abc:3")
        assertEquals(listOf("abc:3"), sent)
        advanceTimeBy(2_000)
        assertEquals(listOf("abc:3"), sent)
    }

    @Test
    fun resetLetsTheSameSearchReportAgainInANewSession() = runTest {
        val sent = mutableListOf<String>()
        val r = reporter(sent)
        r.offer("abc:3"); advanceTimeBy(1_000)
        r.reset()
        r.offer("abc:3"); advanceTimeBy(1_000)
        assertEquals(listOf("abc:3", "abc:3"), sent)
    }

    @Test
    fun resetDropsASearchThatNeverSettled() = runTest {
        val sent = mutableListOf<String>()
        val r = reporter(sent)
        r.offer("a:0"); advanceTimeBy(100)
        r.reset()
        advanceTimeBy(2_000)
        assertEquals(emptyList(), sent)
    }
}
