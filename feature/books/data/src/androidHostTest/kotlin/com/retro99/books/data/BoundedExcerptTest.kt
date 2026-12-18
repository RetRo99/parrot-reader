package com.retro99.books.data

import com.retro99.books.domain.BookExcerpt
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Fix round 1 (K2): reading the first lines of an own book is bounded; a PDFBox or Readium call that ignores cancellation cannot keep the card "Preparing" for ever. */
class BoundedExcerptTest {
    @Test(timeout = 15_000)
    fun a_read_that_never_returns_ends_as_text_preview_unavailable() = runBlocking {
        val never = CountDownLatch(1)
        try {
            val started = System.nanoTime()
            // A blocking call: it does not look at cancellation, as PDFBox's parser does not.
            val r = boundedExcerpt(300) { never.await(); BookExcerpt.Lines(null, "late") }
            assertEquals(BookExcerpt.NoText, r)
            assertTrue("gave up after ${(System.nanoTime() - started) / 1_000_000} ms", (System.nanoTime() - started) < TimeUnit.SECONDS.toNanos(5))
        } finally {
            never.countDown()
        }
    }

    @Test(timeout = 15_000)
    fun a_read_that_finishes_gives_its_lines_and_a_missing_file_stays_null() = runBlocking {
        assertEquals(BookExcerpt.Lines("S", "text"), boundedExcerpt(5_000) { BookExcerpt.Lines("S", "text") })
        assertEquals(null, boundedExcerpt(5_000) { null })
    }

    @Test(timeout = 15_000)
    fun a_read_that_fails_throws_for_the_callers_log() = runBlocking {
        val failure = try { boundedExcerpt(5_000) { error("damaged") }; null } catch (e: IllegalStateException) { e }
        assertEquals("damaged", failure?.message)
    }

    @Test(timeout = 15_000)
    fun a_cancelled_caller_is_not_held_by_a_blocked_read() = runBlocking {
        val never = CountDownLatch(1)
        try {
            val job = launch(Dispatchers.Default) { boundedExcerpt(60_000) { never.await(); null } }
            delay(200)
            job.cancel()
            withTimeout(5_000) { job.join() }
            assertTrue(job.isCancelled)
        } finally {
            never.countDown()
        }
    }

    // Fix round 2 (L1): an Error from the detached job (OutOfMemoryError on a huge page, NoClassDefFoundError of the dontwarn'd JP2 decoder) must not crash setup.
    @Test(timeout = 15_000)
    fun an_error_from_the_read_ends_as_text_preview_unavailable() = runBlocking {
        val seen = mutableListOf<Throwable>()
        for (error in listOf<Throwable>(NoClassDefFoundError("com/gemalto/jp2/JP2Decoder"), OutOfMemoryError("page"))) {
            assertEquals(BookExcerpt.NoText, boundedExcerpt(5_000, onError = { seen += it }) { throw error })
        }
        assertEquals(2, seen.size)
    }
}
