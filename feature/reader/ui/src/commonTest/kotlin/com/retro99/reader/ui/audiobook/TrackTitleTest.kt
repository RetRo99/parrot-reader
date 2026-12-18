package com.retro99.reader.ui.audiobook

import kotlin.test.Test
import kotlin.test.assertEquals

class TrackTitleTest {
    @Test
    fun `a track named only by its number has no title of its own`() {
        assertEquals("", trackTitleFromFileName("0001.mp3"))
        assertEquals("", trackTitleFromFileName("12.m4a"))
    }

    @Test
    fun `a track keeps the words of its file name after the number`() {
        assertEquals("The Door", trackTitleFromFileName("07 The Door.mp3"))
        assertEquals("Intro", trackTitleFromFileName("01-Intro.mp3"))
        assertEquals("Chapter One", trackTitleFromFileName("Chapter One.m4a"))
    }

    @Test
    fun `a year-like or decimal name is a title and not a track number`() {
        assertEquals("1984", trackTitleFromFileName("1984.mp3"))
        assertEquals("3.5 Notes", trackTitleFromFileName("3.5 Notes.mp3"))
        assertEquals("2001 A Space Odyssey", trackTitleFromFileName("2001 A Space Odyssey.mp3"))
    }
}
