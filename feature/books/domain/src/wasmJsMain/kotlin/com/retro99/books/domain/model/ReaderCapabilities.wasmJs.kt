package com.retro99.books.domain.model

actual object ReaderCapabilities {
    // PDF: pdf.js (web/app/src/wasmJsMain/resources/pdf-glue.mjs). COMIC: the shared Compose comic reader.
    actual val readableKinds: Set<BookKind> = setOf(BookKind.EPUB, BookKind.PDF, BookKind.COMIC)
    actual val importsAudiobooks: Boolean = false
}
