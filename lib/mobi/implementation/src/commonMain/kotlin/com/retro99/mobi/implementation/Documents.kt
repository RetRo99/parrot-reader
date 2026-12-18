// FB2, TXT, HTML and DOCX into the same EPUB writer the Kindle files use.
package com.retro99.mobi.implementation

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.parser.Parser
import com.retro99.mobi.api.DocumentFile
import com.retro99.mobi.api.MobiConversion
import com.retro99.mobi.api.MobiFailure
import com.retro99.mobi.api.MobiFile
import com.retro99.mobi.api.MobiFormat
import com.retro99.mobi.api.MobiLimits
import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** A chapter of text or markup stops here and starts a new file, at a paragraph or block end. */
internal const val MAX_CHAPTER_CHARS = 100_000

/**
 * A TXT is held as bytes, as a String (two bytes a character), as blocks and as markup at once, more than ten
 * times its size (a 100 MB one ran the JVM test heap out of memory). The longest books are a few MB of text.
 */
internal const val MAX_TEXT_FILE_BYTES = 32 shl 20

private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

/**
 * [MobiConverter.convert]'s work on the calling thread (the web's worker calls this): a Kindle
 * file as [convertMobi] does, else FB2, FB2 in a ZIP, DOCX, HTML or TXT. Content decides what it can
 * (the Palm type, "<FictionBook", a ZIP's entries); a TXT or HTML file is told by [fileName].
 * Anything else is [MobiFailure.NotMobi].
 */
fun convertDocument(input: ByteArray, fileName: String?, checkpoint: () -> Unit = {}): MobiConversion {
    if (MobiFile.isMobiFamily(input.copyOf(minOf(input.size, MobiFile.HEADER_BYTES)))) return convertMobi(input, checkpoint)
    return refusing { documentToEpub(input, fileName, checkpoint) }
}

private fun documentToEpub(input: ByteArray, fileName: String?, checkpoint: () -> Unit): Conversion {
    if (input.size > MobiLimits.MAX_INPUT_BYTES) tooLarge("Input over ${MobiLimits.MAX_INPUT_BYTES} bytes")
    val report = Report(Budget(checkpoint))
    try {
        report.budget.read(input.size)
        val stem = fileName?.substringAfterLast('/')?.substringBeforeLast('.', "")?.removeSuffix(".fb2")?.removeSuffix(".FB2")?.takeIf { it.isNotBlank() }
        val id = "urn:parrot:" + crc32(input).toString(16) + "-" + input.size.toString(16)
        val book = if (input.startsWith(ZIP_MAGIC)) {
            zipBook(input, id, stem, report)
        } else {
            val ext = DocumentFile.extensionOf(fileName)
            val head = input.copyOf(minOf(input.size, FB2_HEAD_BYTES)).decodeToString()
            when {
                isFictionBook(head) -> fb2Book(decodeXmlBytes(input), id, stem, report).also { report.kind = MobiFormat.Fb2 }
                ext in HTML_EXTENSIONS -> {
                    val charset = htmlCharset(input, xhtml = ext == "xhtml").takeUnless { hasUtf8Multibyte(input) }
                    htmlBook(decodeDocument(input, charset), id, stem, report).also { report.kind = MobiFormat.Html }
                }
                ext == "txt" -> {
                    if (input.size > MAX_TEXT_FILE_BYTES) tooLarge("A text file over ${MAX_TEXT_FILE_BYTES shr 20} MiB")
                    textBook(decodeDocument(input), id, stem, report).also { report.kind = MobiFormat.Text }
                }
                ext == "fb2" -> corrupt("Not a FictionBook file")
                else -> throw MobiError(MobiFailure.NotMobi, "Not a format of this converter")
            }
        }
        return Conversion(writeEpub(book, report), report, book)
    } catch (e: MobiError) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw MobiError(MobiFailure.Corrupt, e.toString())
    }
}

private val HTML_EXTENSIONS = setOf("html", "htm", "xhtml")

private val IMAGE_ENTRY = Regex(".*\\.(jpe?g|png|gif|webp|avif|bmp)", RegexOption.IGNORE_CASE)

/**
 * FB2 in a ZIP, or a DOCX. An EPUB (a `mimetype` entry) or a comic (half the files pictures, as
 * [com.retro99.books.domain.model.BookKind.detect] says) is [MobiFailure.NotMobi]: the caller keeps it as it is,
 * whatever else is in it. A ZIP of anything else is [MobiFailure.NoBookInZip].
 */
private fun zipBook(input: ByteArray, id: String, stem: String?, report: Report): Book {
    val entries = zipEntries(input)
    // System leftovers (macOS forks, Finder and Explorer caches, a comic's own info file) are not part of the book.
    val files = entries.filter { !it.name.endsWith("/") && !isZipJunk(it.name) }
    if (entries.any { it.name == "mimetype" || it.name == "META-INF/container.xml" }) throw MobiError(MobiFailure.NotMobi, "An EPUB")
    val word = entries.firstOrNull { it.name == "word/document.xml" }
    val pictures = files.count { IMAGE_ENTRY.matches(it.name) }
    if (word == null && pictures > 0 && pictures * 2 >= files.size) throw MobiError(MobiFailure.NotMobi, "A comic")
    files.firstOrNull { it.name.endsWith(".fb2", ignoreCase = true) }?.let { entry ->
        val bytes = zipRead(input, entry, report.budget::output)
        if (!isFictionBook(bytes.copyOf(minOf(bytes.size, FB2_HEAD_BYTES)).decodeToString())) corrupt("Not a FictionBook file")
        report.kind = MobiFormat.Fb2
        return fb2Book(decodeXmlBytes(bytes), id, stem ?: entry.name.substringAfterLast('/').substringBeforeLast('.'), report)
    }
    val document = word ?: throw MobiError(MobiFailure.NoBookInZip, "A ZIP with no FB2 or DOCX in it")
    report.kind = MobiFormat.Docx
    val core = entries.firstOrNull { it.name == "docProps/core.xml" }?.let { zipRead(input, it, report.budget::output).decodeToString() }
    // Pictures: the relationships file maps an id to a path under word/.
    val targets = HashMap<String, String>()
    entries.firstOrNull { it.name == "word/_rels/document.xml.rels" }?.let { rels ->
        for (r in Ksoup.parse(zipRead(input, rels, report.budget::output).decodeToString(), parser = Parser.xmlParser()).getElementsByTag("Relationship")) {
            if (r.attr("TargetMode").equals("External", ignoreCase = true)) continue
            val target = r.attr("Target")
            targets[r.attr("Id")] = if (target.startsWith("/")) target.removePrefix("/") else "word/$target"
        }
    }
    val picture = { rid: String -> targets[rid]?.let { name -> files.firstOrNull { it.name == name } }?.let { zipRead(input, it, report.budget::output) } }
    return docxBook(zipRead(input, document, report.budget::output).decodeToString(), core, id, stem, report, picture)
}

private const val FB2_HEAD_BYTES = 16_384

private fun isZipJunk(name: String): Boolean {
    val file = name.substringAfterLast('/')
    return name.startsWith("__MACOSX/") || file.startsWith("._") ||
        file.equals(".DS_Store", ignoreCase = true) || file.equals("Thumbs.db", ignoreCase = true) || file.equals("ComicInfo.xml", ignoreCase = true)
}

/**
 * Whether [head] (the start of a file) is a FictionBook: its root element, after a byte order mark,
 * the XML declaration, comments and a DOCTYPE, is `FictionBook`. A mention of the word somewhere in a text is not.
 */
internal fun isFictionBook(head: String): Boolean {
    var i = 0
    while (true) {
        while (i < head.length && (head[i].isWhitespace() || head[i] == '\uFEFF')) i++
        val end = when {
            head.startsWith("<?", i) -> head.indexOf("?>", i).let { if (it < 0) return false else it + 2 }
            head.startsWith("<!--", i) -> head.indexOf("-->", i).let { if (it < 0) return false else it + 3 }
            head.startsWith("<!DOCTYPE", i, ignoreCase = true) -> {
                val bracket = head.indexOf('[', i)
                val close = head.indexOf('>', i)
                // An internal subset is in brackets and holds `>` of its own.
                val from = if (bracket in 0 until (if (close < 0) head.length else close)) head.indexOf("]", bracket).let { if (it < 0) return false else it } else i
                head.indexOf('>', from).let { if (it < 0) return false else it + 1 }
            }
            else -> break
        }
        i = end
    }
    return head.startsWith("<FictionBook", i) && head.getOrNull(i + 12)?.let { it.isWhitespace() || it == '>' || it == '/' } == true
}

internal class ZipEntry(val name: String, val method: Int, val size: Long, val offset: Int)

private fun ByteArray.le16(i: Int) = (this[i].toInt() and 255) or ((this[i + 1].toInt() and 255) shl 8)
private fun ByteArray.le32(i: Int) = le16(i).toLong() or (le16(i + 2).toLong() shl 16)

/** The entries of a ZIP from its closing directory, as a file of this size can be trusted to say. Not ZIP64. */
internal fun zipEntries(b: ByteArray): List<ZipEntry> {
    var end = b.size - 22
    val floor = maxOf(0, b.size - 22 - 65535)
    while (end >= floor && b.le32(end) != 0x06054b50L) end--
    if (end < floor) corrupt("No ZIP directory")
    val count = b.le16(end + 10)
    var at = b.le32(end + 16).toInt()
    if (count > MobiLimits.MAX_EPUB_FILES) tooLarge("ZIP with $count entries")
    val out = ArrayList<ZipEntry>()
    repeat(count) {
        if (at < 0 || at + 46 > b.size || b.le32(at) != 0x02014b50L) corrupt("Bad ZIP directory")
        val nameLength = b.le16(at + 28)
        val extra = b.le16(at + 30)
        val comment = b.le16(at + 32)
        if (at + 46 + nameLength > b.size) corrupt("Bad ZIP directory")
        val name = b.copyOfRange(at + 46, at + 46 + nameLength).decodeToString()
        out += ZipEntry(name, b.le16(at + 10), b.le32(at + 24), b.le32(at + 42).toInt())
        at += 46 + nameLength + extra + comment
    }
    return out
}

/** One entry's bytes. [charged] hears every byte it takes, and a size past the limits is refused before it is held. */
internal fun zipRead(b: ByteArray, e: ZipEntry, charged: (Long) -> Unit): ByteArray {
    if (e.size > MobiLimits.MAX_TEXT_BYTES) tooLarge("ZIP entry of ${e.size} bytes")
    if (e.offset < 0 || e.offset + 30 > b.size || b.le32(e.offset) != 0x04034b50L) corrupt("Bad ZIP entry")
    val start = e.offset + 30 + b.le16(e.offset + 26) + b.le16(e.offset + 28)
    if (start > b.size) corrupt("Bad ZIP entry")
    return when (e.method) {
        0 -> {
            if (start + e.size > b.size) corrupt("ZIP entry cut short")
            charged(e.size)
            b.copyOfRange(start, start + e.size.toInt())
        }
        8 -> inflate(b, start, { charged(it.toLong()) })
        else -> corrupt("ZIP method ${e.method}")
    }
}

/**
 * The non-Western charset declared in the first 1000 bytes. HTML prefers a meta declaration,
 * with the XML declaration as a fallback for older files. XHTML gives the XML declaration priority.
 * Western declarations still fall back to detection because older files often mislabel their text.
 */
internal fun htmlCharset(b: ByteArray, xhtml: Boolean = false): String? {
    val head = b.copyOf(minOf(b.size, 1000)).decodeToString()
        .replace(Regex("<!--.*?(-->|$)", RegexOption.DOT_MATCHES_ALL), "")
        .replace(Regex("<script\\b.*?(</script>|$)", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
    val xml = XML_CHARSET.find(head)?.groupValues?.get(1)
    val name = if (xhtml) xml ?: metaCharset(head) else metaCharset(head) ?: xml
    return name?.takeUnless { it.lowercase().replace("_", "-") in WESTERN_CHARSETS }
}

private val XML_CHARSET = Regex("""^[\s\uFEFF]*<\?xml\b[^>]*?encoding\s*=\s*["']([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
private val META_OPEN = Regex("""<meta(?=[\s/>])""", RegexOption.IGNORE_CASE)
private val TAG_OPEN = Regex("""<(?:/?[A-Za-z]|[!?])""")
private val CHARSET_NAME = Regex("""[A-Za-z0-9_-]+""")
private val CONTENT_CHARSET = Regex("""(?:^|[;\s])charset\s*=\s*["']?([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)

private fun metaCharset(head: String): String? =
    Ksoup.parse(repairMetaQuotes(head)).select("meta").firstNotNullOfOrNull { meta ->
        meta.attr("charset").trim().takeIf(CHARSET_NAME::matches)
            ?: meta.attr("content").takeIf { content ->
                val pragma = meta.attr("http-equiv")
                // Some older exports use an unrecognized pragma but still name the HTML media type.
                pragma.equals("Content-Type", ignoreCase = true) ||
                    pragma.isNotEmpty() && content.substringBefore(';').trim().equals("text/html", ignoreCase = true)
            }?.let { CONTENT_CHARSET.find(it)?.groupValues?.get(1) }
    }

/** Keeps a broken meta quote from consuming the next tag while preserving quoted greater-than signs. */
private fun repairMetaQuotes(head: String): String {
    val repaired = StringBuilder(head)
    var scannedThrough = 0
    for (open in META_OPEN.findAll(head)) {
        if (open.range.first < scannedThrough) continue
        var i = open.range.last + 1
        while (i < head.length && head[i] != '>') {
            val quote = head[i]
            if (quote == '"' || quote == '\'') {
                val close = head.indexOf(quote, i + 1)
                val bracket = head.indexOf('>', i + 1).takeIf { it >= 0 } ?: head.length
                val nextTag = if (bracket < close) TAG_OPEN.find(head, bracket + 1)?.range?.first else null
                val afterQuote = head.getOrNull(close + 1)
                val validClose = afterQuote == null || afterQuote.isWhitespace() || afterQuote == '>' || afterQuote == '/'
                // Tag-like text can be part of the value if the quote ends at a valid delimiter.
                if (close < 0 || !validClose && nextTag != null && close > nextTag) {
                    // Keep positions stable so later meta candidates can still be scanned.
                    for (j in i until bracket) repaired[j] = ' '
                    i = bracket
                    break
                }
                i = close
            }
            i++
        }
        scannedThrough = i
    }
    return repaired.toString()
}

private val WESTERN_CHARSETS = setOf("iso-8859-1", "windows-1252", "latin1", "latin-1", "us-ascii", "ascii", "cp1252", "cp-1252", "iso8859-1", "iso-8859-15")

/** An XML or HTML file's bytes as text: its BOM, its declared encoding, else what the bytes look like. */
internal fun decodeXmlBytes(b: ByteArray): String {
    val head = b.copyOf(minOf(b.size, 200)).decodeToString()
    val declared = Regex("encoding\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)
    return decodeDocument(b, declared)
}

internal fun sectionFile(i: Int) = "s" + (i + 1).toString().padStart(4, '0') + ".xhtml"

/** A whole XHTML page for [body] (markup already escaped), which is charged to [report]. */
internal fun xhtmlPage(title: String, body: String, report: Report, head: String = ""): String {
    report.budget.output(2L * body.length)
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>${esc(title)}</title>$head</head><body>$body</body></html>\n"
}

internal fun imageType(b: ByteArray): Pair<String, String>? = when {
    b.size > 3 && b[0] == 0xff.toByte() && b[1] == 0xd8.toByte() -> "jpg" to "image/jpeg"
    b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "png" to "image/png"
    b.size > 6 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() -> "gif" to "image/gif"
    b.size > 12 && b.copyOfRange(0, 4).decodeToString() == "RIFF" && b.copyOfRange(8, 12).decodeToString() == "WEBP" -> "webp" to "image/webp"
    else -> null
}

@OptIn(ExperimentalEncodingApi::class)
internal fun decodeBase64(s: String): ByteArray? = try {
    Base64.Mime.decode(s)
} catch (_: IllegalArgumentException) {
    null
}

/** A book's identifier, title and so on for formats that carry little: [title] is the file's name when the file names none. */
internal fun plainMeta(id: String, title: String?, stem: String?, creators: List<String> = emptyList(), language: String? = null, description: String? = null) =
    Meta(
        identifier = id,
        title = title?.trim()?.take(MobiLimits.MAX_TITLE_CHARS)?.takeIf { esc(it).isNotBlank() } ?: stem?.take(MobiLimits.MAX_TITLE_CHARS) ?: "Untitled",
        creators = creators.map { it.trim() }.filter { it.isNotEmpty() },
        language = language?.trim()?.takeIf { it.isNotEmpty() } ?: "und",
        publisher = null,
        description = description?.trim()?.takeIf { it.isNotEmpty() },
        subjects = emptyList(),
        date = null,
        rights = null,
    )
