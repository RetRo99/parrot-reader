package com.retro99.server.webdav

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.*
import com.retro99.server.implementation.CatalogueAccessStoreImpl
import com.retro99.server.implementation.OpdsCredentialStoreImpl
import com.retro99.server.implementation.ServerRegistryImpl
import com.retro99.user.api.ProfileDatabaseDeleter
import com.retro99.user.implementation.ProfileWorkRegistryImpl
import com.retro99.user.implementation.UserRegistryImpl
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** The answers the add flow gets from the validator, and the session rules of a registered WebDAV source. */
class WebdavCatalogueRepositoryFactoryTest {
    private val address = "https://cloud.example/remote.php/dav/files/rok/"
    private val account = OpdsAccountDetails("rok", "app-password")
    private val preferences = InMemoryPreferences()
    private val profileWork = ProfileWorkRegistryImpl()
    private val users = UserRegistryImpl(preferences, profileWork, lazyOf(ProfileDatabaseDeleter {}))
    private val credentials = OpdsCredentialStoreImpl(preferences)
    private val access = CatalogueAccessStoreImpl(preferences)
    private var handler: MockRequestHandler = { respond("") }

    private val engines = object : HttpClientEngineFactory<MockEngineConfig> {
        override fun create(block: MockEngineConfig.() -> Unit): HttpClientEngine = MockEngine { request -> handler(request) }
    }
    private val factory = WebdavCatalogueRepositoryFactory(engines, users, credentials, access, preferences, profileWork, NoServerAccess)

    private fun listing(vararg hrefs: String) = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">""" +
        hrefs.joinToString("") { "<d:response><d:href>$it</d:href><d:propstat><d:prop><d:resourcetype>" + (if (it.endsWith("/")) "<d:collection/>" else "") + "</d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>" } +
        "</d:multistatus>"

    private fun MockRequestHandleScope.ok() = respond(listing("/remote.php/dav/files/rok/", "/remote.php/dav/files/rok/a.epub"), HttpStatusCode.MultiStatus, headersOf(HttpHeaders.ContentType, "application/xml"))
    private fun answering(status: HttpStatusCode, headers: Headers = Headers.Empty, body: String = ""): MockRequestHandler = { respond(body, status, headers) }
    private suspend fun validate(account: OpdsAccountDetails? = null) = factory.validate(address, account)

    @Test fun `a 207 listing is a server`() = runTest {
        handler = { ok() }
        assertEquals(CatalogueConnectionResult.Accepted(null), validate(account))
    }

    @Test fun `401 with a Basic challenge asks for an account or says the sign in was refused`() = runTest {
        handler = answering(HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, "Basic realm=\"cloud\""))
        assertEquals(CatalogueConnectionResult.NeedsBasic, validate(null))
        assertEquals(CatalogueConnectionResult.InvalidCredentials, validate(account))
    }

    @Test fun `401 with a sign in the app cannot do is told apart`() = runTest {
        handler = answering(HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, "Bearer realm=\"cloud\""))
        assertEquals(CatalogueConnectionResult.UnsupportedSignIn(rootAnswered401 = true), validate(null))
    }

    @Test fun `405 and a missing folder are not a WebDAV server`() = runTest {
        handler = answering(HttpStatusCode.MethodNotAllowed)
        assertEquals(CatalogueConnectionResult.NotCatalogue, validate(account))
        handler = answering(HttpStatusCode.NotFound)
        assertEquals(CatalogueConnectionResult.NotCatalogue, validate(account))
    }

    @Test fun `a web page is told apart from a server`() = runTest {
        handler = answering(HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html"), "<html></html>")
        assertEquals(CatalogueConnectionResult.WebPage, validate(account))
    }

    @Test fun `a forbidden answer and server trouble have their own answers`() = runTest {
        handler = answering(HttpStatusCode.Forbidden)
        assertEquals(CatalogueConnectionResult.Forbidden, validate(account))
        for (status in listOf(HttpStatusCode.TooManyRequests, HttpStatusCode.InternalServerError, HttpStatusCode.ServiceUnavailable)) {
            handler = answering(status)
            assertEquals(CatalogueConnectionResult.ServerTrouble, validate(account), "status $status")
        }
    }

    @Test fun `a connection that fails is not reachable and a certificate failure is its own answer`() = runTest {
        handler = { throw IllegalStateException("Connection refused") }
        assertEquals(CatalogueConnectionResult.Unreachable, validate(account))
        handler = { throw IllegalStateException("SSL handshake failed: certificate not trusted") }
        assertEquals(CatalogueConnectionResult.CertificateFailure, validate(account))
    }

    @Test fun `a server whose folder is bigger than a page is still a server`() = runTest {
        val books = Array(2100) { "/remote.php/dav/files/rok/b$it.epub" }
        handler = { respond(listing("/remote.php/dav/files/rok/", *books), HttpStatusCode.MultiStatus, headersOf(HttpHeaders.ContentType, "application/xml")) }
        assertEquals(CatalogueConnectionResult.Accepted(null), validate(account))
    }

    @Test fun `a registered source keeps one session until it is cancelled or its account changes`() = runTest {
        users.createProfile("a", "A", null)
        users.setActiveProfile("a")
        handler = { ok() }
        val registry = ServerRegistryImpl(preferences, users, emptyList(), credentials, access, listOf(factory))
        val source = registry.addServerWithId("src", "Cloud", ServerType.Webdav, address)
        credentials.save("a", source.id, account)

        val first = factory.create(source)
        assertSame(first, factory.create(source), "the same source and account reuse the session")

        factory.cancel("a", source.id)
        assertFailsWith<CancellationException> { first.getRoot() }
        val second = factory.create(source)
        assertNotSame(first, second)
        assertTrue(second.getRoot().isOk)

        credentials.save("a", source.id, OpdsAccountDetails("rok", "other-password"))
        val third = factory.create(source)
        assertNotSame(second, third, "a changed account starts a new session")
        assertFailsWith<CancellationException> { second.getRoot() }
    }

    @Test fun `a source that is not registered for the profile cannot start a session`() = runTest {
        users.createProfile("a", "A", null)
        users.setActiveProfile("a")
        val stranger = ServerConfig("nope", "Cloud", ServerType.Webdav, address, 0)
        assertFailsWith<IllegalStateException> { factory.create(stranger) }
    }
}
