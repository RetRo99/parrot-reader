package com.retro99.epub.implementation

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.epub.api.EpubChapterText
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EpubTextReaderTest {

    private val directory: File = Files.createTempDirectory("epub-text").toFile()
    private val reader = EpubTextReaderImpl(RecordingAnalytics())

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun `reads chapters in spine order, leaving out non-linear items`() = runTest {
        // Given
        val epub = FixtureEpubs.plain(directory)

        // When
        val chapters = assertNotNull(reader.readChapters(epub.path).get())

        // Then
        assertEquals(
            listOf("OEBPS/chapter 1.xhtml", "OEBPS/chapter2.xhtml", "OEBPS/chapter3.xhtml"),
            chapters.map { chapter -> chapter.href },
        )
        assertEquals(
            listOf("Chapter 1", "Chapter 2", "Chapter 3"),
            chapters.map { chapter -> chapter.title },
        )
    }

    @Test
    fun `a file's fingerprint is stable and changes when its bytes or its size change`() = runTest {
        val epub = FixtureEpubs.plain(directory)
        val first = assertNotNull(reader.readFileFingerprint(epub.path).get())
        assertEquals(first, reader.readFileFingerprint(epub.path).get())
        val bytes = epub.readBytes()
        // Same size, different last byte.
        val changed = File(directory, "changed.epub").also { it.writeBytes(bytes.copyOf().also { copy -> copy[copy.size - 1] = (copy[copy.size - 1] + 1).toByte() }) }
        assertTrue(first != reader.readFileFingerprint(changed.path).get())
        // Different size.
        val longer = File(directory, "longer.epub").also { it.writeBytes(bytes + byteArrayOf(0)) }
        assertTrue(first != reader.readFileFingerprint(longer.path).get())
        assertNull(reader.readFileFingerprint(File(directory, "missing.epub").path).get())
    }

    @Test
    fun `each chapter carries its stored length in the archive, which the reader's positions count`() = runTest {
        // Given
        val epub = FixtureEpubs.plain(directory)

        // When
        val chapters = assertNotNull(reader.readChapters(epub.path).get())

        // Then
        val stored = ZipFile(epub).use { zip -> chapters.map { chapter -> zip.getEntry(chapter.href).compressedSize } }
        assertEquals(stored, chapters.map { chapter -> chapter.entryLength })
    }

    @Test
    fun `the reading order's entry lengths are the stored lengths without the non-linear cover`() = runTest {
        // Given
        val epub = FixtureEpubs.plain(directory)

        // When
        val lengths = assertNotNull(reader.readReadingOrderEntryLengths(epub.path).get())

        // Then
        val stored = ZipFile(epub).use { zip -> reader.readReadingOrderHrefs(epub.path).get()!!.map { it to zip.getEntry(it).compressedSize } }
        assertEquals(stored, lengths)
        assertEquals(3, lengths.size)
    }

    @Test
    fun `the spine keeps a non-linear cover first, as cfis count it`() = runTest {
        // Given: the fixture's first itemref (the nav document) is linear="no".
        val epub = FixtureEpubs.plain(directory)

        // When
        val spine = assertNotNull(reader.readSpineHrefs(epub.path).get())

        // Then
        assertEquals(
            listOf(
                "OEBPS/nav.xhtml",
                "OEBPS/chapter 1.xhtml",
                "OEBPS/chapter2.xhtml",
                "OEBPS/chapter3.xhtml",
            ),
            spine,
        )
        assertEquals(1, spine.indexOf("OEBPS/chapter 1.xhtml"))
    }

    @Test
    fun `the reading order leaves the non-linear cover out and each chapter reads as its xhtml`() = runTest {
        // Given
        val epub = FixtureEpubs.plain(directory)

        // When
        val order = assertNotNull(reader.readReadingOrderHrefs(epub.path).get())
        val source = reader.readChapterSource(epub.path, "OEBPS/chapter2.xhtml").get()

        // Then
        assertEquals(listOf("OEBPS/chapter 1.xhtml", "OEBPS/chapter2.xhtml", "OEBPS/chapter3.xhtml"), order)
        assertTrue(assertNotNull(source).contains("<html"))
        assertNull(reader.readChapterSource(epub.path, "OEBPS/missing.xhtml").get())
    }

    @Test
    fun `without non-linear items the spine is the reading order`() = runTest {
        // Given
        val epub = FixtureEpubs.readaloud(directory)

        // When
        val spine = assertNotNull(reader.readSpineHrefs(epub.path).get())
        val chapters = assertNotNull(reader.readChapters(epub.path).get())

        // Then
        assertEquals(chapters.map { chapter -> chapter.href }, spine)
    }

    @Test
    fun `chapter text collapses whitespace, decodes entities and breaks blocks`() = runTest {
        // Given
        val epub = FixtureEpubs.plain(directory)

        // When
        val chapters = assertNotNull(reader.readChapters(epub.path).get())

        // Then
        assertEquals(
            "Chapter 2\n" +
                "“My dear Mr. Bennet,” said his lady to him one day, “have " +
                "you heard that Netherfield Park is let at last?”\n" +
                "Mr. Bennet replied that he had not.",
            chapters[1].text,
        )
        assertTrue(chapters[0].text.startsWith("Chapter 1\nIt is a truth universally"))
    }

    @Test
    fun `element offsets point at each element's text`() = runTest {
        // Given
        val epub = FixtureEpubs.plain(directory)

        // When
        val chapters = assertNotNull(reader.readChapters(epub.path).get())

        // Then
        assertEquals("Mr. Bennet replied that he had not.", chapters[1].textOf("p4"))
        assertEquals("Mr. Bennet made no answer.", chapters[2].textOf("p6"))
        assertEquals("Chapter 1", chapters[0].textOf("h1"))
        assertEquals(
            listOf("h1", "p1", "p2"),
            chapters[0].elementOffsets.map { element -> element.elementId },
        )
    }

    @Test
    fun `reads the read-aloud's four chapters with sentence offsets`() = runTest {
        // Given
        val epub = FixtureEpubs.readaloud(directory)

        // When
        val chapters = assertNotNull(reader.readChapters(epub.path).get())

        // Then
        assertEquals(4, chapters.size)
        assertEquals("Part two", chapters[1].title)
        assertEquals(
            "\"have you heard that Netherfield Park is let at last?\"",
            chapters[1].textOf("r2-s3"),
        )
    }

    @Test
    fun `never reads the audio entries of a large read-aloud`() = runTest {
        // Given
        val epub = FixtureEpubs.readaloud(directory, audioBytes = AUDIO_BYTES)
        val audioRange = ZipFile(epub).use { zip ->
            val entry = zip.getEntry(FixtureEpubs.AUDIO_ENTRY)
            // The stored data sits somewhere after the entry's local header.
            assertEquals(AUDIO_BYTES.toLong(), entry.size)
            dataRangeOf(epub, FixtureEpubs.AUDIO_ENTRY)
        }
        val source = RecordingSource(epub.path)
        reader.openSource = { _ -> source }

        // When
        val chapters = reader.readChapters(epub.path).get()

        // Then
        assertEquals(4, chapters?.size)
        assertTrue(source.reads.none { range -> range.overlaps(audioRange) })
        assertTrue(source.reads.sumOf { range -> range.last - range.first + 1 } < 64 * 1024)
    }

    @Test
    fun `a missing file is an error`() = runTest {
        // When
        val error = reader.readChapters(File(directory, "missing.epub").path).getError()

        // Then
        assertNotNull(error)
    }

    @Test
    fun `the language is the dc language of the package document`() = runTest {
        assertEquals("de-AT", reader.readLanguage(epubWith("<dc:language>de-AT</dc:language>").path).get())
        assertEquals("pt", reader.readLanguage(epubWith("<dc:language> pt </dc:language>").path).get())
    }

    @Test
    fun `a package that names no language has none, not a guessed one`() = runTest {
        val result = reader.readLanguage(epubWith("<dc:title>T</dc:title>").path)
        assertNull(result.get())
        assertNull(result.getError())
    }

    @Test
    fun `reading the language of a missing file or a file that is no epub is an error`() = runTest {
        assertNotNull(reader.readLanguage(File(directory, "missing.epub").path).getError())
        val text = File(directory, "text.epub").apply { writeText("not a zip") }
        assertNotNull(reader.readLanguage(text.path).getError())
    }

    private fun epubWith(metadata: String): File {
        val file = File.createTempFile("lang", ".epub", directory)
        java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
            fun put(name: String, text: String) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(text.encodeToByteArray())
                zip.closeEntry()
            }
            put("META-INF/container.xml", """<container><rootfiles><rootfile full-path="content.opf"/></rootfiles></container>""")
            put("content.opf", """<package xmlns="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/"><metadata>$metadata</metadata><manifest/><spine/></package>""")
        }
        return file
    }

    private fun EpubChapterText.textOf(id: String): String {
        val offset = elementOffsets.first { element -> element.elementId == id }
        return text.substring(offset.startOffset, offset.endOffset)
    }

    private fun LongRange.overlaps(other: LongRange): Boolean =
        first <= other.last && other.first <= last

    companion object {
        const val AUDIO_BYTES = 8 * 1024 * 1024
    }
}

/** Where an entry's data lies in the file: after its local header, name and extra field. */
internal fun dataRangeOf(epub: File, name: String): LongRange {
    val bytes = java.io.RandomAccessFile(epub, "r").use { file ->
        val all = ByteArray(file.length().toInt())
        file.readFully(all)
        all
    }
    val nameBytes = name.toByteArray()
    var index = 0
    while (index < bytes.size - 30) {
        val isHeader = bytes[index] == 0x50.toByte() && bytes[index + 1] == 0x4b.toByte() &&
            bytes[index + 2] == 0x03.toByte() && bytes[index + 3] == 0x04.toByte()
        if (isHeader) {
            val nameLength = (bytes[index + 26].toInt() and 0xFF) or
                ((bytes[index + 27].toInt() and 0xFF) shl 8)
            val extraLength = (bytes[index + 28].toInt() and 0xFF) or
                ((bytes[index + 29].toInt() and 0xFF) shl 8)
            val entryName = bytes.copyOfRange(index + 30, index + 30 + nameLength)
            if (entryName.contentEquals(nameBytes)) {
                val start = index + 30L + nameLength + extraLength
                return start until start + EpubTextReaderTest.AUDIO_BYTES
            }
        }
        index++
    }
    error("entry $name not found")
}
