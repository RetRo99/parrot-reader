package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DropboxPreparedSidecarTest {
    private val keys = listOf("It was a dark night.", "Nobody came!", "The end.")
    private val sidecar = DropboxPreparedSidecar(
        formatVersion = DROPBOX_SIDECAR_VERSION,
        chapterTextHash = chapterTextHash(keys),
        settings = PreparedVoiceSettings("af_heart", "v1", 1.25f, 1f, language = "de"),
        voice = "Heart",
        size = 16_000_000,
        sha256 = "d".repeat(64),
    )

    @Test fun `a sidecar survives a round trip`() {
        assertEquals(sidecar, DropboxPreparedSidecar.decode(sidecar.encode()))
    }

    @Test fun `the sidecar json carries the agreed fields and no href or title`() {
        val text = sidecar.encode().decodeToString()
        for (field in listOf("formatVersion", "chapterTextHash", "settings", "voice", "size", "sha256")) {
            assertEquals(true, text.contains("\"$field\""), field)
        }
        assertEquals(false, text.contains("xhtml"))
    }

    @Test fun `the text hash is a sha256 of the ordered key list`() {
        assertEquals(64, chapterTextHash(keys).length)
        assertEquals(chapterTextHash(keys), chapterTextHash(keys.toList()))
        assertNotEquals(chapterTextHash(keys), chapterTextHash(keys.reversed()), "order matters")
        assertNotEquals(chapterTextHash(keys), chapterTextHash(keys.dropLast(1)))
        assertNotEquals(chapterTextHash(listOf(keys[0] + "\n" + keys[1])), chapterTextHash(listOf(keys[0], keys[1])))
        // Pinned, so a change to the hash (which strands every file in every Dropbox) shows up here.
        assertEquals("76d25e54b6fd4c829bbc6a670a0b8d1c6c657e395928e838838c06077b741f8a", chapterTextHash(keys))
    }

    @Test fun `a newer format version is ignored`() {
        val newer = sidecar.copy(formatVersion = DROPBOX_SIDECAR_VERSION + 1).encode()
        assertNull(DropboxPreparedSidecar.decode(newer))
    }

    @Test fun `junk and unknown extra fields`() {
        assertNull(DropboxPreparedSidecar.decode("not json".encodeToByteArray()))
        assertNull(DropboxPreparedSidecar.decode("{}".encodeToByteArray()))
        val extra = sidecar.encode().decodeToString().replaceFirst("{", "{\"future\":1,")
        assertEquals(sidecar, DropboxPreparedSidecar.decode(extra.encodeToByteArray()))
    }

    private fun valid(h: String = "a".repeat(64), sha: String = "b".repeat(64), size: Long = 5) =
        sidecar.copy(chapterTextHash = h, sha256 = sha, size = size).encode()

    @Test fun `bad hashes or a negative size are refused on decode`() {
        assertEquals(true, DropboxPreparedSidecar.decode(valid()) != null)
        assertNull(DropboxPreparedSidecar.decode(valid(h = "a".repeat(63))))
        assertNull(DropboxPreparedSidecar.decode(valid(h = "A".repeat(64))))
        assertNull(DropboxPreparedSidecar.decode(valid(sha = "g".repeat(64))))
        assertNull(DropboxPreparedSidecar.decode(valid(sha = "")))
        assertNull(DropboxPreparedSidecar.decode(valid(size = -1)))
    }

    @Test fun `the text hash is over the sentences the playback splitter makes`() {
        val block = "It was a dark night. Nobody came! The end."
        val texts = com.retro99.reader.ui.navigator.splitSentences(block).map { block.substring(it.start, it.end) }
        assertEquals(keys, texts)
        assertEquals(chapterTextHash(keys), chapterTextHash(texts))
    }

    @Test fun `the dropbox text hash is over the texts playback speaks`() {
        val long = "word ".repeat(80).trim() + "."
        val xhtml = """<?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml"><head><title>t</title></head>
            <body><p>Short   one.   And   $long  Tail   here.</p></body></html>"""
        val spoken = com.retro99.reader.ui.navigator.headlessChapterSentenceTexts(xhtml)
        assertTrue(spoken.any { it.length <= 280 } && spoken.size > 3, "chunked: $spoken")
        assertEquals(chapterTextHash(spoken), dropboxChapterTextHash(xhtml))
        val block = "Short one. And $long Tail here."
        val raw = com.retro99.reader.ui.navigator.splitSentences(block).map { block.substring(it.start, it.end) }
        assertNotEquals(chapterTextHash(raw), dropboxChapterTextHash(xhtml))
    }
}
