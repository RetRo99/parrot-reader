package com.retro99.base.book

import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DropboxChapterRefTest {
    private val book = "0123456789abcdef0123456789abcdef"
    private val order = listOf("OEBPS/cover.xhtml", "OEBPS/emma_ch05.xhtml", "OEBPS/emma_ch06.xhtml")

    @Test
    fun `a reference is the place of the file in the reading order and holds no word of it`() {
        val ref = DropboxChapterRef.of("OEBPS/emma_ch05.xhtml", order)!!

        assertEquals("ch:1/3", ref)
        assertTrue(DropboxChapterRef.isRef(ref))
    }

    @Test
    fun `the same file gives the same reference whatever its fragment or escapes`() {
        assertEquals("ch:1/3", DropboxChapterRef.of("OEBPS/emma_ch05.xhtml#p12", order))
        assertEquals("ch:0/1", DropboxChapterRef.of("OEBPS/a%20b.xhtml", listOf("OEBPS/a b.xhtml")))
        assertEquals("ch:2/3", DropboxChapterRef.of("emma_ch06.xhtml", order), "an href relative to the package folder")
    }

    @Test
    fun `a file the reading order does not hold has no reference`() {
        assertNull(DropboxChapterRef.of("OEBPS/other.xhtml", order))
        assertNull(DropboxChapterRef.of("", order))
        assertNull(DropboxChapterRef.of("OEBPS/emma_ch05.xhtml", emptyList()))
    }

    @Test
    fun `an existing reference is passed through unchanged`() {
        listOf("ch:3/9", DropboxChapterRef.UNKNOWN).forEach { ref ->
            assertEquals(ref, DropboxChapterRef.of(ref, order))
            assertEquals(ref, DropboxChapterRef.of(ref, emptyList()))
        }
    }

    @Test
    fun `a reference resolves to the entry of the reading order it stands for`() {
        assertEquals("OEBPS/emma_ch06.xhtml", DropboxChapterRef.resolve("ch:2/3", order))
        assertNull(DropboxChapterRef.resolve("ch:3/3", order))
        assertNull(DropboxChapterRef.resolve(DropboxChapterRef.UNKNOWN, order))
    }

    @Test
    fun `a reference carries the chapter count and a copy with another count does not resolve it`() {
        assertEquals("ch:1/3", DropboxChapterRef.of("OEBPS/emma_ch05.xhtml", order))
        assertTrue(DropboxChapterRef.isRef("ch:1/3"))
        assertEquals("OEBPS/emma_ch05.xhtml", DropboxChapterRef.resolve("ch:1/3", order))
        // A file replaced in place, or a stale copy, has another reading order: ch:1 would be a wrong but valid chapter.
        assertNull(DropboxChapterRef.resolve("ch:1/4", order))
        assertNull(DropboxChapterRef.resolve("ch:1/2", order))
        assertNull(DropboxChapterRef.resolve("ch:3/3", order))
    }

    @Test
    fun `a reference without the count is refused`() {
        assertFalse(DropboxChapterRef.isRef("ch:1"))
        assertNull(DropboxChapterRef.resolve("ch:1", order))
        assertFalse(DropboxChapterRef.isRef("ch:1/0"))
        assertFalse(DropboxChapterRef.isRef("ch:1/"))
    }

    @Test
    fun `an old plain href and an empty one and look-alikes are no reference`() {
        listOf("OEBPS/ch05.xhtml", "", "ch:", "ch:01", "ch:1234567", "ch:-1", "ch:abc", "ch5.xhtml").forEach { href ->
            assertFalse(DropboxChapterRef.isRef(href), href)
        }
        assertFalse(DropboxChapterRef.isRef(null))
    }

    @Test
    fun `the file of a stored place is its path or the entry its reference stands for`() {
        assertEquals("OEBPS/emma_ch05.xhtml#p3", DropboxChapterRef.fileOf("OEBPS/emma_ch05.xhtml#p3", emptyList()))
        assertEquals("OEBPS/emma_ch06.xhtml", DropboxChapterRef.fileOf("ch:2/3", order))
        assertNull(DropboxChapterRef.fileOf("ch:9/3", order))
        assertNull(DropboxChapterRef.fileOf(DropboxChapterRef.UNKNOWN, order))
    }
}
