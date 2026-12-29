package com.retro99.books.domain.model

/**
 * The book kinds this platform's reader opens. The picker, catalogue and reader read it, so
 * no device imports a file it cannot open; it grows as each kind's reader lands.
 */
expect object ReaderCapabilities {
    val readableKinds: Set<BookKind>

    /** Whether this platform keeps and plays audiobooks a user adds from their own files (not the web: no player). */
    val importsAudiobooks: Boolean
}

/** Picker extensions for [kinds]. A Kindle or document file imports as an EPUB, so it goes with EPUB. */
fun pickerExtensions(kinds: Set<BookKind>): List<String> = kinds.flatMap { kind ->
    when (kind) {
        BookKind.EPUB -> listOf("epub") + MOBI_EXTENSIONS + DOCUMENT_EXTENSIONS
        BookKind.PDF -> listOf("pdf")
        BookKind.COMIC -> listOf("cbz")
    }
}

/** Types with an import converter. The suggested extension lets the document converter identify formats without magic bytes. */
private val convertibleEbookTypes = mapOf(
    "mobi" to listOf("application/x-mobipocket-ebook", "application/x-mobi"),
    "azw3" to listOf("application/vnd.amazon.ebook", "application/x-azw3"),
    "azw" to listOf("application/x-azw"),
    "prc" to listOf("application/x-palm-database", "application/vnd.palm"),
    "fb2" to listOf("application/x-fictionbook+xml", "application/fb2+xml"),
    "fbz" to listOf("application/x-fb2+zip", "application/fb2+zip"),
    "zip" to listOf("application/zip", "application/x-zip-compressed"),
    "txt" to listOf("text/plain"),
    "html" to listOf("text/html"),
    "xhtml" to listOf("application/xhtml+xml"),
    "docx" to listOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
)

val convertibleEbookMediaTypes: Set<String> = convertibleEbookTypes.values.flatten().toSet()

fun ebookConversionExtension(mediaType: String): String? =
    convertibleEbookTypes.entries.firstOrNull { mediaType in it.value }?.key

fun ebookImportMediaType(extension: String, kinds: Set<BookKind>): String? {
    kinds.firstOrNull { it.value == extension }?.let { return it.mimeTypes.first() }
    if (BookKind.EPUB !in kinds) return null
    val format = if (extension == "htm") "html" else extension
    return convertibleEbookTypes[format]?.first()
}
