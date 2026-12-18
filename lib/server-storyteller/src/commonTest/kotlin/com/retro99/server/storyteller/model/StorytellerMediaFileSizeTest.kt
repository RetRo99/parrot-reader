package com.retro99.server.storyteller.model

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StorytellerMediaFileSizeTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun parse(media: String) = json.decodeFromString<StorytellerBookApiModel>(
        """{"uuid":"u1","title":"T",$media}""",
    ).toDomain("s1", "http://h")

    @Test
    fun `fileSize names the size of audiobook and ebook`() {
        val book = parse(
            """"audiobook":{"filepath":"/a.zip","fileSize":42,"duration":9.5},""" +
                """"ebook":{"filepath":"/b.epub","fileSize":7}""",
        )
        assertTrue(book.hasAudiobook)
        assertEquals(42L, book.audiobookFileSize)
        assertEquals(7L, book.ebookFileSize)
    }

    @Test
    fun `old size name still works`() {
        val book = parse(""""audiobook":{"filepath":"/a.zip","size":42}""")
        assertTrue(book.hasAudiobook)
        assertEquals(42L, book.audiobookFileSize)
    }

    @Test
    fun `audiobook without any size is treated as no audiobook`() {
        assertFalse(parse(""""audiobook":{"filepath":"/a.zip"}""").hasAudiobook)
    }
}
