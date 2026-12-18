package com.retro99.server.implementation.source

import com.retro99.server.api.PositionOrigin
import com.retro99.server.api.ServerPosition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReadingAdvanceTest {

    @Test
    fun `reading on in the same file is forward without an entry`() {
        assertEquals(ReadingAdvance.Forward, readingAdvance(at("c2.xhtml", 1, 0.30), at("c2.xhtml", 1, 0.31)))
    }

    @Test
    fun `a small step of progress still counts`() {
        assertEquals(ReadingAdvance.Forward, readingAdvance(at("c2.xhtml", 1, 0.300), at("c2.xhtml", 1, 0.3001)))
    }

    @Test
    fun `the next file by index is an entry`() {
        assertEquals(ReadingAdvance.EnteredChapter, readingAdvance(at("c2.xhtml", 1, 0.30), at("c3.xhtml", 2, 0.35)))
    }

    @Test
    fun `without indexes the next file is an entry when progress grew a little`() {
        assertEquals(
            ReadingAdvance.EnteredChapter,
            readingAdvance(at("c2.xhtml", null, 0.30), at("c3.xhtml", null, 0.36)),
        )
        assertNull(readingAdvance(at("c2.xhtml", null, 0.30), at("c9.xhtml", null, 0.60)))
        assertNull(readingAdvance(at("c2.xhtml", null, 0.30), at("c1.xhtml", null, 0.20)))
    }

    @Test
    fun `opening the book on its saved page counts for nothing`() {
        assertNull(readingAdvance(at("c2.xhtml", 1, 0.30), at("c2.xhtml", 1, 0.30)))
    }

    @Test
    fun `moving back counts for nothing`() {
        assertNull(readingAdvance(at("c2.xhtml", 1, 0.30), at("c2.xhtml", 1, 0.25)))
        assertNull(readingAdvance(at("c3.xhtml", 2, 0.35), at("c2.xhtml", 1, 0.30)))
    }

    @Test
    fun `a jump of two or more files counts for nothing`() {
        assertNull(readingAdvance(at("c2.xhtml", 1, 0.30), at("c4.xhtml", 3, 0.40)))
    }

    @Test
    fun `only this device's own reading counts`() {
        PositionOrigin.entries.filter { it != PositionOrigin.User }.forEach { origin ->
            assertNull(
                readingAdvance(at("c2.xhtml", 1, 0.30), at("c3.xhtml", 2, 0.35).copy(origin = origin)),
                "origin $origin",
            )
        }
    }

    @Test
    fun `a first open - an audiobook or a missing place count for nothing`() {
        assertNull(readingAdvance(null, at("c2.xhtml", 1, 0.30)))
        assertNull(readingAdvance(at("c2.xhtml", 1, 0.30), at(null, 1, 0.31)))
        assertNull(readingAdvance(at(null, 1, 0.30), at("c2.xhtml", 1, 0.31)))
    }

    @Test
    fun `a fragment or leading slash does not make another file`() {
        assertEquals(ReadingAdvance.Forward, readingAdvance(at("/c2.xhtml", 1, 0.30), at("c2.xhtml#p4", 1, 0.31)))
    }

    private fun at(href: String?, chapterIndex: Int?, totalProgression: Double?) = ServerPosition(
        bookUuid = "book-1",
        serverId = "local",
        timestamp = 1L,
        createdAt = null,
        updatedAt = null,
        locatorHref = href,
        locatorType = "application/xhtml+xml",
        locatorTitle = null,
        locatorTarget = null,
        audioTimestampMs = null,
        chapterIndex = chapterIndex,
        progression = 0.5,
        totalChapters = null,
        totalDurationMs = null,
        totalProgression = totalProgression,
        position = null,
    )
}
