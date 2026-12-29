package com.retro99.server.webdav

import com.retro99.opds.implementation.ParserFactory
import com.retro99.server.api.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebdavListingTest {
    private class Page(val url: String) : CatalogueTarget
    private val mapper = WebdavListingMapper(ParserFactory.urlResolver()) { Page(it) }
    private val status = CatalogueFetchStatus(0, fromCache = false, crossOriginPrivateNetwork = false)
    private val base = "https://cloud.example/remote.php/dav/files/rok/Books/"

    private fun folder(href: String, name: String? = null) = WebdavEntry(href, true, name, null, null, null)
    private fun file(href: String, size: Long? = 10) = WebdavEntry(href, false, null, size, null, null)
    private fun map(vararg entries: WebdavEntry, url: String = base, root: Boolean = false) =
        mapper.map(url, "My cloud", root, entries.toList(), status)
    private fun CataloguePublication.name() = title.translations.getValue("und")

    @Test fun `the folder itself is not listed and gives the page its title`() {
        val page = map(folder("/remote.php/dav/files/rok/Books/", "Books"), file("/remote.php/dav/files/rok/Books/a.epub"))
        assertEquals("Books", page.metadata.title.translations.getValue("und"))
        assertEquals(listOf("a"), page.publications.map { it.name() })
        assertTrue(page.navigation.isEmpty())
    }

    @Test fun `the server's own page is titled with the server's name`() {
        val page = map(folder("/remote.php/dav/files/rok/Books/", "Books"), root = true)
        assertEquals("My cloud", page.metadata.title.translations.getValue("und"))
    }

    @Test fun `the folder is found whether or not the address ends in a slash`() {
        val page = map(folder("/remote.php/dav/files/rok/Books/"), file("/remote.php/dav/files/rok/Books/a.epub"), url = base.trimEnd('/'))
        assertEquals(1, page.publications.size)
        assertTrue(page.navigation.isEmpty())
    }

    @Test fun `folders come first then files each in name order`() {
        val page = map(
            folder("/remote.php/dav/files/rok/Books/"),
            file("/remote.php/dav/files/rok/Books/b.epub"), file("/remote.php/dav/files/rok/Books/A.pdf"),
            folder("/remote.php/dav/files/rok/Books/zeta/"), folder("/remote.php/dav/files/rok/Books/Alpha/"),
        )
        assertEquals(listOf("Alpha", "zeta"), page.navigation.map { it.name() })
        assertEquals(listOf("A", "b"), page.publications.map { it.name() })
    }

    @Test fun `a folder opens another page and a file is a download with its size`() {
        val page = map(folder("/remote.php/dav/files/rok/Books/"), folder("/remote.php/dav/files/rok/Books/Sci%20Fi/"), file("/remote.php/dav/files/rok/Books/Moby%20Dick.epub", 2048))
        val sub = page.navigation.single()
        assertEquals("Sci Fi", sub.name())
        val link = assertNotNull(sub.pageLink())
        assertEquals("https://cloud.example/remote.php/dav/files/rok/Books/Sci%20Fi/", link.resolvedHref)
        assertEquals("https://cloud.example/remote.php/dav/files/rok/Books/Sci%20Fi/", (link.target as Page).url)
        val book = page.publications.single()
        assertEquals("Moby Dick", book.name())
        val choice = book.acquisitionChoices.single()
        assertEquals("application/epub+zip", choice.link.mediaType?.let { "${it.type}/${it.subtype}" })
        assertEquals(2048L, choice.link.lengthBytes)
        assertEquals("https://cloud.example/remote.php/dav/files/rok/Books/Moby%20Dick.epub", (choice.action as CatalogueAcquisitionAction.Download).link.resolvedHref)
        assertEquals("https://cloud.example/remote.php/dav/files/rok/Books/Moby%20Dick.epub", book.identity.value)
    }

    @Test fun `the same book formats as the file picker are listed`() {
        val page = map(
            folder("/remote.php/dav/files/rok/Books/"),
            file("/remote.php/dav/files/rok/Books/a.epub"), file("/remote.php/dav/files/rok/Books/b.PDF"), file("/remote.php/dav/files/rok/Books/c.cbz"),
            file("/remote.php/dav/files/rok/Books/d.mobi"), file("/remote.php/dav/files/rok/Books/e.fb2.zip"),
            file("/remote.php/dav/files/rok/Books/f.docx"), file("/remote.php/dav/files/rok/Books/notes.txt"),
            file("/remote.php/dav/files/rok/Books/photo.jpg"), file("/remote.php/dav/files/rok/Books/noextension"),
        )
        assertEquals(listOf("a", "b", "c", "d", "e.fb2", "f", "notes"), page.publications.map { it.name() })
        assertEquals("x-mobipocket-ebook", page.publications[3].acquisitionChoices.single().link.mediaType?.subtype)
    }

    @Test fun `an entry on another host is dropped`() {
        val page = map(folder("/remote.php/dav/files/rok/Books/"), file("https://evil.example/remote.php/dav/files/rok/Books/a.epub"), file("/remote.php/dav/files/rok/Books/ok.epub"))
        assertEquals(listOf("ok"), page.publications.map { it.name() })
    }

    @Test fun `an absolute URL for an entry on the same host is kept`() {
        val page = map(folder("/remote.php/dav/files/rok/Books/"), file("https://cloud.example/remote.php/dav/files/rok/Books/a.epub"))
        assertEquals(1, page.publications.size)
    }

    @Test fun `an empty folder is an empty page`() {
        val page = map(folder("/remote.php/dav/files/rok/Books/"))
        assertTrue(page.publications.isEmpty() && page.navigation.isEmpty())
        assertNull(page.search)
    }

    @Test fun `numbers in names are ordered as numbers`() {
        val page = map(
            folder("/remote.php/dav/files/rok/Books/"),
            file("/remote.php/dav/files/rok/Books/Chapter%2010.epub"), file("/remote.php/dav/files/rok/Books/Chapter%202.epub"),
            file("/remote.php/dav/files/rok/Books/Chapter%201.epub"),
        )
        assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 10"), page.publications.map { it.name() })
    }

    @Test fun `a hash or a question mark in a name the server did not encode stays part of the name`() {
        val page = map(folder("/remote.php/dav/files/rok/Books/"), file("/remote.php/dav/files/rok/Books/Part #1?.epub"))
        val book = page.publications.single()
        assertEquals("Part #1?", book.name())
        val link = book.acquisitionChoices.single().link
        assertTrue(link.resolvedHref!!.endsWith("%231%3F.epub"), link.resolvedHref)
    }

    // QA-BUG-0633: a folder of audio tracks is one audiobook.
    private val dir = "/remote.php/dav/files/rok/Books/"

    @Test fun `a folder with two or more audio tracks is one audiobook`() {
        val page = map(folder(dir, "Pocahontas"), file("${dir}02.mp3", 200), file("${dir}01.mp3", 100), file("${dir}10.mp3", 50))
        val book = page.publications.single()
        assertEquals("Pocahontas", book.name())
        assertEquals(base, book.identity.value)
        val choice = book.acquisitionChoices.single()
        assertEquals(base, (choice.action as CatalogueAcquisitionAction.Download).link.resolvedHref)
        assertEquals("audio/mpeg", choice.link.mediaType?.let { "${it.type}/${it.subtype}" })
        assertEquals(350L, choice.link.lengthBytes)
    }

    // QA-BUG-2118: accented and non-Latin names and a percent sign in a name.
    @Test fun `track names with accents non-Latin letters and a percent sign keep their address and are ordered by the decoded name`() {
        val entries = listOf(
            file("${dir}02%20%C4%8Dez.mp3"), file("${dir}01%20%D0%B0.mp3"), file("${dir}03%20100%25.mp3"), file("${dir}10%20%C3%A9.mp3"),
            // A raw path sort puts the percent escape first. The decoded name follows z.
            file("${dir}%C3%A9%20finale.mp3"), file("${dir}z%20opening.mp3"),
        )
        val tracks = mapper.tracks(base, entries)
        assertEquals(
            listOf("01 \u0430.mp3", "02 \u010Dez.mp3", "03 100%.mp3", "10 \u00E9.mp3", "z opening.mp3", "\u00E9 finale.mp3"),
            tracks.map { it.name },
        )
        assertEquals("https://cloud.example${dir}03%20100%25.mp3", tracks[2].url)
        val page = map(folder(dir), *entries.toTypedArray())
        assertEquals("Books", page.publications.single().name())
    }

    @Test fun `the audiobook is named by the folder's address when the server gave no name`() {
        val page = map(folder(dir), file("${dir}1.mp3"), file("${dir}2.mp3"))
        assertEquals("Books", page.publications.single().name())
    }

    @Test fun `the size of the audiobook is unknown when a track has none`() {
        val page = map(folder(dir), file("${dir}1.mp3", 100), file("${dir}2.mp3", null))
        assertNull(page.publications.single().acquisitionChoices.single().link.lengthBytes)
    }

    @Test fun `a folder with one audio track lists the file as a book of its own`() {
        val page = map(folder(dir, "Single"), file("${dir}only.mp3", 100))
        val book = page.publications.single()
        assertEquals("only", book.name())
        assertEquals("https://cloud.example${dir}only.mp3", book.identity.value)
    }

    @Test fun `a folder with audio tracks and an ebook lists every file on its own`() {
        val page = map(folder(dir), file("${dir}1.mp3"), file("${dir}2.mp3"), file("${dir}book.epub"))
        assertEquals(listOf("1", "2", "book"), page.publications.map { it.name() })
    }

    @Test fun `an fb2 zip beside audio tracks stays a book on the shelf`() {
        val page = map(folder(dir), file("${dir}1.mp3"), file("${dir}2.mp3"), file("${dir}book.FB2.ZIP"))
        assertEquals(listOf("1", "2", "book.FB2"), page.publications.map { it.name() })
    }

    @Test fun `an off origin fb2 zip leaves the local audiobook grouped`() {
        val page = map(folder(dir, "Saga"), file("${dir}1.mp3"), file("${dir}2.mp3"), file("https://other.example/book.fb2.zip"))
        assertEquals(listOf("Saga"), page.publications.map { it.name() })
    }

    @Test fun `sub-folders of an audiobook folder stay navigation and the tracks are one book`() {
        val page = map(folder(dir, "Saga"), folder("${dir}Extras/"), file("${dir}1.mp3"), file("${dir}2.mp3"))
        assertEquals(listOf("Extras"), page.navigation.map { it.name() })
        assertEquals(listOf("Saga"), page.publications.map { it.name() })
    }

    @Test fun `a folder of folders is navigation only`() {
        val page = map(folder(dir), folder("${dir}One/"), folder("${dir}Two/"))
        assertEquals(listOf("One", "Two"), page.navigation.map { it.name() })
        assertTrue(page.publications.isEmpty())
    }

    @Test fun `files that are not audio do not count as tracks`() {
        val one = map(folder(dir, "Pics"), file("${dir}1.mp3"), file("${dir}cover.jpg"), file("${dir}notes.txt"))
        assertEquals(listOf("1", "notes"), one.publications.map { it.name() })
        val two = map(folder(dir, "Tracks"), file("${dir}1.mp3"), file("${dir}2.flac"), file("${dir}cover.jpg"), file("${dir}notes.txt"))
        assertEquals(listOf("notes", "Tracks"), two.publications.map { it.name() })
    }

    @Test fun `an author folder of several m4b files lists every file on its own`() {
        val page = map(folder(dir, "Author"), file("${dir}b.m4b", 200), file("${dir}a.m4b", 100))
        assertEquals(listOf("a", "b"), page.publications.map { it.name() })
        assertEquals("https://cloud.example${dir}a.m4b", page.publications.first().identity.value)
    }

    @Test fun `an m4b next to other audio files keeps every file on its own`() {
        val page = map(folder(dir, "Mixed"), file("${dir}1.mp3"), file("${dir}2.mp3"), file("${dir}whole.m4b"))
        assertEquals(listOf("1", "2", "whole"), page.publications.map { it.name() })
    }

    @Test fun `an audiobook folder is named by the folder's last segment when the listing omits the folder itself`() {
        val page = map(file("${dir}My%20Saga/1.mp3"), file("${dir}My%20Saga/2.mp3"), url = "https://cloud.example${dir}My%20Saga/")
        assertEquals("My Saga", page.publications.single().name())
        assertEquals("My Saga", page.metadata.title.translations.getValue("und"))
    }

    @Test fun `the server root with tracks is titled with the server's name`() {
        val page = map(folder("/remote.php/dav/files/rok/", "rok"), file("/remote.php/dav/files/rok/1.mp3"), file("/remote.php/dav/files/rok/2.mp3"), url = "https://cloud.example/remote.php/dav/files/rok/", root = true)
        assertEquals("My cloud", page.publications.single().name())
    }
}

private fun CataloguePublication.pageLink() = links.firstOrNull { it.target != null }
