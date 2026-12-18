package com.retro99.reader.ui.reader

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PausedChapterJumpTest {
    // The page as the reader sees it at Play: its file, its progression, and which anchors it shows.
    private suspend fun PausedChapterJump.play(href: String, progression: Double, shows: Set<String>) =
        takeFor(href, progression) { id -> id in shows }

    @Test
    fun `RA-50 Play after a paused jump to IV starts at IV even though the page begins in III`() = runTest {
        val jump = PausedChapterJump()
        jump.jumped("c34.xhtml#iv")
        assertEquals("c34.xhtml#iv", jump.play("c34.xhtml", 0.45, shows = setOf("iv")))
        assertNull(jump.play("c34.xhtml", 0.45, shows = setOf("iv")), "used once")
    }

    @Test
    fun `RA-50 a swipe forward after the jump makes Play read the page shown`() = runTest {
        val jump = PausedChapterJump()
        jump.jumped("c34.xhtml#iv")
        assertNull(jump.play("c34.xhtml", 0.6, shows = emptySet()))
    }

    @Test
    fun `RA-50 a swipe back into III after the jump makes Play read the page shown`() = runTest {
        val jump = PausedChapterJump()
        jump.jumped("c34.xhtml#iv")
        assertNull(jump.play("c34.xhtml", 0.35, shows = emptySet()))
    }

    @Test
    fun `RA-50 an entry at its file's start holds only while the page is at that start`() = runTest {
        val landed = PausedChapterJump().apply { jumped("c5.xhtml") }
        assertEquals("c5.xhtml", landed.play("c5.xhtml", 0.0, shows = emptySet()))
        val swiped = PausedChapterJump().apply { jumped("c5.xhtml") }
        assertNull(swiped.play("c5.xhtml", 0.1, shows = emptySet()))
    }

    @Test
    fun `RA-50 other navigation after the jump forgets it`() = runTest {
        val jump = PausedChapterJump()
        jump.jumped("c34.xhtml#iv")
        jump.forget()
        assertNull(jump.play("c34.xhtml", 0.45, shows = setOf("iv")))
    }

    @Test
    fun `RA-50 a page in another file than the jump's does not start at the entry`() = runTest {
        val jump = PausedChapterJump()
        jump.jumped("c34.xhtml#iv")
        assertNull(jump.play("c5.xhtml", 0.0, shows = setOf("iv")))
    }

    @Test
    fun `RA-50 an unknown progression does not count as the file's start`() = runTest {
        val jump = PausedChapterJump().apply { jumped("c5.xhtml") }
        assertNull(jump.takeFor("c5.xhtml", null) { false })
    }

    @Test
    fun `RA-50 a second tap during the page check drops the waiting start`() = runTest {
        val jump = PausedChapterJump()
        val pageAnswers = CompletableDeferred<String?>()
        val started = mutableListOf<String?>()
        jump.startWhenChecked(this, check = { pageAnswers.await() }, stillListening = { true }) { started += it }
        advanceUntilIdle()
        assertTrue(jump.cancelWaitingStart(), "second tap finds the waiting start")
        pageAnswers.complete("c34.xhtml#iv")
        advanceUntilIdle()
        assertEquals(emptyList(), started, "the voice stays paused")
    }

    @Test
    fun `RA-50 Play does not start after the check when listening ended meanwhile`() = runTest {
        val jump = PausedChapterJump()
        var listening = true
        val pageAnswers = CompletableDeferred<String?>()
        val started = mutableListOf<String?>()
        jump.startWhenChecked(this, check = { pageAnswers.await() }, stillListening = { listening }) { started += it }
        advanceUntilIdle()
        listening = false
        pageAnswers.complete("c34.xhtml#iv")
        advanceUntilIdle()
        assertEquals(emptyList(), started)
    }

    @Test
    fun `RA-50 Play starts after the check while still listening`() = runTest {
        val jump = PausedChapterJump()
        val started = mutableListOf<String?>()
        jump.startWhenChecked(this, check = { "c34.xhtml#iv" }, stillListening = { true }) { started += it }
        advanceUntilIdle()
        assertEquals(listOf<String?>("c34.xhtml#iv"), started)
        assertTrue(!jump.cancelWaitingStart(), "nothing waits once started")
    }
}
