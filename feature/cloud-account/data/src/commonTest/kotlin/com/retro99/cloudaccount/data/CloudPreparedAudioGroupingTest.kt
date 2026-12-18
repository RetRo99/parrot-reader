package com.retro99.cloudaccount.data

import com.retro99.cloudaccount.domain.CloudPreparedAudioBook
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CloudPreparedAudioGroupingTest {
    private fun audio(id: String, book: String, bytes: Long, status: String = "available") =
        CloudFileRow(id, book, PREPARED_AUDIO_MEDIA_TYPE, status, bytes)

    private fun epub(book: String, status: String = "available") =
        CloudFileRow("epub-$book", book, "epub", status, 1_000)

    @Test
    fun `audio rows group by book with chapter counts and sizes`() {
        val books = groupPreparedAudio(
            files = listOf(epub("demons"), audio("d1", "demons", 100), audio("d2", "demons", 50), epub("crossing"), audio("c1", "crossing", 20)),
            titles = mapOf("demons" to "Demons", "crossing" to "The Crossing"),
            covers = mapOf("demons" to "/covers/demons.jpg"),
        )

        assertEquals(
            listOf(
                CloudPreparedAudioBook("demons", "Demons", "/covers/demons.jpg", 2, 150, true, listOf("d1", "d2"), 150),
                CloudPreparedAudioBook("crossing", "The Crossing", null, 1, 20, true, listOf("c1"), 20),
            ),
            books,
        )
    }

    @Test
    fun `each group is sorted biggest first and live books come before deleted ones`() {
        val books = groupPreparedAudio(
            files = listOf(
                audio("gone-big", "gone", 900, status = "deleting"),
                epub("small"), audio("s1", "small", 10),
                epub("big"), audio("b1", "big", 500),
                audio("gone-small", "gone2", 5, status = "deleting"),
            ),
            titles = emptyMap(),
            covers = emptyMap(),
        )

        assertEquals(listOf("big", "small", "gone", "gone2"), books.map { it.cloudBookId })
    }

    @Test
    fun `a book without an available ebook is already deleted and has nothing to delete`() {
        val book = groupPreparedAudio(
            files = listOf(epub("pride", status = "deleting"), audio("p1", "pride", 70, status = "deleting")),
            titles = mapOf("pride" to "Pride and Prejudice"),
            covers = mapOf("pride" to "/covers/pride.jpg"),
        ).single()

        assertEquals(false, book.bookInCloud)
        assertTrue(book.removing)
        assertEquals(70, book.removingBytes)
        // The deleted group draws the dashed empty cover, never the device's.
        assertEquals(null, book.coverPath)
    }

    @Test
    fun `available audio of an already deleted book can be deleted and is not being removed`() {
        val book = groupPreparedAudio(
            files = listOf(audio("p1", "pride", 70), audio("p2", "pride", 30, status = "deleting")),
            titles = emptyMap(),
            covers = emptyMap(),
        ).single()

        assertEquals(false, book.bookInCloud)
        assertEquals(listOf("p1"), book.deletableFileIds)
        assertEquals(70, book.deletableBytes)
        assertEquals(30, book.removingBytes)
        assertEquals(false, book.removing)
    }

    @Test
    fun `deleting rows of a live book count as being removed and are not deleted again`() {
        val book = groupPreparedAudio(
            files = listOf(epub("qa"), audio("q1", "qa", 30), audio("q2", "qa", 12, status = "deleting")),
            titles = emptyMap(),
            covers = emptyMap(),
        ).single()

        assertEquals(2, book.chapterCount)
        assertEquals(42, book.bytes)
        assertEquals(listOf("q1"), book.deletableFileIds)
        assertEquals(12, book.removingBytes)
        assertEquals(false, book.removing)
    }

    @Test
    fun `rows are counted as get_storage_usage counts them`() {
        val book = groupPreparedAudio(
            files = listOf(
                epub("qa"),
                audio("ok", "qa", 10),
                // Failed uploads hold no charged bytes, unless their object was counted as an orphan.
                audio("failed", "qa", 99, status = "upload_failed"),
                CloudFileRow("orphan", "qa", PREPARED_AUDIO_MEDIA_TYPE, "upload_failed", 99, orphanObjectCounted = true, orphanObjectBytes = 7),
            ),
            titles = emptyMap(),
            covers = emptyMap(),
        ).single()

        assertEquals(2, book.chapterCount)
        assertEquals(17, book.bytes)
        assertEquals(listOf("ok"), book.deletableFileIds)
    }

    @Test
    fun `a book with no title is left untitled`() {
        val book = groupPreparedAudio(listOf(audio("x", "x-book", 1, status = "deleting")), emptyMap(), emptyMap()).single()

        assertEquals(null, book.title)
    }

    @Test
    fun `ebook rows alone make no list`() {
        assertEquals(emptyList(), groupPreparedAudio(listOf(epub("a"), epub("b")), emptyMap(), emptyMap()))
    }

    @Test
    fun `a server row decodes with the columns the list reads`() {
        val row = Json.decodeFromString<CloudFileRow>(
            """{"id":"f","cloud_book_id":"b","media_type":"tts_prepared_audio","status":"available","size_bytes":5,"orphan_object_counted":false,"orphan_object_bytes":0}""",
        )

        assertEquals(CloudFileRow("f", "b", PREPARED_AUDIO_MEDIA_TYPE, "available", 5), row)
    }

    @Test
    fun `delete calls the per-file delete for every audio row of that book and only that book`() = runTest {
        val books = groupPreparedAudio(
            files = listOf(epub("demons"), audio("d1", "demons", 100), audio("d2", "demons", 50), epub("crossing"), audio("c1", "crossing", 20)),
            titles = emptyMap(),
            covers = emptyMap(),
        )
        val deleted = mutableListOf<String>()

        deletePreparedAudioFiles(books.first { it.cloudBookId == "crossing" }) { deleted += it }
        assertEquals(listOf("c1"), deleted)

        deleted.clear()
        deletePreparedAudioFiles(books.first { it.cloudBookId == "demons" }) { deleted += it }
        assertEquals(listOf("d1", "d2"), deleted)
    }

    @Test
    fun `delete stops at the first file that fails`() = runTest {
        val book = CloudPreparedAudioBook("b", "B", null, 3, 3, true, listOf("1", "2", "3"), 3)
        val deleted = mutableListOf<String>()

        assertFailsWith<IllegalStateException> {
            deletePreparedAudioFiles(book) { id ->
                if (id == "2") error("storage delete failed")
                deleted += id
            }
        }
        assertEquals(listOf("1"), deleted)
    }
}
