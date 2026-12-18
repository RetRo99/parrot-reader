package com.retro99.books.data

import co.touchlab.kermit.Logger
import com.retro99.base.AppInitializer
import com.retro99.database.api.library.LibraryBooksDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * A library book that appears after a copy was downloaded (an import of the same file, a Parrot Cloud pull) is linked
 * to that copy instead of standing beside it. The books present when Parrot starts are not looked at again, but that is
 * only a saving: what keeps a pair the person unlinked apart is the decision a plain Unlink records, which every
 * way a book can look new again (a re-download, an import, a Parrot Cloud pull, a profile switch) meets in the service.
 */
@Single(binds = [AppInitializer::class])
internal class CopyFingerprintLinkingStartup(
    @Provided private val library: LibraryBooksDatabase,
    private val service: CopyFingerprintService,
) : AppInitializer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val logger = Logger.withTag("CopyFingerprintLinkingStartup")

    override fun initialize() {
        scope.launch {
            // No profile database to watch yet (first launch, before a profile exists): look again in a while.
            while (true) {
                watch()
                delay(RETRY_MS)
            }
        }
    }

    private suspend fun watch() {
        run {
            var known: Set<String>? = null
            try {
                library.observeLibraryBooks().collect { books ->
                    val before = known
                    known = books.mapTo(HashSet()) { book -> book.libraryBookId }
                    if (before != null) {
                        try {
                            service.libraryBooksAdded(books.filter { book -> book.libraryBookId !in before })
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            logger.w(e) { "Could not link a new library book to its downloaded copy" }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.w(e) { "Not watching the library for downloaded copies" }
            }
        }
    }

    private companion object {
        const val RETRY_MS = 30_000L
    }
}
