package com.retro99.catalogue.ui.starter

import com.github.michaelbull.result.get
import com.retro99.books.domain.FileImportManager
import com.retro99.books.domain.StarterLibrary
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import resources.catalogue.ui.Res
import kotlin.coroutines.cancellation.CancellationException

/**
 * Standard Ebooks editions (public domain texts; their own work is CC0), shipped in
 * files/starter-library/ and imported like picked files, so they read offline and on the web
 * without Parrot Connector. About 2.2 MB together: covers make most of it.
 */
@Single(binds = [StarterLibrary::class])
class BundledStarterLibrary(
    @Provided private val importer: FileImportManager,
) : StarterLibrary {

    @OptIn(ExperimentalResourceApi::class)
    override suspend fun add(skip: Set<String>, onAdded: suspend (String, String) -> Unit): Boolean {
        var all = true
        for (fileName in STARTER_LIBRARY_FILES - skip) {
            try {
                val imported = importer.importEpubBytes(fileName, Res.readBytes("files/starter-library/$fileName"))
                val book = imported.get()
                if (book != null) onAdded(fileName, book.libraryBookId) else all = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The next one may still go in; an empty shelf keeps the free classics row.
                all = false
            }
        }
        return all
    }
}

/** Imported in this order; the shelf sorts them its own way. */
internal val STARTER_LIBRARY_FILES = listOf(
    "the-adventures-of-sherlock-holmes.epub",
    "frankenstein.epub",
    "pride-and-prejudice.epub",
)
