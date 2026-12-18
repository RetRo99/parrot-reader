package com.retro99.epub.implementation

import com.retro99.epub.api.isNarratedEpub
import kotlin.test.Test
import kotlin.test.assertEquals

class EpubNarrationTest {

    // Known vectors: what Android's import (ReadiumPublicationExt.hasMediaOverlays) answered, so stored types stay.
    @Test
    fun `books typed before keep their type`() {
        val cases = listOf(
            Triple(null, listOf("application/xhtml+xml", "image/jpeg"), listOf("ch1.xhtml", "cover.jpg")) to false,
            Triple(0.0, listOf("application/xhtml+xml"), listOf("ch1.xhtml")) to false,
            Triple(12.5, listOf("application/xhtml+xml"), listOf("ch1.xhtml")) to true,
            Triple(null, listOf("audio/mpeg"), listOf("a.mp3")) to true,
            Triple(null, listOf("audio/mp4"), listOf("a.m4a")) to true,
            Triple(null, listOf("application/smil+xml"), listOf("ch1.xml")) to true,
            Triple(null, listOf("application/octet-stream"), listOf("ch1.smil")) to true,
        )
        cases.forEach { (input, expected) ->
            assertEquals(expected, isNarratedEpub(input.first, input.second, input.third), "$input")
        }
    }

    @Test
    fun `wav opus flac and webm audio is narrated everywhere`() {
        listOf("audio/wav", "audio/opus", "audio/flac", "audio/webm", "audio/x-m4a", "Audio/OGG").forEach { type ->
            assertEquals(true, isNarratedEpub(null, listOf(type), listOf("a")), type)
        }
    }
}
