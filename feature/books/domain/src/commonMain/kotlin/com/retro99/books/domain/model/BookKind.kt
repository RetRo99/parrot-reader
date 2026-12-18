package com.retro99.books.domain.model

/**
 * The file format of a book's ebook file. Orthogonal to [BookType]: a readaloud is an EPUB
 * with narration, a PDF or comic is always [BookType.EBOOK]. [value] is what
 * `media_files.kind` stores; `cbz` names the container so a later `cbr` needs no rename.
 * [mimeTypes] are those other apps and catalogues use for it; the intent filters and Info.plist list the same.
 * Kindle files have no kind of their own: they become EPUBs at import, see [MOBI_EXTENSIONS].
 */
enum class BookKind(val value: String, val mimeTypes: List<String>) {
    EPUB("epub", listOf("application/epub+zip")),
    PDF("pdf", listOf("application/pdf")),
    COMIC("cbz", listOf("application/vnd.comicbook+zip", "application/x-cbz"));

    companion object {
        /** Null and unknown values read as EPUB: rows from before the kind existed. */
        fun fromValue(value: String?): BookKind = entries.find { it.value == value } ?: EPUB

        /**
         * The kind from the file's content, never its name. [header] is the file's first
         * bytes, [entryNames] its ZIP entries (null when it is not a readable ZIP). "%PDF-" is a
         * PDF; a ZIP whose first entry is the EPUB mimetype, or that has an EPUB container, is
         * an EPUB (an EPUB without a package document is refused later by the EPUB checks);
         * any other ZIP that is mostly pictures is a comic. Null means refuse.
         */
        fun detect(header: ByteArray, entryNames: List<String>?): BookKind? {
            if (header.startsWith(PDF_MAGIC)) return PDF
            if (entryNames == null || !header.startsWith(ZIP_MAGIC)) return null
            if (header.hasEpubMimetypeFirst() || EPUB_CONTAINER in entryNames) return EPUB
            val files = entryNames.filter { name ->
                !name.endsWith("/") && !name.startsWith("__MACOSX/") && name.substringAfterLast('/') !in IGNORED_FILES
            }
            val pictures = files.count { it.substringAfterLast('.', "").lowercase() in PICTURE_EXTENSIONS }
            return if (pictures > 0 && pictures * 2 >= files.size) COMIC else null
        }

        /** How many leading bytes [detect] needs. */
        const val HEADER_BYTES: Int = 64

        private val PDF_MAGIC = "%PDF-".encodeToByteArray()
        private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
        private const val EPUB_CONTAINER = "META-INF/container.xml"
        private val IGNORED_FILES = setOf("ComicInfo.xml", "Thumbs.db", ".DS_Store")
        private val PICTURE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "bmp")

        private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
            size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

        // Local header: name length at 26, extra length at 28, name at 30, then a stored mimetype.
        private fun ByteArray.hasEpubMimetypeFirst(): Boolean {
            if (size < 30) return false
            val nameLength = (this[26].toInt() and 0xFF) or ((this[27].toInt() and 0xFF) shl 8)
            val extraLength = (this[28].toInt() and 0xFF) or ((this[29].toInt() and 0xFF) shl 8)
            val name = copyOfRange(30, minOf(size, 30 + nameLength)).decodeToString()
            val dataStart = 30 + nameLength + extraLength
            if (name != "mimetype" || dataStart >= size) return false
            return copyOfRange(dataStart, size).decodeToString().startsWith("application/epub+zip")
        }
    }
}

/**
 * Kindle files a person can pick. The file pickers convert them to EPUB, so no [BookKind] names
 * them; the content decides, the names only let the picker offer them. The intent filters,
 * Info.plist and the web manifest list these too. [MOBI_MIME_TYPES] are apart from
 * [BookKind.mimeTypes] because catalogues and OPDS read those, and no server book is converted.
 */
val MOBI_EXTENSIONS: List<String> = listOf("mobi", "azw3", "azw", "prc")
val MOBI_MIME_TYPES: List<String> = listOf("application/x-mobipocket-ebook", "application/vnd.amazon.ebook")

/**
 * Document files a person can pick that the file pickers convert to EPUB, like [MOBI_EXTENSIONS]:
 * FB2 (also zipped: ".fb2.zip" ends in "zip", "fbz"), plain text, one HTML file and Word. The content
 * and the converter decide what is a book; a ZIP that holds none of these stays what the checker
 * made of it. Must equal the converter's own list (DocumentFileTest in feature/books/data).
 * [DOCUMENT_MIME_TYPES] are only the ones another app can hand over without a useful name; plain
 * text and HTML are left out so that Parrot is not offered every shared text.
 */
val DOCUMENT_EXTENSIONS: List<String> = listOf("fb2", "fbz", "zip", "txt", "html", "htm", "xhtml", "docx")
val DOCUMENT_MIME_TYPES: List<String> = listOf(
    "application/x-fictionbook+xml",
    "application/x-fb2+zip",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
)
