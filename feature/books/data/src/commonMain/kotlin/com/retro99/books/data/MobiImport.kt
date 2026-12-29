package com.retro99.books.data

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.domain.ImportRefusal
import com.retro99.books.domain.StagedBookProtected
import com.retro99.books.domain.StagedBookRefused
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.MOBI_EXTENSIONS
import com.retro99.epub.api.EpubFileChecker
import com.retro99.mobi.api.DocumentFile
import com.retro99.mobi.api.MobiConversion
import com.retro99.mobi.api.MobiConverter
import com.retro99.mobi.api.MobiFailure
import com.retro99.mobi.api.MobiFile
import com.retro99.mobi.api.MobiLimits
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

private val conversionLock = Mutex()

/** What the reader is told for [failure]. */
internal fun refusalFor(failure: MobiFailure): Throwable = when (failure) {
    MobiFailure.Drm -> StagedBookProtected()
    MobiFailure.Unsupported -> StagedBookRefused(ImportRefusal.OtherKindleFormat)
    MobiFailure.NotMobi, MobiFailure.Corrupt -> StagedBookRefused(ImportRefusal.Damaged)
    MobiFailure.NoBookInZip -> StagedBookRefused(ImportRefusal.ZipHasNoBook)
    MobiFailure.TooLarge -> StagedBookRefused(ImportRefusal.TooLarge)
}

/** A picked name of the family: nothing else tells a person's renamed text file from a damaged book. */
internal fun isNamedMobi(fileName: String?): Boolean =
    fileName?.substringAfterLast('.', "")?.lowercase() in MOBI_EXTENSIONS

/**
 * Memory a conversion needs per input byte, for the worst input (uncompressed text). Measured
 * 2026-11-03 as the smallest JVM heap the converter finished in, input read whole: a 10.0 MiB
 * file failed at 160 MiB and passed at 192 (16 to 19x), a 28 MiB one failed at 384 and passed at
 * 448 (14 to 16x). Real books need less: Gibbon (9.05 MiB) 72 failed, 80 passed (8x), Pride and
 * Prejudice KF8 (25 MiB) 64 failed, 96 passed (3x to 4x). The old 3x let a 29 MB file through on the
 * Samsung's 256 MB heap and ended in OutOfMemoryError. Gibbon needs 181 MiB at 20x, which the
 * Samsung has (218 MiB free at rest); about 12 MB is the largest input it accepts at rest.
 */
internal const val MOBI_PEAK_FACTOR = 20L

/** Whether a conversion of [inputBytes] fits in [freeBytes] of memory. */
internal fun mobiHasRoom(freeBytes: Long, inputBytes: Long): Boolean = freeBytes >= inputBytes * MOBI_PEAK_FACTOR

/** Where the EPUB converted from the staged file at [stagedPath] is written; a failed import deletes it too. */
internal fun convertedEpubPath(stagedPath: String): String = "$stagedPath.epub"

/**
 * SHA-256 of the picked file at [stagedPath] when [toImport] is its conversion, else null (the file itself is the
 * book). Asked before the caller deletes the picked file: the book is named by what the reader had, so a newer
 * converter that writes other bytes does not make a second book.
 */
internal fun originalHashWhenConverted(stagedPath: String, toImport: String): String? =
    if (toImport == stagedPath) null else calculateFileContentHash(stagedPath)

/** A PDF or ZIP: not a Kindle file whatever its name. The web has no ZIP entry names to tell an EPUB from a comic. */
private fun isPdfOrZip(head: ByteArray): Boolean =
    head.startsWithBytes("%PDF-".encodeToByteArray()) || head.startsWithBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04))

private fun isPdf(head: ByteArray): Boolean = head.startsWithBytes("%PDF-".encodeToByteArray())

private fun ByteArray.startsWithBytes(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

/**
 * The file picker's step before [StagedBookImporter], on the phones (the web converts in a worker,
 * see WebFileImportManager). The content decides: a file of the MOBI family is converted and the
 * EPUB is staged next to it, and that path is what to import; so is a file whose [fileName] or
 * staged name says FB2, FB2 in a ZIP, DOCX, HTML or TXT, which have no signature the checker
 * knows (see [DocumentFile]). Any other file keeps its [stagedPath].
 * [fits] says whether this device holds a conversion of that many bytes; [read] gives null when
 * it does not after all. The original is never kept: the caller deletes it.
 */
internal suspend fun stageMobiAsEpub(
    stagedPath: String,
    epubFileChecker: EpubFileChecker,
    converter: MobiConverter,
    fits: (Long) -> Boolean,
    read: (String) -> ByteArray?,
    write: (String, ByteArray) -> Unit,
    fileName: String? = null,
    epubPath: String = convertedEpubPath(stagedPath),
): AppResult<String> {
    val head = epubFileChecker.readHead(stagedPath, MobiFile.HEADER_BYTES) ?: return Ok(stagedPath)
    if (!MobiFile.isMobiFamily(head.header)) {
        // Content decides, never the name: a book of another format keeps its path. A Word file full of pictures looks like a comic.
        val kind = BookKind.detect(head.header, head.zipEntryNames)
        val isWord = head.zipEntryNames?.contains("word/document.xml") == true
        if (kind != null && !(kind == BookKind.COMIC && isWord)) return Ok(stagedPath)
        // A file nothing recognises is damaged, unless its name says a document format, which the converter then judges by content.
        if (!DocumentFile.isNamed(fileName) && !DocumentFile.isNamed(stagedPath)) return refused(MobiFailure.Corrupt)
    }
    return conversionLock.withLock {
        val size = fileSizeBytes(stagedPath)
        if (size > MobiLimits.MAX_INPUT_BYTES || !fits(size)) return@withLock refused(MobiFailure.TooLarge)
        val input = read(stagedPath) ?: return@withLock refused(MobiFailure.TooLarge)
        when (val conversion = converter.convert(input, fileName ?: stagedPath.substringAfterLast('/'))) {
            is MobiConversion.Failed -> refused(conversion.failure)
            is MobiConversion.Converted -> {
                write(epubPath, conversion.epub)
                Ok(epubPath)
            }
        }
    }
}

private fun refused(failure: MobiFailure): AppResult<String> = Err(AppError.UnknownError(refusalFor(failure)))

/** What the web's conversion worker answered: the EPUB, or the name of a [MobiFailure] (or of a worker failure). */
internal class KindleReply<F>(val epub: F?, val failure: String?)

/**
 * The web's step before import: [file] itself, or for a Kindle or document file its EPUB from [convert]. [abort]
 * stops the worker when the caller is cancelled. Throws what the reader is to be told.
 */
internal suspend fun <F> epubFor(
    head: ByteArray,
    fileName: String,
    file: F,
    convert: suspend () -> KindleReply<F>,
    abort: () -> Unit,
): F {
    val kindle = MobiFile.isMobiFamily(head)
    // The web has no ZIP entry names here: a ZIP named like a document goes to the worker, which says NotMobi for a comic.
    val document = !kindle && DocumentFile.isNamed(fileName) && !isPdf(head)
    if (!kindle && !document) {
        if (isNamedMobi(fileName) && !isPdfOrZip(head)) throw refusalFor(MobiFailure.Corrupt)
        return file
    }
    val reply = try {
        convert()
    } catch (e: CancellationException) {
        abort() // an await that is cancelled leaves the worker running
        throw e
    }
    reply.epub?.let { return it }
    if (document && reply.failure == MobiFailure.NotMobi.name && isPdfOrZip(head)) return file
    throw MobiFailure.entries.find { it.name == reply.failure }?.let(::refusalFor)
        ?: StagedBookRefused(ImportRefusal.ConverterFailed) // WorkerFailed, TimedOut: nothing known about the book
}
