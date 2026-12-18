package com.retro99.books.data

import co.touchlab.kermit.Logger
import com.github.michaelbull.result.get
import com.retro99.base.book.BookFingerprintId
import com.retro99.base.server.ServerType
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.CopyFingerprints
import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkDecision
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.model.links.pairKey
import com.retro99.database.api.library.CopyFingerprintDatabase
import com.retro99.database.api.library.CopyFingerprintEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.server.api.ServerRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock

/**
 * The file that names a copy holding several: its ebook, else its narrated EPUB (`readaloud`), else its audiobook.
 * Null when it has none. See docs/release-1.0/COPY-IDENTITY-RULE.md.
 */
internal fun namingFingerprint(rows: List<CopyFingerprintEntity>): CopyFingerprintEntity? =
    NAMING_ORDER.firstNotNullOfOrNull { role -> rows.firstOrNull { row -> row.fileRole == role } }

private val NAMING_ORDER = listOf("ebook", "readaloud", "audiobook")

private fun namingRank(role: String): Int = NAMING_ORDER.indexOf(role).let { rank -> if (rank < 0) NAMING_ORDER.size else rank }

/** The library id the copy's naming file gives it in [namespace] (BookFingerprintId); null when it has no fingerprint. */
internal fun fingerprintLibraryId(namespace: String, rows: List<CopyFingerprintEntity>): String? =
    namingFingerprint(rows)?.let { naming -> BookFingerprintId.bookIdFor(namespace, naming.algorithm, naming.hash) }

/**
 * Remembers what each downloaded copy's files hash to and links a copy to the library book that holds the same
 * file (docs/release-1.0/BOOK-FINGERPRINT-DESIGN.md, stage S3). Both orders work: a download of a file the
 * library already has ([record]) and an import of a file already downloaded ([libraryBookAdded]).
 *
 * Links go through [BookLinksRepository.link], so one source per link, merging and the sync outbox are the
 * existing ones. A pair the person decided about ("not the same book", or a plain Unlink, both kept as decisions) is left
 * alone whatever the watcher sees again. A copy already linked to a library book keeps that link, with one exception:
 * a link this service made from a lower-ranking file (an audiobook that arrived before the ebook) moves to the library
 * book the better file names, while nobody has touched it. A Dropbox copy is fingerprinted but never linked (design 4.4
 * is the owner's open decision).
 */
@Single(binds = [CopyFingerprints::class])
internal class CopyFingerprintService(
    @Provided private val fingerprints: CopyFingerprintDatabase,
    @Provided private val library: LibraryBooksDatabase,
    @Provided private val links: BookLinksRepository,
    @Provided private val registry: ServerRegistry,
) : CopyFingerprints {

    private val logger = Logger.withTag("CopyFingerprintService")
    private val mutex = Mutex()

    override suspend fun record(serverId: String, copyUuid: String, fileRole: String, algorithm: String, hash: String, size: Long) {
        mutex.withLock {
            fingerprints.upsert(CopyFingerprintEntity(serverId, copyUuid, fileRole, algorithm, hash, size, Clock.System.now().toString()))
            quietly { linkCopy(serverId, copyUuid, fingerprints.forCopy(serverId, copyUuid)) }
        }
    }

    /** A library book appeared (import, Parrot Cloud pull, a rename): link the downloaded copies that hold its file. */
    suspend fun libraryBookAdded(book: LibraryBookEntity) = libraryBooksAdded(listOf(book))

    /** One read of the fingerprints for any number of new books; nothing to do while no copy has been fingerprinted. */
    suspend fun libraryBooksAdded(books: List<LibraryBookEntity>) {
        val hashes = books.mapNotNull { book -> book.sourceContentHashAlgorithm?.let { algorithm -> book.sourceContentHash?.let { hash -> algorithm to hash } } }.toSet()
        if (hashes.isEmpty()) return
        mutex.withLock {
            fingerprints.all().groupBy { row -> row.serverId to row.copyUuid }.forEach { (copy, rows) ->
                val naming = namingFingerprint(rows) ?: return@forEach
                if ((naming.algorithm to naming.hash) in hashes) quietly { linkCopy(copy.first, copy.second, rows) }
            }
        }
    }

    private suspend fun linkCopy(serverId: String, copyUuid: String, rows: List<CopyFingerprintEntity>) {
        val naming = namingFingerprint(rows) ?: return
        val source = when (registry.getServer(serverId)?.type) {
            ServerType.Storyteller -> CopySource.Storyteller
            ServerType.Audiobookshelf -> CopySource.Audiobookshelf
            else -> return // Dropbox waits for the owner's answer; a server that is gone has no copy to link
        }
        if (!fingerprints.copyExists(serverId, copyUuid)) return // a deleted copy leaves no link
        val book = library.findLibraryBookBySourceHash(naming.algorithm, naming.hash) ?: return
        val copy = CopyKey(source, copyUuid)
        val target = CopyKey(CopySource.Library, book.libraryBookId)
        val decisions = links.observeDecisions().first()
        if (decisions[pairKey(copy, target)]?.type?.blocksAutoLink == true) return
        val all = links.observeLinks().first()
        val current = all.firstOrNull { link -> copy in link.members }
        val currentLibrary = current?.members?.firstOrNull { member -> member.source == CopySource.Library }
        when {
            currentLibrary == target -> return
            // An Err is a source that repeats (the library book has another copy of this kind): the person's link stays.
            currentLibrary == null -> if (links.link(copy, target).get() != null) markAuto(copy, target)
            current != null && canMove(current, currentLibrary, copy, naming, rows, decisions) && all.none { link -> target in link.members && link.members.any { member -> member.source == source } } -> {
                links.unlink(copy, blockSuggestions = false)
                if (links.link(copy, target).get() != null) markAuto(copy, target) else if (links.link(copy, currentLibrary).get() != null) markAuto(copy, currentLibrary)
            }
        }
    }

    /** Only a link this service made, still just the copy and one library book, and made by a file that ranks below [naming]. */
    private suspend fun canMove(
        link: BookLink,
        currentKey: CopyKey,
        copy: CopyKey,
        naming: CopyFingerprintEntity,
        rows: List<CopyFingerprintEntity>,
        decisions: Map<String, LinkDecision>,
    ): Boolean {
        if (link.members != setOf(copy, currentKey) || decisions[pairKey(copy, currentKey)]?.type != LinkDecisionType.AutoLinked) return false
        val linked = library.getLibraryBookById(currentKey.id) ?: return false
        val matching = rows.filter { row -> row.algorithm == linked.sourceContentHashAlgorithm && row.hash == linked.sourceContentHash }
        return matching.isNotEmpty() && matching.all { row -> namingRank(row.fileRole) > namingRank(naming.fileRole) }
    }

    private suspend fun markAuto(copy: CopyKey, library: CopyKey) {
        links.decide(copy, library, LinkDecisionType.AutoLinked)
    }

    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.w(e) { "Could not link a downloaded copy to its library book" }
        }
    }
}
