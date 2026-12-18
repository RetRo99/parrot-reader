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
