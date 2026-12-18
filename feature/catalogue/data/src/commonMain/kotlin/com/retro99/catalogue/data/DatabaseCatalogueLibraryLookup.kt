package com.retro99.catalogue.data

import com.retro99.catalogue.domain.CatalogueEntryIdentity
import com.retro99.catalogue.domain.CatalogueLibraryLookup
import com.retro99.catalogue.domain.CatalogueLibraryBook
import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.catalogue.CatalogueBookSourcesDatabase
import com.retro99.catalogue.domain.bundledEditionHashes
import com.retro99.server.api.PublicCatalogueSources
import kotlinx.coroutines.CancellationException

/**
 * Answers from the provenance rows of the open profile, joined against books that still
 * exist. With no profile open, or the profile closing meanwhile, nothing is in the library.
 */
internal class DatabaseCatalogueLibraryLookup(
    private val session: ProfileDatabaseSession,
    private val sources: CatalogueBookSourcesDatabase,
    private val activeProfileId: () -> String?,
) : CatalogueLibraryLookup {

    override suspend fun sourceNameForBook(libraryBookId: String): String? {
        val profileId = activeProfileId() ?: return null
        return try {
            session.withProfile(profileId) {
                sources.getForBook(libraryBookId).maxByOrNull { it.acquiredAt }?.catalogueName
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalStateException) {
            null // The profile closed while the shelf was opening.
        }
    }

    override suspend fun libraryBooksFor(
        sourceId: String,
        entries: Collection<CatalogueEntryIdentity>,
    ): Map<CatalogueEntryIdentity, String> = lookup(sourceId, entries, dates = false).mapValues { it.value.libraryBookId }

    override suspend fun libraryDetailsFor(sourceId: String, entries: Collection<CatalogueEntryIdentity>): Map<CatalogueEntryIdentity, CatalogueLibraryBook> = lookup(sourceId, entries, dates = true)

    private suspend fun lookup(sourceId: String, entries: Collection<CatalogueEntryIdentity>, dates: Boolean): Map<CatalogueEntryIdentity, CatalogueLibraryBook> {
        val profileId = activeProfileId() ?: return emptyMap()
        if (entries.isEmpty()) return emptyMap()
        val identities = entries.flatMap { entry -> entry.identities() }
        return try {
            session.withProfile(profileId) {
                val byIdentity = mutableMapOf<String, CatalogueLibraryBook>()
                sources.findInLibrary(sourceId, identities).forEach { match ->
                    val book = CatalogueLibraryBook(match.libraryBookId, match.acquiredAt.takeIf { dates }, match.audiobook)
                    listOfNotNull(match.publicationKey, match.detailIdentity).forEach { identity ->
                        if (identity !in byIdentity) byIdentity[identity] = book
                    }
                }
                if (sourceId == PublicCatalogueSources.BUNDLED_ID) {
                    for (identity in identities.distinct()) {
                        val hash = bundledEditionHashes[identity] ?: continue
                        if (identity !in byIdentity) sources.findLocalEbookBySha256(hash)?.let { id ->
                            byIdentity[identity] = CatalogueLibraryBook(id, null, false)
                        }
                    }
                }
                buildMap {
                    entries.forEach { entry ->
                        entry.identities().firstNotNullOfOrNull(byIdentity::get)?.let { put(entry, it) }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalStateException) {
            emptyMap()
        }
    }

    private fun CatalogueEntryIdentity.identities(): List<String> = listOfNotNull(publicationKey, detailIdentity)
}
