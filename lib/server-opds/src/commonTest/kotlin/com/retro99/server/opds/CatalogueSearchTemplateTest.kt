package com.retro99.server.opds

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.base.server.ServerType
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.*
import com.retro99.server.implementation.CatalogueAccessStoreImpl
import com.retro99.server.implementation.OpdsCredentialStoreImpl
import com.retro99.opds.api.*
import com.retro99.opds.implementation.transport.KtorOpdsTransport
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class CatalogueSearchTemplateTest {
    private val root = "https://www.gutenberg.org/ebooks.opds/"
    // A catalogue that is not Project Gutenberg but advertises its description.
    private val otherRoot = "https://catalogue.example/ebooks.opds/"
    private val feed = """<feed xmlns="http://www.w3.org/2005/Atom"><id>urn:feed</id><title>Project Gutenberg</title><link rel="search" type="application/opensearchdescription+xml" href="https://www.gutenberg.org/catalog/osd-books.xml"/></feed>"""

    private fun TestScope.repository(
        config: ServerConfig,
        urls: MutableList<String>,
        httpsSearchFails: Throwable? = null,
        beforeResponse: suspend () -> Unit = {},
    ): OpdsCatalogueRepository {
        val preferences = InMemoryPreferences()
        val engine = MockEngine(MockEngineConfig().apply {
            // HTTP responses and the catalogue deadline must run on the same virtual clock.
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                urls += request.url.toString()
                beforeResponse()
                if (httpsSearchFails != null && request.url.protocol.name == "https" && request.url.encodedQuery.startsWith("query=")) throw httpsSearchFails
                if (request.url.encodedPath.endsWith("osd-books.xml")) respond(GUTENBERG_SEARCH_DESCRIPTION, headers = headersOf(HttpHeaders.ContentType, "application/opensearchdescription+xml"))
                else respond(feed, headers = headersOf(HttpHeaders.ContentType, "application/atom+xml"))
            }
        })
        return OpdsCatalogueRepository("profile", config, KtorOpdsTransport(engine, config.baseUrl), OpdsCredentialStoreImpl(preferences), CatalogueAccessStoreImpl(preferences), { true }, { 10L })
    }

    @Test fun a_stalled_public_HTTP_response_times_out_and_the_same_root_can_be_retried() = runTest {
        val urls = mutableListOf<String>()
        val config = ServerConfig("gutenberg", "Gutenberg", ServerType.Opds, root, 0)
        val repository = repository(config, urls) { if (urls.size == 1) awaitCancellation() }
        val error = assertIs<AppError.ApiError>(repository.getRoot().getError())
        assertEquals(CatalogueErrorKind.Timeout.name, error.message)
        assertEquals(PublicCatalogueSources.CHECK_TIMEOUT_MILLIS, testScheduler.currentTime)
        assertIs<CatalogueFeedDocument>(repository.getRoot().get())
        assertEquals(listOf(root, root), urls)
        repository.dispose()
    }

    @Test fun anHttpsCatalogueSearchesOverHttpsWhenItAdvertisesOnlyHttp() = runTest {
        val urls = mutableListOf<String>()
        val repository = repository(ServerConfig("other", "Other", ServerType.Opds, otherRoot, 0), urls)
        val document = assertIs<CatalogueFeedDocument>(repository.getRoot().get())
        // Gutenberg advertises only http templates (QA-BUG-0186): the same address over https is used.
        val search = assertNotNull(repository.discoverSearch(document).get())
        repository.search(search, CatalogueQuery("alice"))
        assertEquals("https://m.gutenberg.org/ebooks/search.opds/?query=alice", urls.last())
        assertTrue(urls.none { it.startsWith("http://") })
        repository.dispose()
    }

    @Test fun theCataloguesOwnSearchAddressReplacesTheAdvertisedOne() = runTest {
        val urls = mutableListOf<String>()
        val config = ServerConfig("gutenberg", "Gutenberg", ServerType.Opds, root, 0, searchTemplate = "https://www.gutenberg.org/ebooks/search.opds/?query={searchTerms}")
        val repository = repository(config, urls)
        val document = assertIs<CatalogueFeedDocument>(repository.getRoot().get())
        val search = assertNotNull(repository.discoverSearch(document).get())
        repository.search(search, CatalogueQuery("moby dick"))
        assertEquals("https://www.gutenberg.org/ebooks/search.opds/?query=moby%20dick", urls.last())
        // The advertised description is not even fetched.
        assertTrue(urls.none { it.endsWith("osd-books.xml") })
        repository.dispose()
    }

    // QA-BUG-3143: Gutenberg's advertised description answers 404 now; a hand-typed address has no saved search address.
    @Test fun aTypedProjectGutenbergAddressSearchesWithTheKnownSearchAddressNotTheDeadDescription() = runTest {
        val urls = mutableListOf<String>()
        val repository = repository(ServerConfig("typed", "Project Gutenberg", ServerType.Opds, root, 0), urls)
        val document = assertIs<CatalogueFeedDocument>(repository.getRoot().get())
        val search = assertNotNull(repository.discoverSearch(document).get())
        repository.search(search, CatalogueQuery("alice"))
        assertEquals("https://www.gutenberg.org/ebooks/search.opds/?query=alice", urls.last())
        assertTrue(urls.none { it.endsWith("osd-books.xml") })
        repository.dispose()
    }

    @Test fun anHttpCatalogueKeepsItsHttpSearch() = runTest {
        val urls = mutableListOf<String>()
        val config = ServerConfig("local", "Local", ServerType.Opds, "http://www.gutenberg.org/ebooks.opds/", 0)
        val repository = repository(config, urls)
        val document = assertIs<CatalogueFeedDocument>(repository.getRoot().get())
        assertNotNull(repository.discoverSearch(document).get())
        repository.dispose()
    }

    @Test fun anHttpsCatalogueThatCannotBeSearchedOverHttpsShowsTheErrorAndNeverUsesHttp() = runTest {
        val urls = mutableListOf<String>()
        val repository = repository(ServerConfig("other", "Other", ServerType.Opds, otherRoot, 0), urls, httpsSearchFails = Exception("refused"))
        val document = assertIs<CatalogueFeedDocument>(repository.getRoot().get())
        val search = assertNotNull(repository.discoverSearch(document).get())
        assertNull(repository.search(search, CatalogueQuery("alice")).get())
        assertTrue(urls.none { it.startsWith("http://") })
        repository.dispose()
    }

    @Test fun anHttpCatalogueFallsBackToItsHttpSearchWhenHttpsIsNotServed() = runTest {
        val urls = mutableListOf<String>()
        val config = ServerConfig("local", "Local", ServerType.Opds, "http://www.gutenberg.org/ebooks.opds/", 0)
        val repository = repository(config, urls, httpsSearchFails = Exception("refused"))
        val document = assertIs<CatalogueFeedDocument>(repository.getRoot().get())
        val search = assertNotNull(repository.discoverSearch(document).get())
        assertNotNull(repository.search(search, CatalogueQuery("alice")).get())
        assertEquals("http://m.gutenberg.org/ebooks/search.opds/?query=alice", urls.last())
        repository.dispose()
    }

    @Test fun aCertificateProblemIsNeverAnsweredWithAnHttpFallback() = runTest {
        val urls = mutableListOf<String>()
        val config = ServerConfig("local", "Local", ServerType.Opds, "http://www.gutenberg.org/ebooks.opds/", 0)
        val repository = repository(config, urls, httpsSearchFails = SSLHandshakeException())
        val document = assertIs<CatalogueFeedDocument>(repository.getRoot().get())
        val search = assertNotNull(repository.discoverSearch(document).get())
        assertNull(repository.search(search, CatalogueQuery("alice")).get())
        assertTrue(urls.none { it.startsWith("http://m.gutenberg.org") })
        repository.dispose()
    }

    /** Named as the platform's own exception, which is how the transport recognises a TLS failure. */
    private class SSLHandshakeException : Exception("certificate")
}
