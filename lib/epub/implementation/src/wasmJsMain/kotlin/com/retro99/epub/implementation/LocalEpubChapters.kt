@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.epub.implementation

import com.retro99.epub.implementation.check.hasEncryptedContent
import com.retro99.epub.implementation.text.XhtmlTextExtractor
import com.retro99.epub.implementation.zip.ZipArchive
import com.retro99.epub.implementation.zip.localEpubSource

/** Reads a picked EPUB directly from the browser's file, one chapter at a time. */
class LocalEpubChapters private constructor(
    private val archive: ZipArchive,
    private val chapters: List<ManifestItem>,
    val labels: List<String>,
) {
    suspend fun read(index: Int): String? =
        archive.read(chapters[index].path, MAX_TEXT_ENTRY_BYTES)?.decodeToString()
            ?.let { XhtmlTextExtractor.extract(it).text }

    companion object {
        suspend fun open(file: JsAny): LocalEpubChapters {
            val archive = ZipArchive.open(localEpubSource(file))
            if (hasEncryptedContent(archive)) throw ProtectedEpub()
            val book = EpubPackage.read(archive)
            val chapters = book.readingOrder.filter { it.mediaType in xhtmlMediaTypes }
            val titles = book.readTableOfContents(archive).groupBy({ it.href }, { it.title })
            val labels = chapters.mapIndexed { index, chapter ->
                val chapterTitles = titles[chapter.path].orEmpty().filter { it.isNotBlank() }
                chapterTitles.joinToString(" + ").ifBlank { "Chapter ${index + 1}" }
            }
            return LocalEpubChapters(archive, chapters, labels)
        }
    }

    class ProtectedEpub : IllegalArgumentException()
}
