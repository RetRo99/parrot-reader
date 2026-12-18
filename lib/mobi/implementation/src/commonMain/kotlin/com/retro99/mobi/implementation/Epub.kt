package com.retro99.mobi.implementation

import com.retro99.mobi.api.MobiConversion
import com.retro99.mobi.api.MobiConverter
import com.retro99.mobi.api.MobiFailure
import com.retro99.mobi.api.MobiFormat
import com.retro99.mobi.api.MobiLimits
import com.retro99.mobi.api.MobiMetadata
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal fun esc(s: String) = buildString {
    for (c in s) when {
        c == '&' -> append("&amp;")
        c == '<' -> append("&lt;")
        c == '>' -> append("&gt;")
        c == '"' -> append("&quot;")
        c < ' ' && c != '\n' && c != '\t' -> {}
        c >= '\uFFFE' -> {} // XML forbids these two as well
        else -> append(c)
    }
}

private const val CONTAINER = """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>
"""

private fun nav(book: Book): String {
    val b = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><head><title>")
    b.append(esc(book.meta.title)).append("</title></head><body><nav epub:type=\"toc\" id=\"toc\"><h1>Contents</h1>")
    fun list(items: List<TocEntry>) {
        b.append("<ol>")
        for (e in items) {
            b.append("<li><a href=\"").append(esc(e.href)).append("\">").append(esc(e.label.ifBlank { "Section" })).append("</a>")
            if (e.children.isNotEmpty()) list(e.children)
            b.append("</li>")
        }
        b.append("</ol>")
    }
    list(book.toc)
    return b.append("</nav></body></html>\n").toString()
}

// The date part of what files hold, mostly 2011-05-03T00:00:00+00:00. Anything else stays out of the OPF.
private val DATE = Regex("^\\d{4}(-(0[1-9]|1[0-2])(-(0[1-9]|[12]\\d|3[01]))?)?(?![\\d-])")

private fun opf(book: Book, coverPage: Boolean): String {
    val m = book.meta
    val b = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"bookid\">\n<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n")
    b.append("<dc:identifier id=\"bookid\">").append(esc(m.identifier)).append("</dc:identifier>\n")
    b.append("<dc:title>").append(esc(m.title)).append("</dc:title>\n")
    b.append("<dc:language>").append(esc(m.language)).append("</dc:language>\n")
    m.creators.forEach { b.append("<dc:creator>").append(esc(it)).append("</dc:creator>\n") }
    m.publisher?.let { b.append("<dc:publisher>").append(esc(it)).append("</dc:publisher>\n") }
    m.description?.let { b.append("<dc:description>").append(esc(it)).append("</dc:description>\n") }
    m.subjects.forEach { b.append("<dc:subject>").append(esc(it)).append("</dc:subject>\n") }
    m.rights?.let { b.append("<dc:rights>").append(esc(it)).append("</dc:rights>\n") }
    m.date?.let { DATE.find(it) }?.let { b.append("<dc:date>").append(it.value).append("</dc:date>\n") }
    // Fixed, so the same input gives the same bytes.
    b.append("<meta property=\"dcterms:modified\">2000-01-01T00:00:00Z</meta>\n")
    val coverId = book.resources.indexOfFirst { it.path == book.cover }
    if (coverId >= 0) b.append("<meta name=\"cover\" content=\"r$coverId\"/>\n")
    b.append("</metadata>\n<manifest>\n<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n")
    if (coverPage) b.append("<item id=\"coverpage\" href=\"cover.xhtml\" media-type=\"application/xhtml+xml\"/>\n")
    book.sections.forEachIndexed { i, s ->
        b.append("<item id=\"x$i\" href=\"").append(s.file).append("\" media-type=\"application/xhtml+xml\"")
        if (s.svg) b.append(" properties=\"svg\"")
        b.append("/>\n")
    }
    book.resources.forEachIndexed { i, r ->
        b.append("<item id=\"r$i\" href=\"").append(r.path).append("\" media-type=\"").append(r.mime).append("\"")
        if (i == coverId) b.append(" properties=\"cover-image\"")
        b.append("/>\n")
    }
    b.append("</manifest>\n<spine>\n")
    if (coverPage) b.append("<itemref idref=\"coverpage\"/>\n")
    book.sections.forEachIndexed { i, s -> b.append("<itemref idref=\"x$i\"").append(if (s.linear) "" else " linear=\"no\"").append("/>\n") }
    return b.append("</spine>\n</package>\n").toString()
}

private const val MANIFEST_ROW_BYTES = 200L // a line in the manifest, one in the spine, its entry in the ZIP

internal class Conversion(val epub: ByteArray, val report: Report, val book: Book)

// Pictures that are already compressed. They still go as method 8, in stored blocks.
private fun packed(mime: String) = mime == "image/jpeg" || mime == "image/png" || mime == "image/gif"

/** Empties [book]'s sections as they go in: from here on each lives only in the archive. */
internal fun writeEpub(book: Book, report: Report): ByteArray {
    if (book.sections.size + book.resources.size > MobiLimits.MAX_EPUB_FILES) tooLarge("Over ${MobiLimits.MAX_EPUB_FILES} files")
    report.budget.output(MANIFEST_ROW_BYTES * (book.sections.size + book.resources.size))
    val coverPath = book.cover
    report.hasCover = coverPath != null
    // MOBI6 usually keeps its cover outside the text; a cover the text already shows gets no page.
    val coverShown = coverPath != null && book.sections.any { it.xhtml.contains(coverPath) }
    val coverPage = coverPath != null && !coverShown
    val zip = EpubZip(book.resources.sumOf { it.data.size.toLong() } + book.sections.sumOf { it.xhtml.length / 2L }, report.budget::check)
    zip.mimetype()
    zip.add("META-INF/container.xml", CONTAINER.encodeToByteArray())
    zip.add("OEBPS/content.opf", opf(book, coverPage).encodeToByteArray())
    zip.add("OEBPS/nav.xhtml", nav(book).encodeToByteArray())
    if (coverPage) zip.add("OEBPS/cover.xhtml", ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Cover</title></head><body><img src=\"$coverPath\" alt=\"Cover\" style=\"max-width:100%;max-height:100%\"/></body></html>\n").encodeToByteArray())
    for (s in book.sections) {
        report.budget.check()
        zip.add("OEBPS/" + s.file, s.xhtml.encodeToByteArray())
        s.xhtml = ""
    }
    for (r in book.resources) zip.add("OEBPS/" + r.path, r.data.bytes, r.data.from, r.data.to, packed = packed(r.mime))
    return zip.finish()
}

/** The whole conversion. Throws [MobiError] on anything it refuses. */
internal fun convertToEpub(input: ByteArray, checkpoint: () -> Unit = {}): Conversion {
    val report = Report(Budget(checkpoint))
    try {
        val opened = openMobi(input, report.budget)
        val main = opened.kf8 ?: opened.mobi6!!
        report.compression = when (main.header.compression) { 1 -> "none"; 2 -> "PalmDOC"; else -> "HUFF" }
        report.kind = if (opened.kf8 != null && opened.mobi6 != null) MobiFormat.Dual else if (opened.kf8 != null) MobiFormat.Kf8 else MobiFormat.Mobi6
        val book = if (opened.kf8 != null) {
            try {
                readKf8(opened.kf8, input, report)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is MobiError && (e.failure == MobiFailure.Drm || e.failure == MobiFailure.TooLarge)) throw e
                val mobi6 = opened.mobi6 ?: throw e
                // A half-read KF8 must not leave its numbers in the report.
                report.fellBack = true
                report.sourceChars = 0; report.outChars = 0; report.links = 0; report.deadLinks = 0
                readMobi6(mobi6, input, report)
            }
        } else {
            readMobi6(opened.mobi6!!, input, report)
        }
        return Conversion(writeEpub(book, report), report, book)
    } catch (e: MobiError) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Anything else a broken file provokes (a bad number, a missing tag) is a clean refusal too.
        throw MobiError(MobiFailure.Corrupt, e.toString())
    }
}

/**
 * [MobiConverter] on the calling thread; the web's worker calls this. [checkpoint] runs often
 * during the work: throwing from it stops the conversion, a [CancellationException] above all.
 * Kindle files only; [convertDocument] takes the other formats too.
 */
fun convertMobi(input: ByteArray, checkpoint: () -> Unit = {}): MobiConversion = refusing { convertToEpub(input, checkpoint) }

/** Runs [convert] and turns what a file may provoke into [MobiConversion.Failed]. */
internal inline fun refusing(convert: () -> Conversion): MobiConversion = try {
    val c = convert()
    val m = c.book.meta
    MobiConversion.Converted(
        c.epub,
        MobiMetadata(m.identifier, m.title, m.creators, m.language, m.publisher, m.description, m.subjects, m.date, m.rights, c.report.kind, c.report.hasCover),
    )
} catch (e: MobiError) {
    MobiConversion.Failed(e.failure, e.message.orEmpty())
} catch (e: Error) {
    // By name: commonMain has neither class. Any other Error says nothing about the book.
    when (e::class.simpleName) {
        "OutOfMemoryError" -> MobiConversion.Failed(MobiFailure.TooLarge, e.toString())
        "StackOverflowError" -> MobiConversion.Failed(MobiFailure.Corrupt, "Book nested too deep: $e")
        else -> throw e
    }
}

class MobiConverterImpl : MobiConverter {
    override suspend fun convert(input: ByteArray, fileName: String?): MobiConversion = withContext(Dispatchers.Default) { convertDocument(input, fileName) { ensureActive() } }
}
