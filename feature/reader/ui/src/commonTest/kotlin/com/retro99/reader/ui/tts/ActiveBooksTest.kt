package com.retro99.reader.ui.tts

import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.database.api.tts.PrepareActivityEntry
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActiveBooksTest {
    private val now = 30L * DAY

    private fun row(
        book: String,
        at: Long,
        chapter: String = "c1.xhtml",
        device: String = ME,
        listenedAt: Long? = null,
        entered: List<PrepareActivityEntry> = emptyList(),
    ) = PrepareActivityEntity(
        deviceId = device,
        bookId = book,
        serverId = "server",
        chapterHref = chapter,
        lastActiveAtMs = at,
        lastListenedAtMs = listenedAt,
        entered = entered,
    )

    private fun active(rows: List<PrepareActivityEntity>, signedIn: Boolean = true, listened: Boolean = true) =
        chooseActiveBooks(rows, now, ownDeviceId = ME, signedIn = signedIn, hasListenedWithDeviceVoice = listened)

    @Test fun `a book only read is active and read only`() {
        val books = active(listOf(row("read", now - 100)))
        assertEquals(listOf("read"), books.map { it.bookId })
        assertFalse(books.single().listened)
    }

    @Test fun `a book only listened to is active and listened`() {
        val books = active(listOf(row("heard", now - 100, listenedAt = now - 100)))
        assertTrue(books.single().listened)
    }

    @Test fun `reading on one phone and listening on another make one listened book`() {
        val books = active(listOf(
            row("book", now - 100, chapter = "c3.xhtml"),
            row("book", now - 500, chapter = "c2.xhtml", device = OTHER, listenedAt = now - 500),
        ))
        val book = books.single()
        assertTrue(book.listened)
        assertEquals("c3.xhtml", book.chapterHref)
        assertEquals(now - 100, book.lastActiveAtMs)
    }

    @Test fun `another phone's newer row gives the current chapter`() {
        val book = active(listOf(
            row("book", now - 500, chapter = "c2.xhtml"),
            row("book", now - 100, chapter = "c5.xhtml", device = OTHER),
        )).single()
        assertEquals("c5.xhtml", book.chapterHref)
    }

    @Test fun `listening older than the window leaves the book read only`() {
        val book = active(listOf(row("book", now - 100, listenedAt = now - WEEK - 1))).single()
        assertFalse(book.listened)
    }

    @Test fun `rows older than seven days are ignored and the edge is inclusive`() {
        val books = active(listOf(
            row("edge", now - WEEK),
            row("stale", now - WEEK - 1),
        ))
        assertEquals(listOf("edge"), books.map { it.bookId })
    }

    @Test fun `books rank by newest activity across phones`() {
        val books = active(listOf(
            row("a", now - 300),
            row("b", now - 100, device = OTHER),
            row("c", now - 200),
            row("a", now - 50, device = OTHER),
        ))
        assertEquals(listOf("a", "b", "c"), books.map { it.bookId })
    }

    @Test fun `never listened with a device voice chooses nothing`() {
        assertEquals(emptyList(), active(listOf(row("book", now - 100, listenedAt = now - 100)), listened = false))
    }

    @Test fun `signed out ignores other phones' rows`() {
        val books = active(
            listOf(row("mine", now - 300), row("theirs", now - 100, device = OTHER)),
            signedIn = false,
        )
        assertEquals(listOf("mine"), books.map { it.bookId })
    }

    @Test fun `entries are merged from every phone and kept only inside the window`() {
        val book = active(listOf(
            row("book", now - 100, entered = listOf(PrepareActivityEntry("c2.xhtml", now - 2 * DAY), PrepareActivityEntry("c1.xhtml", now - WEEK - 1))),
            row("book", now - 200, device = OTHER, entered = listOf(PrepareActivityEntry("c3.xhtml", now - DAY))),
        )).single()
        assertEquals(setOf("c2.xhtml", "c3.xhtml"), book.entries.map { it.chapterHref }.toSet())
    }

    @Test fun `the latest chapter entry of a book is its newest entry on any phone`() {
        val rows = listOf(
            row("book", now - 100, entered = listOf(PrepareActivityEntry("c2.xhtml", now - 2 * DAY))),
            row("book", now - 200, device = OTHER, entered = listOf(PrepareActivityEntry("c3.xhtml", now - DAY))),
            row("other", now - 50, entered = listOf(PrepareActivityEntry("x.xhtml", now - 10))),
        )
        assertEquals(now - DAY, latestChapterEntryAt(rows, "book"))
        assertEquals(now - DAY, active(rows).first { it.bookId == "book" }.latestEntryAtMs)
        assertEquals(0L, latestChapterEntryAt(rows, "missing"))
    }

    @Test fun `the current chapter of a book is the newest row's`() {
        val rows = listOf(
            row("book", now - 500, chapter = "c2.xhtml"),
            row("book", now - 100, chapter = "c4.xhtml", device = OTHER),
        )
        assertEquals("c4.xhtml", currentChapterOf(rows, "book"))
        assertEquals(null, currentChapterOf(rows, "missing"))
    }

    @Test fun `visible activity drops other phones only while signed out`() {
        val rows = listOf(row("a", now), row("b", now, device = OTHER))
        assertEquals(2, visiblePrepareActivity(rows, ME, signedIn = true).size)
        assertEquals(listOf("a"), visiblePrepareActivity(rows, ME, signedIn = false).map { it.bookId })
    }

    @Test fun `listened gate uses the synced flag signed in and this phone's flag signed out`() {
        val synced = ReaderSettingsDomainModel(hasListenedWithDeviceVoice = true)
        val here = ReaderSettingsDomainModel(deviceVoiceListenedHere = true, hasListenedWithDeviceVoice = true)
        assertTrue(listenedWithDeviceVoice(synced, signedIn = true))
        assertFalse(listenedWithDeviceVoice(synced, signedIn = false))
        assertTrue(listenedWithDeviceVoice(here, signedIn = false))
        assertFalse(listenedWithDeviceVoice(ReaderSettingsDomainModel(), signedIn = true))
    }

    private companion object {
        const val ME = "me"
        const val OTHER = "other"
        const val DAY = 24L * 60 * 60 * 1_000
        const val WEEK = 7 * DAY
    }
}
