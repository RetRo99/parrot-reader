package com.retro99.books.domain.model

actual object ReaderCapabilities {
    actual val readableKinds: Set<BookKind> = setOf(BookKind.EPUB, BookKind.PDF, BookKind.COMIC)
    actual val importsAudiobooks: Boolean = true
}
