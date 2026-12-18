package com.retro99.books.data

import android.content.Context
import com.retro99.analytics.api.Analytics
import com.retro99.books.domain.BookExcerpt
import com.retro99.books.domain.BookExcerptReader
import com.retro99.books.domain.EXCERPT_DOCUMENT_BYTES
import com.retro99.books.domain.excerptDocumentFromHtml
import com.retro99.books.domain.excerptFromPdfPages
import com.retro99.books.domain.firstExcerpt
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.koin.core.annotation.Single
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.toUrl
import java.io.File

/**
 * Reads the first lines of an own book on Android: an EPUB's first documents through Readium (each cut at [EXCERPT_DOCUMENT_BYTES]), a PDF's first
 * pages through pdfbox-android. The whole read ends after [EXCERPT_READ_TIMEOUT_MS], with "text preview unavailable" as its answer.
 */
@Single(binds = [BookExcerptReader::class])
class AndroidBookExcerptReader(
    private val context: Context,
    private val extractor: AndroidEpubMetadataExtractor,
    private val analytics: Analytics,
) : BookExcerptReader {
    // The reader is a single: once per process, not per read.
    private val pdfBox by lazy { PDFBoxResourceLoader.init(context) }

    override suspend fun read(filePath: String, isPdf: Boolean): BookExcerpt? = readExcerptBounded(analytics, Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists()) null else if (isPdf) pdf(file) else epub(file)
    }

    private suspend fun pdf(file: File): BookExcerpt {
        pdfBox
        val readJob = currentCoroutineContext()
        // setupTempFileOnly keeps the parse out of memory; closing the document removes its scratch file, also when this read was given up on and ends later.
        return PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val stripper = PDFTextStripper()
            excerptFromPdfPages(
                (1..minOf(EXCERPT_PDF_PAGES, doc.numberOfPages)).asSequence().map { page ->
                    readJob.ensureActive()
                    stripper.startPage = page
                    stripper.endPage = page
                    stripper.getText(doc).take(EXCERPT_PDF_PAGE_CHARS)
                },
            )
        }
    }

    private suspend fun epub(file: File): BookExcerpt? {
        val asset = extractor.assetRetriever.retrieve(file.toUrl(isDirectory = false)).getOrElse { return null }
        val publication = extractor.publicationOpener.open(asset, allowUserInteraction = false).getOrElse { asset.close(); return null }
        try {
            for (link in publication.readingOrder.take(EXCERPT_EPUB_DOCUMENTS)) {
                val resource = publication.get(link) ?: continue
                val document = try {
                    resource.read(0L until EXCERPT_DOCUMENT_BYTES.toLong()).getOrNull()?.decodeToString()?.let(::excerptDocumentFromHtml)
                } finally {
                    resource.close()
                }
                firstExcerpt(sequenceOf(document ?: continue))?.let { return it }
            }
            return null
        } finally {
            publication.close()
        }
    }
}
