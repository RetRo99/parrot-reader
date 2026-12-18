package com.retro99.parrot.di

import com.github.michaelbull.result.get
import com.retro99.catalogue.domain.AcquisitionState
import com.retro99.catalogue.domain.CatalogueAcquisitionManager
import com.retro99.catalogue.domain.CatalogueAcquisitionRequest
import com.retro99.catalogue.domain.CatalogueRequestOutcome
import com.retro99.server.api.CatalogueAcquisitionRepository
import com.retro99.server.api.CatalogueFeedDocument
import com.retro99.server.api.CatalogueRepositoryProvider
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.user.api.UserRegistry
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/** QA-BUG-2255: a download still running when the graph closed kept reading the deleted test database and failed the next test. */
class CatalogueQueueClosesWithGraphTest {

    @Test
    fun `closing the graph stops the catalogue queue's running download`() {
        val fileRequested = CompletableDeferred<Unit>()
        val graph = RealAppGraph { request ->
            if (request.url.encodedPath.endsWith("/one")) {
                fileRequested.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    // Work still finishing after the cancel, like a database read already under way.
                    withContext(NonCancellable) { delay(500) }
                }
            }
            respond(FEED, headers = headersOf(HttpHeaders.ContentType, "application/opds+json"))
        }
        val queue = graph.koin.get<CatalogueAcquisitionManager>()
        graph.use {
            runBlocking {
                withTimeout(20_000) {
                    val users = graph.koin.get<UserRegistry>()
                    users.createProfile("a", "A", null)
                    users.setActiveProfile("a")
                    val source = graph.koin.get<ServerRegistry>().addServerWithId("source", "Books", ServerType.Opds, ROOT)
                    val repository = assertNotNull(graph.koin.get<CatalogueRepositoryProvider>().getRepository(source.id))
                    val document = assertIs<CatalogueFeedDocument>(repository.getRoot().get())
                    val publication = document.publications.single()
                    val locator = assertNotNull(
                        assertIs<CatalogueAcquisitionRepository>(repository)
                            .locate(document, publication, publication.acquisitionChoices.single()),
                    )
                    val outcome = queue.request(
                        CatalogueAcquisitionRequest(
                            sourceId = source.id,
                            publicationKey = locator.publicationKey,
                            representationKey = locator.representationKey,
                            detailIdentity = null,
                            listingUrl = locator.documentUrl,
                            title = "Book",
                            author = null,
                            coverReference = null,
                            catalogueName = "Books",
                        ),
                    )
                    assertIs<CatalogueRequestOutcome.Queued>(outcome)
                    fileRequested.await()
                    queue.observeAcquisitions().first { all -> all.any { it.state == AcquisitionState.Downloading } }
                }
            }
        }

        val scope = privateScope(queue)
        assertTrue(scope.coroutineContext.job.isCompleted, "the queue's work was still running when the graph closed")
    }

    private fun privateScope(queue: Any): CoroutineScope = queue.privateField("scope") as CoroutineScope

    private companion object {
        const val ROOT = "https://books.example/opds/"
        const val FEED = """{"metadata":{"title":"Books"},"publications":[{"metadata":{"title":"Book","identifier":"urn:book:1","language":"en"},"links":[{"href":"one","rel":"http://opds-spec.org/acquisition/open-access","type":"application/epub+zip"}]}]}"""
    }
}
