package com.retro99.books.data

import com.retro99.books.data.source.LibraryBookRecord
import com.retro99.books.domain.model.BookKind
import com.retro99.database.api.library.DeviceFileEntity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

// Expected hashes below come from scripts/kosync-test/kosync_ref.py (the Python model of KOReader's
// util.partialMD5 read from its source), NOT from a running KOReader. Pattern: byte i = (i * 31 + 7) and 0xFF.
class KosyncDocumentIdTest {

    private fun pattern(index: Long): Byte = ((index * 31 + 7) and 0xFF).toByte()

    /** A file of [size] bytes that exists only as a formula, so a 1 GiB file costs nothing. */
    private fun virtualFile(size: Long) = RandomAccessBytes { offset, length ->
        if (offset >= size) ByteArray(0) else ByteArray(minOf(length.toLong(), size - offset).toInt()) { pattern(offset + it) }
    }

    @Test
    fun `md5 matches the RFC 1321 test vectors`() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", md5Hex(ByteArray(0)))
        assertEquals("0cc175b9c0f1b6a831c399e269772661", md5Hex("a".encodeToByteArray()))
        assertEquals("900150983cd24fb0d6963f7d28e17f72", md5Hex("abc".encodeToByteArray()))
        assertEquals("f96b697d7cb7938d525a2f31aaf161d0", md5Hex("message digest".encodeToByteArray()))
        assertEquals(
            "57edf4a22be3c955ac49da2e2107b67a",
            md5Hex("12345678901234567890123456789012345678901234567890123456789012345678901234567890".encodeToByteArray()),
        )
    }

    @Test
    fun `the sample offsets start at zero and grow by a factor of four`() {
        assertEquals(
            listOf(0L, 1024, 4096, 16384, 65536, 262144, 1048576, 4194304, 16777216, 67108864, 268435456, 1073741824),
            KosyncDocumentId.OFFSETS,
        )
    }

    @Test
    fun `synthetic files of the edge sizes hash as the reference does`() = runTest {
        val expected = mapOf(
            0L to "d41d8cd98f00b204e9800998ecf8427e",
            1L to "89e74e640b8c46257a29de0616794d5d",
            1023L to "aa217140da10ed9796690dd1ed22a21a",
            1024L to "63b2177a7af739b5cc52ab1d1c714702",
            1025L to "31d56d8e673d2856b7a4eee144ee8275",
            4096L to "fbb2e3b38a23c7d820533df281b4b6ec",
            4097L to "54e1f2b6c88f9a465ba73a6df32c93ee",
            70000L to "7c495b34b24f561520622156e96f834d",
        )
        expected.forEach { (size, hash) -> assertEquals(hash, KosyncDocumentId.compute(virtualFile(size)), "size $size") }
    }

    @Test
    fun `a file over 1 GiB takes its last sample at 1073741824`() = runTest {
        assertEquals("163a45aea1bc8d691262831d1f033cea", KosyncDocumentId.compute(virtualFile(1073741824L)), "ends on the last offset")
        assertEquals("b009379018358c300f3215279fdde2bd", KosyncDocumentId.compute(virtualFile(1073741825L)), "one byte past it")
        assertEquals("9396ec70faa4a0f5eb27c992d4344469", KosyncDocumentId.compute(virtualFile(1073742324L)), "a short last sample")
        assertEquals("be642deb7353ac410a37670f70825e94", KosyncDocumentId.compute(virtualFile(2_000_000_000L)), "a full last sample")
    }

    @Test
    fun `reading stops at the first empty sample`() = runTest {
        val offsets = mutableListOf<Long>()
        KosyncDocumentId.compute { offset, length ->
            offsets += offset
            if (offset >= 5000) ByteArray(0) else ByteArray(length)
        }
        assertEquals(listOf(0L, 1024, 4096, 16384), offsets)
    }

    private fun record(
        files: List<DeviceFileEntity> = emptyList(),
        missing: List<DeviceFileEntity> = emptyList(),
    ) = LibraryBookRecord(
        libraryBookId = "b1", title = "t", author = null, description = null, coverPath = null, publicationDate = null,
        addedAt = "2026-01-01", lastOpenedAt = null, deviceFiles = files, parrotFiles = emptyList(), missingDeviceFiles = missing,
    )

    @Test
    fun `a library file is an ebook by the book type it is stored under and a pdf or epub by its kind`() {
        assertEquals(BookKind.EPUB, file("/a.epub").kosyncKind())
        assertEquals(BookKind.EPUB, file("/a.epub", kind = "epub").kosyncKind())
        assertEquals(BookKind.PDF, file("/a.pdf", kind = "pdf").kosyncKind())
        assertNull(file("/a.cbz", kind = "cbz").kosyncKind())
        assertNull(file("/a.m4b", mediaType = "audiobook").kosyncKind())
        assertNull(file("/a.epub", mediaType = "readaloud").kosyncKind())
        // The library never stored a MIME type here; the old check looked for one and found no book at all.
        assertNull(file("/a.epub", mediaType = "application/epub+zip").kosyncKind())
    }

    @Test
    fun `a pdf in the library gets an id`() = runTest {
        val result = KosyncDocumentId.forBook(record(listOf(file("/a.pdf", kind = "pdf")))) { virtualFile(5000) }

        assertIs<KosyncDocumentIdResult.Id>(result)
    }

    private fun file(path: String, mediaType: String = "ebook", kind: String? = null) = DeviceFileEntity(
        libraryBookId = "b1", mediaType = mediaType, filePath = path, fileSize = 70000, contentHash = null,
        contentHashAlgorithm = null, origin = DeviceFileEntity.ORIGIN_IMPORT, addedAt = "2026-01-01", kind = kind,
    )

    @Test
    fun `a book with a file on the device gets its id`() = runTest {
        val result = KosyncDocumentId.forBook(record(listOf(file("/a.epub")))) { virtualFile(70000) }
        assertEquals(KosyncDocumentIdResult.Id("7c495b34b24f561520622156e96f834d"), result)
    }

    @Test
    fun `a book without a device file has no id and says why`() = runTest {
        assertEquals(
            KosyncDocumentIdResult.Unavailable(KosyncUnavailable.NoFileOnDevice),
            KosyncDocumentId.forBook(record()) { virtualFile(10) },
        )
    }

    @Test
    fun `a file that cannot be opened has no id and says why`() = runTest {
        assertEquals(
            KosyncDocumentIdResult.Unavailable(KosyncUnavailable.FileMissing),
            KosyncDocumentId.forBook(record(listOf(file("/gone.epub")))) { null },
        )
        assertEquals(
            KosyncDocumentIdResult.Unavailable(KosyncUnavailable.FileMissing),
            KosyncDocumentId.forBook(record(missing = listOf(file("/gone.epub")))) { virtualFile(10) },
        )
    }

    @Test
    fun `an audio file is never hashed and a book file beside it is`() = runTest {
        val audio = file("/a.m4b", mediaType = "audiobook")
        assertNull((KosyncDocumentId.forBook(record(listOf(audio))) { virtualFile(10) } as? KosyncDocumentIdResult.Id))
        val opened = mutableListOf<String>()
        KosyncDocumentId.forBook(record(listOf(audio, file("/b.epub")))) { opened += it; virtualFile(10) }
        assertEquals(listOf("/b.epub"), opened)
    }
}
