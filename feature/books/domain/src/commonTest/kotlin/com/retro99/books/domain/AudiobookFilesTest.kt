package com.retro99.books.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudiobookFilesTest {

    @Test
    fun `every audio format the players open is recognised by its extension in any case`() {
        listOf("a.mp3", "b.M4B", "c.m4a", "d.mp4", "e.aac", "f.opus", "g.ogg", "h.oga", "i.flac", "j.wav", "k.aiff", "l.Aif")
            .forEach { name -> assertTrue(isAudioFileName(name), name) }
    }

    @Test
    fun `books and files with no extension are not audio`() {
        listOf("book.epub", "scan.pdf", "comic.cbz", "notes", "mp3", "cover.jpg").forEach { name -> assertFalse(isAudioFileName(name), name) }
    }

    @Test
    fun `the picker offers exactly these audio extensions`() {
        assertEquals(setOf("mp3", "m4b", "m4a", "mp4", "aac", "opus", "ogg", "oga", "flac", "wav", "aiff", "aif"), AUDIO_EXTENSIONS.toSet())
    }
}
