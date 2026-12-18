package com.retro99.reader.ui.tts

import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.database.api.tts.PrepareActivityEntry
import kotlin.test.Test
import kotlin.test.assertEquals

class TtsAutomaticChapterSelectionTest {
    private fun row(
        book: String,
        chapter: String,
        at: Long,
        device: String = "me",
        listened: Boolean = true,
        entered: List<PrepareActivityEntry> = emptyList(),
    ) = PrepareActivityEntity(
        deviceId = device,
        bookId = book,
        serverId = "",
        chapterHref = chapter,
        lastActiveAtMs = at,
        lastListenedAtMs = at.takeIf { listened },
        entered = entered,
    )

    private fun select(
        rows: List<PrepareActivityEntity>,
        books: List<TtsAutomaticBook>,
        now: Long,
        voice: TtsSystemVoiceIdentity? = usableSystemVoice(),
    ) = chooseAutomaticChapterCandidates(
        activeBooks = chooseActiveBooks(rows, now, ownDeviceId = "me", signedIn = true, hasListenedWithDeviceVoice = true),
        books = books,
        nowMillis = now,
        systemVoiceIdentity = voice,
    )

    @Test
    fun `selected candidates retain the System voice resolved at selection time`() {
        val voice = TtsSystemVoiceIdentity("engine.pkg", "en-us-x", "en-US")
        val candidates = select(
            rows = listOf(row("book", "c1.xhtml", 100)),
            books = listOf(TtsAutomaticBook("book", listOf("c1.xhtml", "c2.xhtml"))),
            now = 100,
            voice = voice,
        )

        assertEquals(listOf(voice), candidates.map { it.systemVoiceIdentity })
    }

    @Test
    fun `chooses newest three active books and a per-book count from pace`() {
        val now = 10L * DAY
        val rows = listOf(
            // Fast: 6 files entered, the first 2.5 days ago, on two phones: 5 ahead.
            row("newest", "n7.xhtml", now - 100, entered = (2..4).map { PrepareActivityEntry("n$it.xhtml", now - 5 * DAY / 2 + it) }),
            row("newest", "n6.xhtml", now - 900, device = "other", entered = (5..7).map { PrepareActivityEntry("n$it.xhtml", now - DAY + it) }),
            // Listened, pace unknown: 3 ahead.
            row("middle", "m1.xhtml", now - 500),
            // Only read, pace unknown: 1 ahead.
            row("older", "o1.xhtml", now - 1_000, listened = false),
            // A fourth active book does not get a slot.
            row("fourth", "f1.xhtml", now - 2_000),
            row("expired", "x1.xhtml", now - TTS_AUTOMATIC_HISTORY_WINDOW_MS - 1),
        )
        val books = listOf(
            TtsAutomaticBook("newest", (1..14).map { "n$it.xhtml" }),
            TtsAutomaticBook("middle", listOf("m1.xhtml", "m2.xhtml", "m3.xhtml", "m4.xhtml", "m5.xhtml")),
            TtsAutomaticBook("older", listOf("o1.xhtml", "o2.xhtml", "o3.xhtml")),
            TtsAutomaticBook("fourth", listOf("f1.xhtml", "f2.xhtml")),
            TtsAutomaticBook("expired", listOf("x1.xhtml", "x2.xhtml")),
        )

        assertEquals(
            listOf(
                "newest:n8.xhtml", "newest:n9.xhtml", "newest:n10.xhtml", "newest:n11.xhtml", "newest:n12.xhtml",
                "middle:m2.xhtml", "middle:m3.xhtml", "middle:m4.xhtml",
                "older:o2.xhtml",
            ),
            select(rows, books, now).map { "${it.bookId}:${it.href}" },
        )
        assertEquals(listOf(5, 3, 1), select(rows, books, now).distinctBy { it.bookId }.map { it.ahead })
    }

    @Test
    fun `scans past ineligible files without wrapping and deduplicates one file`() {
        val now = 10_000_000L
        val candidates = select(
            rows = listOf(row("book", "c1.xhtml", now)),
            books = listOf(
                TtsAutomaticBook(
                    "book",
                    listOf("c1.xhtml", "c2.xhtml", "c2.xhtml#part", "c3.xhtml", "c4.xhtml"),
                    ineligibleHrefs = setOf("c2.xhtml", "c3.xhtml"),
                ),
            ),
            now = now,
        )

        assertEquals(listOf("c4.xhtml"), candidates.map { it.href })
    }

    @Test
    fun `latest activity per book controls rank and stale books do not participate`() {
        val now = 10_000_000L
        val candidates = select(
            rows = listOf(
                row("book", "c1.xhtml", now - 100, device = "other"),
                row("book", "c2.xhtml", now - 50),
                row("stale", "s1.xhtml", now - TTS_AUTOMATIC_HISTORY_WINDOW_MS - 1),
            ),
            books = listOf(
                TtsAutomaticBook("book", listOf("c1.xhtml", "c2.xhtml", "c3.xhtml")),
                TtsAutomaticBook("stale", listOf("s1.xhtml", "s2.xhtml")),
            ),
            now = now,
        )

        assertEquals(listOf("c3.xhtml"), candidates.map { it.href })
    }

    @Test
    fun `books without a local reading order do not consume one of the three active slots`() {
        val now = 10_000_000L
        val candidates = select(
            rows = listOf(
                row("cloud-only", "x1.xhtml", now),
                row("local-new", "n1.xhtml", now - 100),
                row("local-mid", "m1.xhtml", now - 150),
                row("local-old", "o1.xhtml", now - 200),
            ),
            books = listOf(
                TtsAutomaticBook("local-new", listOf("n1.xhtml", "n2.xhtml")),
                TtsAutomaticBook("local-mid", listOf("m1.xhtml", "m2.xhtml")),
                TtsAutomaticBook("local-old", listOf("o1.xhtml", "o2.xhtml")),
            ),
            now = now,
        )

        assertEquals(
            listOf("local-new:n2.xhtml", "local-mid:m2.xhtml", "local-old:o2.xhtml"),
            candidates.map { "${it.bookId}:${it.href}" },
        )
    }

    @Test
    fun `never listened with a device voice selects nothing`() {
        val candidates = chooseAutomaticChapterCandidates(
            activeBooks = chooseActiveBooks(
                listOf(row("book", "c1.xhtml", 100)), 100, ownDeviceId = "me", signedIn = true, hasListenedWithDeviceVoice = false,
            ),
            books = listOf(TtsAutomaticBook("book", listOf("c1.xhtml", "c2.xhtml"))),
            nowMillis = 100,
            systemVoiceIdentity = usableSystemVoice(),
        )

        assertEquals(emptyList(), candidates)
    }

    private fun usableSystemVoice() = TtsSystemVoiceIdentity("engine.pkg", "en-us-x", "en-US")

    private companion object {
        const val DAY = 24L * 60 * 60 * 1_000
    }
}
