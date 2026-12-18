package com.retro99.reader.ui.audiobook

import kotlin.test.Test
import kotlin.test.assertEquals

class AudiobookStreamTest {

    @Test
    fun `each file of an Audiobookshelf book streams with the token in its address`() {
        val urls = audiobookStreamUrls(
            baseUrl = "http://localhost:13378/",
            filepaths = "/api/items/b1/file/173|/api/items/b1/file/175",
            token = "abc.def_1",
        )
        assertEquals(
            listOf(
                "http://localhost:13378/api/items/b1/file/173?token=abc.def_1",
                "http://localhost:13378/api/items/b1/file/175?token=abc.def_1",
            ),
            urls,
        )
    }

    @Test
    fun `a single file and a path with its own query keep their order and get the token added`() {
        assertEquals(listOf("https://abs.example/sub/api/items/b1/file/9?x=1&token=t%2Bk%3D"),
            audiobookStreamUrls("https://abs.example/sub", "api/items/b1/file/9?x=1|", "t+k="))
    }

    @Test
    fun `streamed tracks are named by number as downloaded ones are`() {
        assertEquals(listOf("01", "02", "03"), streamedTrackTitles(3))
        assertEquals("100", streamedTrackTitles(100).last())
    }
}
