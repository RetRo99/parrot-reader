package com.retro99.catalogue.ui.starter

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.catalogue.domain.bundledEditionHashes
import com.retro99.server.api.*
import kotlinx.coroutines.CancellationException

/** The three shipped files use the same publication, provenance and import path as an online edition. */
class BundledClassicCatalogue(private val readResource: suspend (String) -> ByteArray) : BundledClassicRepository {
    suspend fun books(): List<StarterBook> = parseStarterBooks(readResource("files/starter-books.json").decodeToString()).books

    override val serverId = PublicCatalogueSources.BUNDLED_ID
    private val source = PublicCatalogueSources.bundled
    private data class Page(val address: String) : CatalogueTarget
    private val status = CatalogueFetchStatus(checkedAt = 0, fromCache = false, crossOriginPrivateNetwork = false)

    override fun pageAt(address: String): CatalogueTarget? =
        if (address in bundledEditionHashes) Page(address) else null

    override suspend fun getDocument(target: CatalogueTarget): AppResult<CatalogueDocument> {
        val page = target as? Page ?: return missing()
        val book = books().firstOrNull { it.address == page.address } ?: return missing()
        return Ok(CataloguePublicationDocument(publication(book), book.address, null, null, emptyList(), status, page))
    }

    override suspend fun getRoot(): AppResult<CatalogueDocument> = Ok(
        CatalogueFeedDocument(
            metadata = CatalogueFeedMetadata(text(source.name), null, null, emptyList(), "en", null, null),
            navigation = emptyList(), publications = books().map(::publication), groups = emptyList(), facets = emptyList(),
            pagination = CataloguePagination(null, null, null, null), search = null, up = emptyList(),
            responseUrl = source.baseUrl, self = null, referencedBy = null, warnings = emptyList(),
            fetchStatus = status, context = Page(source.baseUrl),
        ),
    )
    override suspend fun discoverSearch(document: CatalogueDocument): AppResult<CatalogueSearch?> = Ok(null)
    override suspend fun search(search: CatalogueSearch, query: CatalogueQuery): AppResult<CatalogueDocument> = missing()

    override fun locate(document: CatalogueDocument, publication: CataloguePublication, choice: CatalogueFileChoice): CatalogueAcquisitionLocator? {
        val listed = when (document) {
            is CataloguePublicationDocument -> document.publication == publication
            is CatalogueFeedDocument -> publication in document.publications
        }
        if (!listed || document.context !is Page || pageAt(publication.publicationKey) == null) return null
        return publication.representationKeyOf(choice)?.let { CatalogueAcquisitionLocator(publication.publicationKey, publication.publicationKey, it) }
    }

    override suspend fun download(locator: CatalogueAcquisitionLocator, sink: CatalogueFileSink): CatalogueDownloadOutcome {
        val book = books().firstOrNull { it.address == locator.documentUrl && it.address == locator.publicationKey }
            ?: return CatalogueDownloadOutcome.Failed(CatalogueDownloadFailure.Refused)
        if (publication(book).choiceForRepresentation(locator.representationKey) == null) return CatalogueDownloadOutcome.Failed(CatalogueDownloadFailure.Refused)
        val file = book.address.substringAfterLast('/') + ".epub"
        if (file !in STARTER_LIBRARY_FILES) return CatalogueDownloadOutcome.Failed(CatalogueDownloadFailure.Refused)
        val bytes = readResource("files/starter-library/$file")
        val size = bytes.size.toLong()
        return try {
            sink.start(size)
            sink.write(bytes, bytes.size)
            CatalogueDownloadOutcome.Complete(size, size)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            CatalogueDownloadOutcome.SinkFailed(error)
        }
    }

    private fun text(value: String) = CatalogueText(mapOf("en" to value))
    private fun missing() = Err(AppError.ApiError(404, CatalogueErrorKind.NotFound.name))

    private fun publication(book: StarterBook): CataloguePublication {
        val link = CatalogueLink(
            rawHref = book.address, resolvedHref = book.address, isTemplate = false, effectiveBaseUri = book.address,
            relations = listOf("http://opds-spec.org/acquisition/open-access"),
            mediaType = CatalogueMediaType("application", "epub+zip", emptyMap()), title = null, lengthBytes = null,
            price = null, indirectAcquisition = null, extras = emptyMap(), target = Page(book.address),
        )
        val download = CatalogueAcquisitionAction.Download(link)
        return CataloguePublication(
            identity = CatalogueIdentity(book.address, CatalogueIdentity.Scope.Nominal), title = text(book.title), updated = null,
            authors = listOf(CatalogueContributor(text(book.author), null, null)), otherContributors = emptyList(),
            languages = listOf("en"), summary = null, content = null, rights = null, publisher = text(source.name),
            published = null, year = null, identifiers = emptyList(), images = emptyList(), links = emptyList(),
            editionLabel = text(source.name), seller = null, lender = null,
            acquisitionChoices = listOf(CatalogueFileChoice(link, download, isOpenable = true)),
            acquisitionAction = download, acquisitionProviderName = null, unsupportedMediaType = null,
        )
    }
}
