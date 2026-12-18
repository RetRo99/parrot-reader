package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DropboxPreparedLayoutTest {
    private val fileHash = "ab".repeat(32)
    private val book = DropboxPreparedLayout.bookKey(fileHash)
    private val chapter = TtsPreparedChapterArchive().chapterHash("OEBPS/chapter-1.xhtml")
    private val settingsHash = TtsPreparedChapterArchive().settingsHash(PreparedVoiceSettings("af_heart", "v1", 1f, 1f))

    /** The Run 1 guard (DropboxApi.requireParrotPath), repeated: this module cannot see lib/server-dropbox. */
    private fun insideGuard(path: String): Boolean {
        val lower = path.lowercase()
        val parts = lower.removePrefix("/").split('/')
        return (lower == "/parrot/prepared audio" || lower.startsWith("/parrot/prepared audio/")) &&
            parts.none { it.isEmpty() || it == "." || it == ".." }
    }

    @Test fun `the book key is the first 32 hex of the file hash`() {
        assertEquals("ab".repeat(16), book)
        assertFailsWith<IllegalArgumentException> { DropboxPreparedLayout.bookKey("not hex") }
        assertFailsWith<IllegalArgumentException> { DropboxPreparedLayout.bookKey("") }
    }

    @Test fun `layout names for one book and two voices`() {
        val other = TtsPreparedChapterArchive().settingsHash(PreparedVoiceSettings("bm_george", "v1", 1f, 1f))
        assertEquals("/Parrot/Prepared audio/${"ab".repeat(16)}", DropboxPreparedLayout.bookFolder(book))
        assertEquals("/Parrot/Prepared audio/$book/book.json", DropboxPreparedLayout.bookJsonPath(book))
        assertEquals(
            "/Parrot/Prepared audio/$book/$chapter-$settingsHash.parrotaudio",
            DropboxPreparedLayout.archivePath(book, chapter, settingsHash),
        )
        assertEquals(
            "/Parrot/Prepared audio/$book/$chapter-$settingsHash.json",
            DropboxPreparedLayout.sidecarPath(book, chapter, settingsHash),
        )
        assertTrue(settingsHash != other, "a different voice is a different hash")
        assertTrue(
            DropboxPreparedLayout.archivePath(book, chapter, settingsHash) !=
                DropboxPreparedLayout.archivePath(book, chapter, other),
        )
    }

    @Test fun `a different speed is a different file name`() {
        val slow = TtsPreparedChapterArchive().settingsHash(PreparedVoiceSettings("af_heart", "v1", 0.8f, 1f))
        assertTrue(slow != settingsHash)
    }

    @Test fun `every path is plain ASCII and inside the Run 1 guard`() {
        val paths = listOf(
            DropboxPreparedLayout.bookFolder(book),
            DropboxPreparedLayout.bookJsonPath(book),
            DropboxPreparedLayout.archivePath(book, chapter, settingsHash),
            DropboxPreparedLayout.sidecarPath(book, chapter, settingsHash),
        )
        for (path in paths) {
            assertTrue(path.all { it.code in 32..126 }, "ASCII only: $path")
            assertTrue(insideGuard(path), path)
            assertTrue(path.length < 200, path)
        }
    }

    @Test fun `only archive sidecar and book json paths count as files`() {
        assertTrue(DropboxPreparedLayout.isFilePath(DropboxPreparedLayout.bookJsonPath(book)))
        assertTrue(DropboxPreparedLayout.isFilePath(DropboxPreparedLayout.archivePath(book, chapter, settingsHash)))
        assertTrue(DropboxPreparedLayout.isFilePath(DropboxPreparedLayout.sidecarPath(book, chapter, settingsHash)))
    }

    @Test fun `the bare root and a book folder are never a file path`() {
        for (bad in listOf(
            "/Parrot/Prepared audio",
            "/Parrot/Prepared audio/",
            "/parrot/prepared audio",
            DropboxPreparedLayout.bookFolder(book),
            DropboxPreparedLayout.bookFolder(book) + "/",
            "/Parrot",
            "/",
            "",
            "/Parrot/Prepared audio/$book/..",
            "/Parrot/Prepared audio/$book/../$book/book.json",
            "/Parrot/Prepared audio/$book/notes.txt",
            "/Parrot/Prepared audio/short/book.json",
            "/Books/$book/book.json",
        )) {
            assertFalse(DropboxPreparedLayout.isFilePath(bad), "must not be a file path: '$bad'")
        }
    }

    @Test fun `a bad book key or hash cannot build a path that falls back to a folder`() {
        for (key in listOf("", "..", "x", "AB".repeat(16), "ab".repeat(15))) {
            assertFailsWith<IllegalArgumentException> { DropboxPreparedLayout.bookFolder(key) }
            assertFailsWith<IllegalArgumentException> { DropboxPreparedLayout.bookJsonPath(key) }
            assertFailsWith<IllegalArgumentException> { DropboxPreparedLayout.archivePath(key, chapter, settingsHash) }
        }
        assertFailsWith<IllegalArgumentException> { DropboxPreparedLayout.archivePath(book, "", settingsHash) }
        assertFailsWith<IllegalArgumentException> { DropboxPreparedLayout.sidecarPath(book, chapter, "../x") }
    }
}
