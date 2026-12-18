package com.retro99.books.data.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlin.test.assertContentEquals

class AudiobookPlanningTest {

    private fun track(name: String, tags: AudioTags = AudioTags()) = PlannedTrack(name, name, tags)
    private fun order(vararg tracks: PlannedTrack<String>) = orderTracks(tracks.toList()).map { it.item }

    @Test
    fun `file names sort the way a person counts 01 2 10`() {
        assertEquals(
            listOf("01.mp3", "2.mp3", "10.mp3"),
            listOf("10.mp3", "01.mp3", "2.mp3").sortedWith(::naturalCompare),
        )
        assertEquals(listOf("Track 2", "track 10", "Track 11"), listOf("Track 11", "track 10", "Track 2").sortedWith(::naturalCompare))
    }

    @Test
    fun `tracks follow disc then track tags when every file has a track number`() {
        assertEquals(
            listOf("b.mp3", "c.mp3", "a.mp3", "d.mp3"),
            order(
                track("a.mp3", AudioTags(disc = 2, track = 1)),
                track("b.mp3", AudioTags(disc = 1, track = 1)),
                track("c.mp3", AudioTags(disc = 1, track = 2)),
                track("d.mp3", AudioTags(disc = 2, track = 2)),
            ),
        )
    }

    @Test
    fun `a missing disc counts as disc 1 and the track 2 of 12 sorts before track 10 of 12`() {
        assertEquals(
            listOf("x", "y", "z"),
            order(track("z", AudioTags(track = 10, trackTotal = 12)), track("x", AudioTags(track = 2, trackTotal = 12)), track("y", AudioTags(disc = 1, track = 3))),
        )
    }

    @Test
    fun `when one file has no track number all go by file name`() {
        assertEquals(
            listOf("01.mp3", "02.mp3", "10.mp3"),
            order(track("10.mp3", AudioTags(track = 1)), track("01.mp3", AudioTags(track = 3)), track("02.mp3")),
        )
    }

    @Test
    fun `equal track tags keep file name order`() {
        assertEquals(listOf("a2", "a10"), order(track("a10", AudioTags(track = 1)), track("a2", AudioTags(track = 1))))
    }

    @Test
    fun `picked audio files are one book and each m4b is a book of its own`() {
        assertEquals(listOf(listOf("a", "b", "c")), groupPicked(listOf("a" to "1.mp3", "b" to "2.MP3", "c" to "3.flac")))
        assertEquals(listOf(listOf("only")), groupPicked(listOf("only" to "book.m4b")))
        assertEquals(listOf(listOf("m1"), listOf("m2"), listOf("a", "b")), groupPicked(listOf("m1" to "x.m4b", "a" to "1.mp3", "m2" to "y.M4B", "b" to "2.mp3")))
        assertEquals(emptyList(), groupPicked<String>(emptyList()))
    }

    private fun file(name: String, vararg folders: String) = FolderFile(name, folders.toList(), name, 10)

    @Test
    fun `a folder of tracks is one book named for the folder`() {
        val books = groupFolder("My Book", listOf(file("1.mp3"), file("2.mp3")))
        assertEquals(listOf("My Book" to 2), books.map { it.name to it.files.size })
    }

    @Test
    fun `a folder of subfolders is one book per subfolder`() {
        val books = groupFolder("Audiobooks", listOf(file("1.mp3", "Book 10"), file("2.mp3", "Book 10"), file("1.mp3", "Book 2")))
        assertEquals(listOf("Book 2" to 1, "Book 10" to 2), books.map { it.name to it.files.size })
    }

    @Test
    fun `tracks beside subfolders make their own book and CD folders stay in the book around them`() {
        val books = groupFolder(
            "Root",
            listOf(file("loose.mp3"), file("1.mp3", "Saga", "CD 1"), file("1.mp3", "Saga", "CD 2"), file("x.mp3", "Saga", "Disc 3")),
        )
        assertEquals(listOf("Root" to 1, "Saga" to 3), books.map { it.name to it.files.size })
        val saga = books.last()
        assertEquals(listOf("CD 1/1.mp3", "CD 2/1.mp3", "Disc 3/x.mp3"), saga.files.map { saga.relativeName(it) }.sorted())
    }

    @Test
    fun `title falls back from tag to album to folder to file name`() {
        assertEquals("Own Title", deriveBook(listOf(track("a.mp3", AudioTags(title = "Own Title", album = "Album"))), null).title)
        assertEquals("Album", deriveBook(listOf(track("a.mp3", AudioTags(album = "Album"))), null).title)
        assertEquals("My Great Book", deriveBook(listOf(track("My_Great_Book.m4b")), null).title)
        assertEquals("Album Name", deriveBook(listOf(track("1.mp3"), track("2.mp3", AudioTags(album = "Album Name"))), "Folder").title)
        assertEquals("Folder", deriveBook(listOf(track("1.mp3"), track("2.mp3")), "Folder").title)
        assertEquals("Pocahontas", deriveBook(listOf(track("Pocahontas 01.mp3"), track("Pocahontas 02.mp3")), null).title)
        assertEquals("Audiobook", deriveBook(listOf(track("1.mp3"), track("2.mp3")), null).title)
    }

    @Test
    fun `author narrator and series come from the first track that has them`() {
        val book = deriveBook(
            listOf(
                track("1", AudioTags()),
                track("2", AudioTags(artist = "Reader", albumArtist = "Author", composer = "Cast", series = "Saga", seriesPart = "3")),
            ),
            null,
        )
        assertEquals(listOf("Author", "Cast", "Saga", "3"), listOf(book.author, book.narrator, book.series, book.seriesPart))
        assertEquals("Reader", deriveBook(listOf(track("1", AudioTags(artist = "Reader"))), null).author)
        assertNull(deriveBook(listOf(track("1")), null).author)
    }

    @Test
    fun `the cover is the first track's own art or else the image beside the tracks`() = runTest {
        val art = byteArrayOf(1, 2, 3)
        val image = byteArrayOf(9, 9)
        assertContentEquals(art, pickCover(listOf(null, art, byteArrayOf(7)), { image }))
        assertContentEquals(image, pickCover(listOf(null, byteArrayOf()), { image }))
        assertNull(pickCover(listOf(null), { null }))
        assertEquals("cover.jpg", folderCoverName(listOf("01.mp3", "Folder.png", "cover.jpg")))
        assertEquals("Folder.JPG", folderCoverName(listOf("a.mp3", "Folder.JPG")))
        assertNull(folderCoverName(listOf("a.mp3", "booklet.jpg")))
    }

    @Test
    fun `Part folders are separate volumes and never merge into one book`() {
        val books = groupFolder("Root", listOf(file("1.mp3", "Saga", "Part 1"), file("1.mp3", "Saga", "Part 2")))
        assertEquals(listOf("Part 1", "Part 2"), books.map { it.name })
    }

    @Test
    fun `a folder named Disc 1 - Name stays a book of its own and only Disc N folders merge`() {
        val books = groupFolder("Root", listOf(file("a.mp3", "Disc 1 - Name"), file("1.mp3", "Saga", "Disk 2"), file("1.mp3", "Saga", "CD1")))
        assertEquals(listOf("Disc 1 - Name" to 1, "Saga" to 2), books.map { it.name to it.files.size })
    }

    private class Node(val name: String, val children: List<Node> = emptyList(), val directory: Boolean = children.isNotEmpty() || !name.contains('.'))

    private fun walk(root: Node) = walkFolder(root, { it.children }, { it.directory }, { it.name }, { 1L }, { it.endsWith(".mp3") })

    @Test
    fun `a small tree is walked whole and nothing is left out`() {
        val scan = walk(Node("r", listOf(Node("a", listOf(Node("1.mp3"), Node("cover.jpg"))), Node("2.mp3"))))
        assertEquals(2, scan.files.size)
        assertEquals(false, scan.leftOut)
        assertEquals(listOf("a"), scan.covers.keys.single())
    }

    @Test
    fun `a tree of three thousand folders is cut at two thousand and says files were left out`() {
        val scan = walk(Node("r", (1..3000).map { Node("d$it", listOf(Node("1.mp3"))) }))
        assertTrue(scan.files.size <= MAX_FOLDER_DIRS, "files: ${scan.files.size}")
        assertEquals(true, scan.leftOut)
    }

    @Test
    fun `a tree deeper than the limit is cut and says files were left out`() {
        var node = Node("1.mp3")
        repeat(10) { depth -> node = Node("level$depth", listOf(node)) }
        val scan = walk(Node("r", listOf(node)))
        assertEquals(0, scan.files.size)
        assertEquals(true, scan.leftOut)
    }

    @Test
    fun `more than five thousand files are cut and say so`() {
        val scan = walk(Node("r", (1..5500).map { Node("$it.mp3") }))
        assertEquals(MAX_FOLDER_FILES, scan.files.size)
        assertEquals(true, scan.leftOut)
    }
}
