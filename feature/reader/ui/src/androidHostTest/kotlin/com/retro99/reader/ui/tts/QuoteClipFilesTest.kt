package com.retro99.reader.ui.tts

import com.retro99.saved.ui.QuoteNarratorSpan
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuoteClipFilesTest {

    @get:Rule val folder = TemporaryFolder()

    private fun clip(name: String, ageMs: Long, now: Long): File = folder.newFile(name).also { it.setLastModified(now - ageMs) }

    @Test
    fun `cleanup deletes clips older than the grace and keeps a fresh one that may still be sending`() {
        val now = 1_000_000_000_000L
        val old = clip("old.m4a", 20 * 60_000L, now)
        val fresh = clip("fresh.m4a", 60_000L, now)
        assertEquals(1, deleteStaleClips(folder.root, now, KEEP_CLIP_MS))
        assertFalse(old.exists())
        assertTrue(fresh.exists())
    }

    @Test
    fun `cleanup with no grace deletes every clip`() {
        val now = 1_000_000_000_000L
        clip("a.m4a", 1_000L, now); clip("b.m4a", 0L, now)
        assertEquals(2, deleteStaleClips(folder.root, now, 0L))
        assertEquals(0, folder.root.list()!!.size)
    }

    @Test
    fun `cleanup of a folder that does not exist is nothing`() {
        assertEquals(0, deleteStaleClips(File(folder.root, "nope"), 1L, 0L))
    }

    @Test
    fun `file names are safe and keep the book's name`() {
        assertEquals("Pride and Prejudice quote.m4a", clipFileName("Pride and Prejudice quote"))
        assertEquals("AC DC quote.m4a", clipFileName("AC/DC: quote"))
        assertEquals("quote.m4a", clipFileName("..."))
        assertEquals("quote.m4a", clipFileName(""))
        assertEquals("Ünïcode „Zitat“ 引用.m4a", clipFileName("Ünïcode „Zitat“ 引用"))
        assertEquals("a b.m4a", clipFileName("a\n\tb"))
    }

    @Test
    fun `narrator stretches from two chapters make two segments in order`() {
        val spans = listOf(QuoteNarratorSpan("/a/ch1.m4a", 5_000, 15_000), QuoteNarratorSpan("/a/ch2.m4a", 0, 8_000))
        val (segments, limited) = narratorSegments(spans, exists = { true })
        assertEquals(listOf("/a/ch1.m4a", "/a/ch2.m4a"), segments.map { it.path })
        assertEquals(listOf(5_000_000L, 0L), segments.map { it.fromUs })
        assertEquals(listOf(15_000_000L, 8_000_000L), segments.map { it.toUs })
        assertFalse(limited)
    }

    @Test
    fun `narrator stretches together longer than 60 seconds are limited`() {
        val spans = listOf(QuoteNarratorSpan("/a/1.m4a", 0, 40_000), QuoteNarratorSpan("/a/2.m4a", 0, 40_000))
        assertTrue(narratorSegments(spans, exists = { true }).second)
    }

    @Test
    fun `a missing file or an empty stretch means no narrator clip at all`() {
        val good = QuoteNarratorSpan("/a/1.m4a", 0, 1_000)
        assertTrue(narratorSegments(listOf(good, QuoteNarratorSpan("/gone.m4a", 0, 1_000)), exists = { it != "/gone.m4a" }).first.isEmpty())
        assertTrue(narratorSegments(listOf(good, QuoteNarratorSpan("/a/2.m4a", 5, 5)), exists = { true }).first.isEmpty())
        assertTrue(narratorSegments(emptyList(), exists = { true }).first.isEmpty())
    }
}
