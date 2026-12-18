package com.retro99.books.data

import com.retro99.books.data.source.LibraryBookRecord
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.database.api.library.DeviceFileEntity
import okio.Buffer
import okio.HashingSink
import okio.blackholeSink

/** Reads a byte range of a file without loading it whole; empty at or after the end. */
internal fun interface RandomAccessBytes {
    suspend fun read(offset: Long, length: Int): ByteArray
}

/** The file at [path] on this device (web: the book's packed file), or null when there is none. */
internal expect suspend fun openFileBytes(path: String): RandomAccessBytes?

internal fun md5Hex(bytes: ByteArray): String = Md5Digest().apply { update(bytes) }.hex()

/** MD5 over pieces fed one at a time (okio's, on every platform). */
private class Md5Digest {
    private val sink = HashingSink.md5(blackholeSink())

    fun update(bytes: ByteArray) {
        if (bytes.isEmpty()) return // okio's JVM HashingSink cannot take an empty write
        sink.write(Buffer().write(bytes), bytes.size.toLong())
    }

    fun hex(): String = sink.hash.hex()
}

internal sealed interface KosyncDocumentIdResult {
    data class Id(val value: String) : KosyncDocumentIdResult
    data class Unavailable(val reason: KosyncUnavailable) : KosyncDocumentIdResult
}

internal enum class KosyncUnavailable { NoFileOnDevice, FileMissing }

/**
 * KOReader's document id ("Binary" matching): `util.partialMD5`. MD5 over up to 12 samples of up to
 * 1024 bytes at offsets 0, 1024, 4096, ... 1073741824, stopping at the first empty read. The bytes must be
 * the file as KOReader has it. A MOBI/AZW3 is stored here converted to EPUB, so its id never matches.
 */
internal object KosyncDocumentId {
    private const val SAMPLE = 1024

    // LuaJIT masks the shift count to 5 bits, so i = -1 gives 1024 shl 30 = 0 in 32 bits: the first sample is at 0.
    val OFFSETS: List<Long> = listOf(0L) + (0..10).map { 1024L shl (2 * it) }

    suspend fun compute(file: RandomAccessBytes): String {
        val md5 = Md5Digest()
        for (offset in OFFSETS) {
            val sample = file.read(offset, SAMPLE)
            if (sample.isEmpty()) break
            md5.update(sample)
        }
        return md5.hex()
    }

    /** The id of the book's ebook file on this device; null-like [KosyncDocumentIdResult.Unavailable] with the reason otherwise. */
    suspend fun forBook(
        book: LibraryBookRecord,
        open: suspend (String) -> RandomAccessBytes? = ::openFileBytes,
    ): KosyncDocumentIdResult {
        val isEbook = { file: DeviceFileEntity -> file.kosyncKind() != null }
        val present = book.deviceFiles.firstOrNull(isEbook)
        val file = present ?: return KosyncDocumentIdResult.Unavailable(
            if (book.missingDeviceFiles.any(isEbook)) KosyncUnavailable.FileMissing else KosyncUnavailable.NoFileOnDevice,
        )
        val reader = open(file.filePath) ?: return KosyncDocumentIdResult.Unavailable(KosyncUnavailable.FileMissing)
        return KosyncDocumentIdResult.Id(compute(reader))
    }
}

/**
 * What KOReader sync reads a library device file as, or null for a file it has no place in. The library stores an ebook's
 * file under `media_type = 'ebook'` (the [BookType] value, never a MIME type) with `kind` 'epub', 'pdf' or 'cbz'; a null kind
 * is an EPUB. Audiobooks, readaloud copies and comics are null. The one place that decides, for the id and for the locator.
 */
fun DeviceFileEntity.kosyncKind(): BookKind? = when {
    mediaType != BookType.EBOOK.value -> null
    kind == BookKind.PDF.value -> BookKind.PDF
    kind == null || kind == BookKind.EPUB.value -> BookKind.EPUB
    else -> null
}
