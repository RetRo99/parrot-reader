package com.retro99.books.data

import com.retro99.books.data.transfer.copyIntoStore
import com.retro99.books.data.transfer.moveIntoStore
import com.retro99.books.data.transfer.sweepStaleParts
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0187 round 3: a move into the library that cannot rename (another disk) copies, checks, then deletes. */
class MoveIntoStoreTest {
    private val root = Files.createTempDirectory("move-into-store").toFile()
    private val noRename: (File, File) -> Boolean = { _, _ -> false }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `an audiobook folder that cannot be renamed is copied whole and then deleted`() {
        // Given
        val source = File(root, "ebooks/book_audiobook").apply { mkdirs() }
        (1..3).forEach { n -> File(source, "0$n").writeBytes(ByteArray(10 + n) { n.toByte() }) }
        val destination = File(root, "library/book_audiobook")

        // When
        moveIntoStore(source, destination, noRename)

        // Then
        assertEquals(listOf("01", "02", "03"), destination.list()!!.sorted())
        (1..3).forEach { n -> assertContentEquals(ByteArray(10 + n) { n.toByte() }, File(destination, "0$n").readBytes()) }
        assertFalse(source.exists())
    }

    @Test
    fun `a single file that cannot be renamed is copied and then deleted`() {
        val source = File(root, "ebooks/book_ebook.epub").apply { parentFile.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        val destination = File(root, "library/book_ebook.epub")

        moveIntoStore(source, destination, noRename)

        assertContentEquals(byteArrayOf(1, 2, 3), destination.readBytes())
        assertFalse(source.exists())
    }

    @Test
    fun `an empty folder left by an earlier copy is replaced`() {
        val source = File(root, "ebooks/book_audiobook").apply { mkdirs() }
        File(source, "01").writeBytes(byteArrayOf(5))
        val destination = File(root, "library/book_audiobook").apply { mkdirs() }

        moveIntoStore(source, destination, noRename)

        assertTrue(File(destination, "01").isFile)
        assertFalse(source.exists())
    }

    @Test
    fun `a rename needs no free space and a copy without room fails and keeps the source`() {
        val source = File(root, "staging/book.mp3").apply { parentFile.mkdirs(); writeBytes(ByteArray(10)) }
        val destination = File(root, "library/book.mp3")
        moveIntoStore(source, destination, rename = { from, to -> from.renameTo(to) }, freeSpace = { 0L })
        assertTrue(destination.isFile && !source.exists(), "renamed with 0 bytes free")

        val staged = File(root, "staging/two.mp3").apply { writeBytes(ByteArray(10)) }
        val target = File(root, "library/two.mp3")
        val thrown = assertFailsWith<com.retro99.books.data.NotEnoughSpaceToMove> { moveIntoStore(staged, target, noRename, freeSpace = { 9L }) }
        assertEquals(10L to 9L, thrown.neededBytes to thrown.freeBytes)
        assertTrue(staged.isFile && !target.exists() && !File(root, "library/two.mp3.part").exists())

        moveIntoStore(staged, target, noRename, freeSpace = { 10L })
        assertTrue(target.isFile && !staged.exists())
    }

    @Test
    fun `unknown free space lets the copy go ahead`() {
        val staged = File(root, "staging/three.mp3").apply { parentFile.mkdirs(); writeBytes(ByteArray(10)) }
        val target = File(root, "library/three.mp3")
        moveIntoStore(staged, target, noRename, freeSpace = { 0L }) // usableSpace is 0 when the filesystem call fails
        assertTrue(target.isFile && !staged.exists())
    }

    @Test
    fun `a copy that fails part-way leaves no part folder behind`() {
        val source = File(root, "ebooks/book_audiobook").apply { mkdirs() }
        File(source, "01").writeBytes(byteArrayOf(5))
        val destination = File(root, "library/book_audiobook")
        val diskFull: (File, File) -> Unit = { _, part -> part.mkdirs(); File(part, "01").writeBytes(byteArrayOf(5)); throw java.io.IOException("No space left on device") }

        assertFailsWith<java.io.IOException> { moveIntoStore(source, destination, noRename, diskFull) }

        assertFalse(File(root, "library/book_audiobook.part").exists())
        assertTrue(File(source, "01").isFile, "the download is untouched")
    }

    @Test
    fun `stale part entries in the library folder are swept at start`() {
        val library = File(root, "library").apply { mkdirs() }
        File(library, "a_audiobook.part").apply { mkdirs(); File(this, "01").writeBytes(byteArrayOf(1)) }
        File(library, "b_ebook.epub.part").writeBytes(byteArrayOf(2))
        File(library, "c_ebook.epub").writeBytes(byteArrayOf(3))

        sweepStaleParts(library)

        assertEquals(listOf("c_ebook.epub"), library.list()!!.sorted())
    }

    @Test
    fun `the sweep leaves the part copy of a move that is running`() {
        // Given a move that is mid-copy when the start-up sweep runs (QA-BUG-0249)
        val source = File(root, "ebooks/b.epub").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        val library = File(root, "library").apply { mkdirs() }
        val destination = File(library, "b.epub")
        val copyWhileSweeping: (File, File) -> Unit = { from, to ->
            from.copyTo(to)
            sweepStaleParts(library)
            assertTrue(to.exists(), "the sweep deleted the running move's part copy")
        }

        // When
        moveIntoStore(source, destination, noRename, copyWhileSweeping)

        // Then
        assertContentEquals(byteArrayOf(1, 2, 3), destination.readBytes())
    }

    @Test
    fun `a copy that fails keeps the file already in the library`() {
        val source = File(root, "ebooks/b.epub").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        val destination = File(root, "library/b.epub").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(9, 9)) }
        val diskFull: (File, File) -> Unit = { _, _ -> throw java.io.IOException("No space left on device") }

        assertFailsWith<java.io.IOException> { copyIntoStore(source, destination, copy = diskFull) }

        assertContentEquals(byteArrayOf(9, 9), destination.readBytes())
        assertFalse(File(root, "library/b.epub.part").exists())
    }

    @Test
    fun `a copy with too little free space fails before it writes anything`() {
        val source = File(root, "ebooks/b.epub").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        val destination = File(root, "library/b.epub")
        var copied = false

        assertFailsWith<java.io.IOException> {
            copyIntoStore(source, destination, copy = { _, _ -> copied = true }, freeSpace = { 2L })
        }

        assertFalse(copied)
        assertFalse(destination.exists())
        assertTrue(source.isFile)
    }

    /** QA-BUG-0345: free space equal to the book's size is not enough; the copy needs a margin. */
    @Test
    fun `a copy with exactly the book's size free fails for want of headroom`() {
        val source = File(root, "ebooks/b.epub").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        val destination = File(root, "library/b.epub")
        var copied = false

        assertFailsWith<java.io.IOException> {
            copyIntoStore(source, destination, copy = { _, _ -> copied = true }, freeSpace = { 3L })
        }

        assertFalse(copied)
        assertFalse(destination.exists())
    }

    @Test
    fun `a copy with the margin free goes through`() {
        val source = File(root, "ebooks/b.epub").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        val destination = File(root, "library/b.epub")

        copyIntoStore(source, destination, freeSpace = { 3L + 50L * 1024 * 1024 })

        assertContentEquals(byteArrayOf(1, 2, 3), destination.readBytes())
    }
}
