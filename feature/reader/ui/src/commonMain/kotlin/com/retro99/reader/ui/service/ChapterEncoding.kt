package com.retro99.reader.ui.service

/** How a chapter's bytes are written: [name] is lower case ("utf-8", "utf-16le", "utf-16be", "iso-8859-1", "windows-1252", "us-ascii"), [bomLength] the byte order mark to skip and write back. */
class ChapterEncoding(val name: String, val bomLength: Int)

private const val DECLARATION_SCAN = 200
private val DECLARED = Regex("^<\\?xml[^>]*?encoding\\s*=\\s*[\"']([A-Za-z0-9_.:-]+)[\"']", RegexOption.IGNORE_CASE)
private val SINGLE_BYTE = setOf("iso-8859-1", "windows-1252", "us-ascii")

/**
 * The encoding of a chapter from its first bytes: the byte order mark, else the first characters of an XML
 * text in UTF-16, else the XML declaration, else UTF-8 (the XML default). Null when it is not one the
 * iPhone can read and write back (UTF-32, Shift_JIS, a UTF-16 declaration over single byte text): the chapter is left as it is.
 */
fun chapterEncoding(head: ByteArray): ChapterEncoding? {
    fun at(i: Int) = if (i < head.size) head[i].toInt() and 0xFF else -1
    if (at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF) return ChapterEncoding("utf-8", 3)
    if (at(0) == 0xFF && at(1) == 0xFE) return if (at(2) == 0 && at(3) == 0) null else ChapterEncoding("utf-16le", 2)
    if (at(0) == 0xFE && at(1) == 0xFF) return ChapterEncoding("utf-16be", 2)
    if (at(0) == 0x3C && at(1) == 0x00 && at(2) != 0x00) return ChapterEncoding("utf-16le", 0)
    if (at(0) == 0x00 && at(1) == 0x3C) return ChapterEncoding("utf-16be", 0)
    if (at(0) == 0x00 || at(1) == 0x00) return null
    val text = CharArray(minOf(head.size, DECLARATION_SCAN)) { (head[it].toInt() and 0xFF).toChar() }.concatToString()
    val declared = DECLARED.find(text)?.groupValues?.get(1)?.lowercase() ?: return ChapterEncoding("utf-8", 0)
    return when {
        declared == "utf-8" || declared == "utf8" -> ChapterEncoding("utf-8", 0)
        declared == "latin1" -> ChapterEncoding("iso-8859-1", 0)
        declared == "ascii" -> ChapterEncoding("us-ascii", 0)
        declared in SINGLE_BYTE -> ChapterEncoding(declared, 0)
        else -> null
    }
}

private val XML_DECLARATION = Regex("^(\\s*<\\?xml[^>]*?encoding\\s*=\\s*)([\"'])[A-Za-z0-9_.:-]+\\2", RegexOption.IGNORE_CASE)

// charset=... in <meta charset="x"> and in <meta http-equiv content="text/html; charset=x">
private val META_CHARSET = Regex("(<meta\\b[^>]*?\\bcharset\\s*=\\s*[\"']?)[A-Za-z0-9_.:-]+", RegexOption.IGNORE_CASE)

/**
 * [text] with its XML declaration and its HTML <meta charset> saying utf-8: a chapter written in another
 * encoding is handed to Readium as UTF-8 (its HTML injection reads UTF-8 only; a UTF-16 chapter stays
 * blank otherwise), and a page that still said UTF-16 would be read wrongly.
 */
fun declareUtf8(text: String): String =
    META_CHARSET.replace(
        XML_DECLARATION.replace(text) { "${it.groupValues[1]}${it.groupValues[2]}utf-8${it.groupValues[2]}" },
    ) { "${it.groupValues[1]}utf-8" }
