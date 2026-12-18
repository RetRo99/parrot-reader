package com.retro99.epub.api

/**
 * Decides whether a file on disk is an EPUB that Parrot can open, without trusting where it
 * came from. A catalogue download is checked with this before it goes anywhere near the
 * library: a server can send a web page, half a file, a protected book or a hostile archive
 * under an EPUB content type.
 *
 * Only the archive's directory and a few small entries are read; the book is never loaded
 * whole and nothing is extracted to disk.
 */
interface EpubFileChecker {
    suspend fun check(filePath: String): EpubFileCheck

    /**
     * [EpubFileProblem.NoContainer] or [EpubFileProblem.NoPackageDocument] when the ZIP at [filePath] is
     * certainly no EPUB: no META-INF/container.xml at all, or none of its rootfiles found by any reasonable
     * reading (percent-encoding, a leading "/" or "./", another case, a namespace prefix). Null otherwise,
     * and whenever the file cannot be judged (too large, unreadable, fakes): size limits never refuse.
     */
    suspend fun containerProblem(filePath: String): EpubFileProblem? = null

    /**
     * True when the EPUB at [filePath] is one Parrot made from a MOBI or AZW3 (its converter writes a fixed "modified" date,
     * 2000-01-01T00:00:00Z, into the package document). KOReader sync has the original file, so such a book cannot be matched.
     * False for any other file and whenever the file cannot be judged.
     */
    suspend fun isKindleConversion(filePath: String): Boolean = false

    /**
     * The file's first [maxBytes] bytes and, for a ZIP, its entry names, for telling an EPUB
     * from a PDF or a comic. Null when the file cannot be read here (a web book whose packed
     * file was not kept), and in fakes that do not model it.
     */
    suspend fun readHead(filePath: String, maxBytes: Int): FileHead? = null

    /** Up to [length] bytes of the file from [offset] (fewer at the end of the file); null when it cannot be read here. */
    suspend fun readBytes(filePath: String, offset: Long, length: Int): ByteArray? = null

    /**
     * The comic (CBZ) at [filePath]: its pages in reading order, ComicInfo.xml and the first
     * page's bytes. Null when it is not a comic Parrot can open: not a ZIP, no pictures, an
     * encrypted entry, or an archive that unpacks to more than [EpubFileLimits] allow.
     */
    suspend fun readComic(filePath: String): ComicBook? = null

    /**
     * Opens the comic at [filePath] for reading, page by page; the same checks as [readComic].
     * The caller closes it. Null when it is not a comic Parrot can open.
     */
    suspend fun openComic(filePath: String): OpenComic? = null
}

/** A comic open for reading: one page's bytes at a time, never the whole archive. */
interface OpenComic : AutoCloseable {
    /** Entry paths in natural order, as [ComicBook.pages]. */
    val pages: List<String>
    val rightToLeft: Boolean

    /** The bytes of page [index] (0-based); null when it is too large or unreadable. */
    suspend fun page(index: Int): ByteArray?
}

/** A CBZ comic as read from its archive. [pages] are entry paths in natural order. */
class ComicBook(
    val pages: List<String>,
    val title: String?,
    val series: String?,
    val number: String?,
    val writer: String?,
    /** ComicInfo's `Manga=YesAndRightToLeft`: pages turn right to left by default. */
    val rightToLeft: Boolean,
    /** The first page's bytes; null when it is too large or stored in a way we cannot read. */
    val cover: ByteArray?,
)

class FileHead(val header: ByteArray, val zipEntryNames: List<String>?)

sealed interface EpubFileCheck {
    data object Valid : EpubFileCheck

    /** The content is encrypted (DRM). Font obfuscation alone does not count. */
    data object Protected : EpubFileCheck

    data class NotAnEpub(val problem: EpubFileProblem) : EpubFileCheck
}

enum class EpubFileProblem {
    /** No file, or it cannot be opened. */
    Unreadable,
    Empty,

    /** A web page, a truncated download, or anything else that is not a ZIP archive. */
    NotAZip,

    /** Bytes before the first entry or after the end record, overlapping or repeated entries. */
    MalformedArchive,
    TooManyEntries,
    TooLargeUncompressed,

    /** An entry with an absolute path, a `..` step, a backslash or a control character. */
    UnsafeEntryPath,
    MimetypeNotFirst,
    WrongMimetype,
    NoContainer,
    NoPackageDocument,
}

/** Stated limits of [EpubFileChecker]. Tunables, not EPUB specification limits. */
object EpubFileLimits {
    const val MAX_ENTRIES: Int = 20_000

    /** Total size the archive's entries claim to unpack to. */
    const val MAX_UNCOMPRESSED_BYTES: Long = 2L * 1024 * 1024 * 1024

    /**
     * Above [RATIO_CHECK_FLOOR_BYTES] of declared content, the archive may not claim to
     * unpack to more than this many times its own size.
     */
    const val MAX_EXPANSION_RATIO: Long = 100
    const val RATIO_CHECK_FLOOR_BYTES: Long = 64L * 1024 * 1024
}
