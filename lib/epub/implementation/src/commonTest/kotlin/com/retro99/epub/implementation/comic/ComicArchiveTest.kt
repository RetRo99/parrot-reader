package com.retro99.epub.implementation.comic

import com.retro99.epub.api.ComicBook
import com.retro99.epub.implementation.check.ByteArraySource
import com.retro99.epub.implementation.check.EpubFileCheckerImpl
import com.retro99.epub.implementation.check.TestEntry
import com.retro99.epub.implementation.check.TestEpub
import com.retro99.epub.implementation.check.TestZip
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ComicArchiveTest {

    private suspend fun read(bytes: ByteArray): ComicBook? =
        EpubFileCheckerImpl().apply { openSource = { ByteArraySource(bytes) } }.readComic("comic.cbz")

    private fun page(name: String) = TestEntry(name, "picture $name")

    @Test
    fun `pages sort naturally with numbers compared by value`() {
        assertEquals(
            listOf("1.jpg", "2.jpg", "10.jpg"),
            comicPages(listOf("10.jpg", "2.jpg", "1.jpg")),
        )
    }

    @Test
    fun `folders sort naturally and before the pages inside a later folder`() {
        assertEquals(
            listOf("ch2/p1.png", "ch2/p10.png", "ch10/p2.png", "ch10/p3.png"),
            comicPages(listOf("ch10/p3.png", "ch2/p10.png", "ch10/p2.png", "ch2/p1.png")),
        )
    }

    @Test
    fun `mixed case sorts as one and extensions match in any case`() {
        assertEquals(
            listOf("a/Page1.JPG", "A/page2.jpg", "a/PAGE3.png"),
            comicPages(listOf("a/PAGE3.png", "A/page2.jpg", "a/Page1.JPG")),
        )
    }

    @Test
    fun `leading zeros sort with their value`() {
        assertEquals(listOf("p001.jpg", "p2.jpg", "p010.jpg"), comicPages(listOf("p010.jpg", "p2.jpg", "p001.jpg")))
    }

    @Test
    fun `macOS folders hidden files folders and non pictures are skipped`() {
        assertEquals(
            listOf("pages/1.jpg"),
            comicPages(
                listOf(
                    "pages/",
                    "__MACOSX/pages/._1.jpg",
                    "pages/.hidden.jpg",
                    ".thumbs/0.jpg",
                    "pages/Thumbs.db",
                    "ComicInfo.xml",
                    "pages/1.jpg",
                    "readme.txt",
                ),
            ),
        )
    }

    @Test
    fun `ComicInfo gives title series number writer and the manga direction`() {
        val info = parseComicInfo(
            """<?xml version="1.0"?>
<ComicInfo xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
  <Title>The Lantern &amp; the Ferry</Title>
  <Series>Harbour Tales</Series>
  <Number>3</Number>
  <Writer> Ana Novak </Writer>
  <Summary>Not read</Summary>
  <Manga>YesAndRightToLeft</Manga>
  <Penciller></Penciller>
</ComicInfo>""",
        )
        assertEquals(
            mapOf(
                "Title" to "The Lantern & the Ferry",
                "Series" to "Harbour Tales",
                "Number" to "3",
                "Writer" to "Ana Novak",
                "Manga" to "YesAndRightToLeft",
            ),
            info,
        )
    }

    @Test
    fun `a comic reads its pages ComicInfo and the first page as cover`() = runTest {
        val info = "<ComicInfo><Title>Ferry</Title><Writer>Ana</Writer><Manga>YesAndRightToLeft</Manga></ComicInfo>"
        val comic = assertNotNull(
            read(
                TestZip.build(
                    listOf(
                        page("p10.jpg"),
                        TestEntry("ComicInfo.xml", info, deflated = true),
                        TestEntry("p2.jpg", "second page", deflated = true),
                        page("p1.jpg"),
                    ),
                ),
            ),
        )
        assertEquals(listOf("p1.jpg", "p2.jpg", "p10.jpg"), comic.pages)
        assertEquals("Ferry", comic.title)
        assertEquals("Ana", comic.writer)
        assertNull(comic.series)
        assertTrue(comic.rightToLeft)
        assertContentEquals("picture p1.jpg".encodeToByteArray(), comic.cover)
    }

    @Test
    fun `a comic without ComicInfo has no title and turns left to right`() = runTest {
        val comic = assertNotNull(read(TestZip.build(listOf(page("1.png")))))
        assertNull(comic.title)
        assertFalse(comic.rightToLeft)
    }

    @Test
    fun `an open comic reads one page at a time in natural order`() = runTest {
        val bytes = TestZip.build(listOf(page("10.jpg"), page("2.jpg"), page("1.jpg")))
        val comic = assertNotNull(EpubFileCheckerImpl().apply { openSource = { ByteArraySource(bytes) } }.openComic("comic.cbz"))
        comic.use {
            assertEquals(listOf("1.jpg", "2.jpg", "10.jpg"), it.pages)
            assertContentEquals("picture 10.jpg".encodeToByteArray(), it.page(2))
            assertNull(it.page(3))
        }
    }

    @Test
    fun `a non comic does not open`() = runTest {
        val bytes = TestZip.build(listOf(TestEntry("readme.txt", "no pages")))
        assertNull(EpubFileCheckerImpl().apply { openSource = { ByteArraySource(bytes) } }.openComic("comic.cbz"))
    }

    @Test
    fun `an archive with no pictures is refused`() = runTest {
        assertNull(read(TestZip.build(listOf(TestEntry("readme.txt", "no pages"), TestEntry("__MACOSX/1.jpg", "x")))))
    }

    @Test
    fun `an encrypted entry is refused`() = runTest {
        assertNull(read(TestZip.build(listOf(page("1.jpg"), TestEntry("2.jpg", "secret".encodeToByteArray(), flags = 1)))))
    }

    @Test
    fun `an archive claiming far more than it can hold is refused as a zip bomb`() = runTest {
        val bomb = TestEntry("2.jpg", "tiny".encodeToByteArray(), claimedUncompressedSize = 200L * 1024 * 1024)
        assertNull(read(TestZip.build(listOf(page("1.jpg"), bomb))))
    }

    @Test
    fun `an EPUB a non ZIP and a missing file are not comics`() = runTest {
        assertNull(read(TestEpub.valid()))
        assertNull(read("%PDF-1.7 not a zip".encodeToByteArray()))
        assertNull(EpubFileCheckerImpl().apply { openSource = { null } }.readComic("gone.cbz"))
    }
}
