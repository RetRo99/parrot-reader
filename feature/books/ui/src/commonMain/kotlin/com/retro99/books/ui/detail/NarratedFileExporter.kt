package com.retro99.books.ui.detail

import com.retro99.base.ui.sharing.FileSharer
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Sends a narrated edition's EPUB (the audio is inside it) out of Parrot through the platform's share sheet or save dialog. */
@Single
class NarratedFileExporter(@Provided private val sharer: FileSharer) {
    fun share(path: String, title: String) = sharer.shareFile(path, EPUB_MIME, title)

    fun save(path: String, title: String) = sharer.saveFileAs(narratedFileName(title), path, EPUB_MIME, title)

    private companion object {
        const val EPUB_MIME = "application/epub+zip"
    }
}

/** The saved file's name: the title without characters file systems refuse, plus .epub. */
internal fun narratedFileName(title: String): String =
    title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().ifEmpty { "Narrated book" } + ".epub"
