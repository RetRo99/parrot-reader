package com.retro99.server.kosync

import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.books.PositionRecord
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.KosyncChecked
import com.retro99.server.api.KosyncOutcome
import com.retro99.server.api.KosyncProblem
import com.retro99.server.api.KosyncPulled
import com.retro99.network.implementation.NoLocalNetwork
import com.retro99.network.implementation.ServerAccessImpl
import com.retro99.network.implementation.installServerAccess
import com.retro99.server.api.NoServerAccess
import com.retro99.server.api.ServerAccess
import com.retro99.server.api.ServerHeader
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.pendingServerAccess
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.mock.MockEngineConfig
import kotlinx.coroutines.withContext
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerType
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ADDRESS = "http://nas.home:17200"
private val KEY = kosyncKey("correct horse")

private fun MockRequestHandleScope.json(status: HttpStatusCode, body: String): HttpResponseData =
    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

private fun place(uuid: String, observedAt: String) = PositionRecord(
    bookUuid = uuid, libraryBookId = null, localGeneration = 3L, remoteRevision = null, timestamp = 1_000L,
    createdAt = null, updatedAt = null, locatorHref = "ch2.xhtml", locatorType = null, locatorTitle = null, locatorTarget = null,
    audioTimestampMs = null, chapterIndex = null, progression = 0.5, totalChapters = null, totalDurationMs = null,
    totalProgression = 0.4, position = null, origin = PositionEntity.ORIGIN_USER, observedAt = observedAt, sourceDeviceId = "parrot-a",
)

private fun on(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) = handler

private class AccountRig(
    val registry: MutableServerRegistry = MutableServerRegistry(),
    located: Set<String> = setOf("book-1"),
    converted: Set<String> = emptySet(),
    /** The access rules the app's own client has; none by default. */
    accessFor: (ServerRegistry) -> ServerAccess = { NoServerAccess },
    handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { json(HttpStatusCode.OK, """{"authorized":"OK"}""") },
) {
    val requests = mutableListOf<HttpRequestData>()
    private val access = accessFor(registry)
    val apis = KosyncApiProvider { baseUrl -> KosyncApi(HttpClient(MockEngine { request -> requests += request; handler(request) }) { installServerAccess(access) }, baseUrl) }
    val outbox = InMemoryOutbox()
    val positions = InMemoryPositions(outbox)
    val issues = KosyncIssues()
    val mirror = KosyncPositionOutboxMirror(serverRegistry = registry, positionDatabase = positions, syncOutboxDatabase = outbox, issues = issues)
    val sync = IssueRepository()
    val service = KosyncAccountService(
        authenticator = KosyncAuthenticator(apis),
        apis = apis,
        serverRegistry = registry,
        mirror = mirror,
        syncRepository = sync,
        locator = KosyncBookLocator { uuid -> if (uuid in located) KosyncLocatedBook("d".repeat(32), EPUB_BOOK) else null },
        convertedBooks = KosyncConvertedBooks { uuid -> uuid in converted },
        issues = issues,
    )

    fun signedIn(enabled: Boolean = true, address: String = ADDRESS) = registry.also {
        it.servers.value = listOf(ServerConfig("kosync-1", "KOReader sync", ServerType.Kosync, address, 1L, enabled = enabled))
        it.logins.value = mapOf("kosync-1" to ServerCredentials("kosync-1", "rok", KEY))
    }
}

class KosyncAccountServiceTest {

    // ---- test connection ------------------------------------------------------------------------

    @Test
    fun `test connection with no login only asks whether the server answers`() = runTest {
        val rig = AccountRig { json(HttpStatusCode.OK, "{}") }

        val result = rig.service.testConnection(ADDRESS, "", "")

        assertEquals(KosyncOutcome.Done(KosyncChecked.ServerAnswers), result)
        assertEquals(listOf("/healthcheck"), rig.requests.map { it.url.encodedPath })
    }

    @Test
    fun `test connection with a login says who is connected and sends the key and not the password`() = runTest {
        val rig = AccountRig { request -> if (request.url.encodedPath == "/healthcheck") json(HttpStatusCode.OK, "{}") else json(HttpStatusCode.OK, """{"authorized":"OK"}""") }

        val result = rig.service.testConnection(ADDRESS, "rok", "correct horse")

        assertEquals(KosyncOutcome.Done(KosyncChecked.SignedInAs("rok")), result)
        assertEquals(listOf("/healthcheck", "/users/auth"), rig.requests.map { it.url.encodedPath })
        assertEquals(KEY, rig.requests.last().headers["x-auth-key"])
        assertTrue(rig.requests.none { request -> request.headers.entries().any { (_, values) -> values.any { it.contains("correct horse") } } })
    }

    @Test
    fun `test connection with a wrong password is a wrong login`() = runTest {
        val rig = AccountRig { request -> if (request.url.encodedPath == "/healthcheck") json(HttpStatusCode.OK, "{}") else json(HttpStatusCode.Unauthorized, """{"code":2001,"message":"Unauthorized"}""") }

        assertEquals(KosyncOutcome.Failed(KosyncProblem.WrongLogin), rig.service.testConnection(ADDRESS, "rok", "nope"))
    }

    @Test
    fun `test connection stores nothing`() = runTest {
        val rig = AccountRig { json(HttpStatusCode.OK, """{"authorized":"OK"}""") }

        rig.service.testConnection(ADDRESS, "rok", "correct horse")

        assertTrue(rig.registry.servers.value.isEmpty())
        assertTrue(rig.registry.logins.value.isEmpty())
    }

    @Test
    fun `an address that is not an address asks nobody`() = runTest {
        val rig = AccountRig()

        assertEquals(KosyncOutcome.Failed(KosyncProblem.BadAddress), rig.service.testConnection("two words", "rok", "pw"))
        assertEquals(KosyncOutcome.Failed(KosyncProblem.BadAddress), rig.service.signIn("", "rok", "pw"))
        assertEquals(KosyncOutcome.Failed(KosyncProblem.BadAddress), rig.service.createAccount("ftp://x", "rok", "pw"))
        assertTrue(rig.requests.isEmpty())
    }

    @Test
    fun `an address without a scheme is asked over https`() = runTest {
        val rig = AccountRig { json(HttpStatusCode.OK, "{}") }

        rig.service.testConnection("sync.example.com/", "", "")

        assertEquals("https://sync.example.com/healthcheck", rig.requests.single().url.toString())
    }

    // ---- what a failed call is, in plain words -----------------------------------------------------

    @Test
    fun `every kind of failed call is a plain problem`() = runTest {
        val cases = listOf(
            on { respond("error code: 522", HttpStatusCode(522, "x")) } to KosyncProblem.NotAnswering(522),
            on { respond("bad gateway", HttpStatusCode.BadGateway) } to KosyncProblem.NotAnswering(502),
            on { throw RuntimeException("Unable to resolve host nas.home") } to KosyncProblem.Unreachable,
            on { throw HttpRequestTimeoutException("http://nas.home", 10_000) } to KosyncProblem.NotAnswering(null),
            on { respond("<html>hello</html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html")) } to KosyncProblem.NotKosync,
            on { respond("", HttpStatusCode.MovedPermanently, headersOf(HttpHeaders.Location, "https://new.example.com")) } to KosyncProblem.Moved("https://new.example.com"),
            on { json(HttpStatusCode.InternalServerError, """{"code":1000,"message":"Unknown server error"}""") } to KosyncProblem.ServerError(500),
            on { json(HttpStatusCode.Forbidden, """{"code":2003,"message":"Invalid request"}""") } to KosyncProblem.Refused,
        )
        for ((handler, expected) in cases) {
            val rig = AccountRig(handler = handler)
            assertEquals(KosyncOutcome.Failed(expected), rig.service.testConnection(ADDRESS, "rok", "pw"), "test: $expected")
            assertEquals(KosyncOutcome.Failed(expected), rig.service.signIn(ADDRESS, "rok", "pw"), "sign in: $expected")
            assertTrue(rig.registry.servers.value.isEmpty(), "nothing stored for $expected")
        }
    }

    // ---- sign in ------------------------------------------------------------------------------------

    @Test
    fun `sign in saves the account with the key and never the password`() = runTest {
        val rig = AccountRig()

        val result = rig.service.signIn("$ADDRESS/", "rok", "correct horse")

        assertEquals(KosyncOutcome.Done(Unit), result)
        val server = rig.registry.servers.value.single()
        assertEquals(ServerType.Kosync, server.type)
        assertEquals(ADDRESS, server.baseUrl)
        assertTrue(server.enabled)
        val login = rig.registry.logins.value.getValue(server.id)
        assertEquals("rok", login.username)
        assertEquals(KEY, login.accessToken)
        assertFalse(login.toString().contains("correct horse"))
    }

    @Test
    fun `sign in queues the place of the book read last so it is on the server without a page turn`() = runTest {
        val rig = AccountRig()
        rig.positions.local["old"] = place("old", "2026-11-12T09:00:00Z")
        rig.positions.local["book-1"] = place("book-1", "2026-11-12T10:00:00Z")

        rig.service.signIn(ADDRESS, "rok", "correct horse")

        val row = rig.outbox.rows.single()
        assertEquals("book-1", row.entityId)
        assertEquals(rig.registry.servers.value.single().id, row.cloudUserId)
        assertEquals(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, row.entityType)
    }

    @Test
    fun `sign in with a wrong password stores nothing and queues nothing`() = runTest {
        val rig = AccountRig { json(HttpStatusCode.Unauthorized, """{"code":2001,"message":"Unauthorized"}""") }
        rig.positions.local["book-1"] = place("book-1", "2026-11-12T10:00:00Z")

        assertEquals(KosyncOutcome.Failed(KosyncProblem.WrongLogin), rig.service.signIn(ADDRESS, "rok", "nope"))

        assertTrue(rig.registry.servers.value.isEmpty())
        assertTrue(rig.registry.logins.value.isEmpty())
        assertTrue(rig.outbox.rows.isEmpty())
    }

    @Test
    fun `signing in again on the same address keeps one account and saves the new key`() = runTest {
        val rig = AccountRig()
        rig.registry.servers.value = listOf(ServerConfig("kosync-1", "KOReader sync", ServerType.Kosync, ADDRESS, 1L, enabled = false))
        rig.registry.logins.value = mapOf("kosync-1" to ServerCredentials("kosync-1", "rok", "00000000000000000000000000000000"))

        assertEquals(KosyncOutcome.Done(Unit), rig.service.signIn(ADDRESS, "rok", "correct horse"))

        assertEquals(1, rig.registry.servers.value.size)
        assertEquals("kosync-1", rig.registry.servers.value.single().id)
        assertTrue(rig.registry.servers.value.single().enabled)
        assertEquals(KEY, rig.registry.logins.value.getValue("kosync-1").accessToken)
    }


    // ---- a sign in sends what was held -----------------------------------------------------------------

    @Test
    fun `a sign in asks for a sync so places held for a refused login go out at once`() = runTest {
        val rig = AccountRig().also { it.service.background = this }

        rig.service.signIn(ADDRESS, "rok", "correct horse")
        advanceUntilIdle()

        assertEquals(listOf(SyncTriggerReason.MANUAL), rig.sync.requests.map { it.reason })
    }

    @Test
    fun `creating an account asks for a sync too and a failed sign in asks for none`() = runTest {
        val created = AccountRig { request -> if (request.url.encodedPath == "/users/create") json(HttpStatusCode.Created, """{"username":"rok"}""") else json(HttpStatusCode.OK, "{}") }
            .also { it.service.background = this }
        val refused = AccountRig { json(HttpStatusCode.Unauthorized, "{}") }.also { it.service.background = this }

        created.service.createAccount(ADDRESS, "rok", "correct horse")
        refused.service.signIn(ADDRESS, "rok", "nope")
        advanceUntilIdle()

        assertEquals(1, created.sync.requests.size)
        assertTrue(refused.sync.requests.isEmpty())
    }


    // ---- an address with no scheme: https first; plain http only for the check that sends no login ---------------

    private fun httpOnlyHandler() = on { request ->
        if (request.url.protocol.name == "https") throw RuntimeException("SSL handshake failed")
        if (request.url.encodedPath == "/healthcheck") json(HttpStatusCode.OK, "{}") else json(HttpStatusCode.OK, """{"authorized":"OK"}""")
    }

    private fun AccountRig.sentOverHttp() = requests.filter { it.url.protocol.name == "http" }

    private fun AccountRig.loginSentOverHttp() = sentOverHttp().any { it.url.encodedPath != "/healthcheck" || it.headers.contains("x-auth-key") || it.headers.contains("x-auth-user") }

    @Test
    fun `a check with no login on an address with no scheme says only http answered and sends no login`() = runTest {
        val rig = AccountRig(handler = httpOnlyHandler())

        val result = rig.service.testConnection("192.168.1.5:17200", "", "")

        assertEquals(KosyncOutcome.Done(KosyncChecked.OnlyHttpAnswers), result)
        assertEquals(listOf("https://192.168.1.5:17200/healthcheck", "http://192.168.1.5:17200/healthcheck"), rig.requests.map { it.url.toString() })
        assertFalse(rig.loginSentOverHttp())
    }

    @Test
    fun `signing in to a scheme-less address that only speaks http sends no login over http and asks first`() = runTest {
        val rig = AccountRig(handler = httpOnlyHandler())

        val result = rig.service.signIn("192.168.1.5:17200", "rok", "correct horse")

        assertEquals(KosyncOutcome.Failed(KosyncProblem.OnlyHttp), result)
        assertFalse(rig.loginSentOverHttp(), "a login went out over http before the person agreed")
        assertTrue(rig.sentOverHttp().isNotEmpty(), "http was asked only whether the server answers")
        assertTrue(rig.registry.servers.value.isEmpty())
    }

    @Test
    fun `creating an account on a scheme-less address that only speaks http sends no login over http and asks first`() = runTest {
        val rig = AccountRig(handler = httpOnlyHandler())

        assertEquals(KosyncOutcome.Failed(KosyncProblem.OnlyHttp), rig.service.createAccount("192.168.1.5:17200", "rok", "correct horse"))
        assertFalse(rig.loginSentOverHttp())
        assertTrue(rig.sentOverHttp().none { it.url.encodedPath == "/users/create" })
    }

    @Test
    fun `a test with a login on a scheme-less address that only speaks http sends no login over http and asks first`() = runTest {
        val rig = AccountRig(handler = httpOnlyHandler())

        assertEquals(KosyncOutcome.Failed(KosyncProblem.OnlyHttp), rig.service.testConnection("192.168.1.5:17200", "rok", "correct horse"))
        assertFalse(rig.loginSentOverHttp())
    }

    // R8 round 2: on the web Parrot Connector puts a failed address to the person; only the guessed https try of a scheme-less
    // address is marked, so the Connector may skip asking when nothing answers there. Every other request is unmarked.
    @Test
    fun `only the guessed https tries of a scheme-less address are marked as guesses`() = runTest {
        val rig = AccountRig(handler = httpOnlyHandler())

        rig.service.signIn("192.168.1.5:17200", "rok", "correct horse")
        rig.service.testConnection("192.168.1.5:17200", "", "")
        rig.service.signIn("https://192.168.1.5:17200", "rok", "correct horse")
        rig.service.signIn("http://192.168.1.5:17200", "rok", "correct horse")

        val marked = rig.requests.filter { it.headers[KOSYNC_GUESSED_SCHEME_HEADER] == "1" }.map { it.url.toString() }
        assertEquals(
            listOf("https://192.168.1.5:17200/users/auth", "https://192.168.1.5:17200/healthcheck"),
            marked,
        )
        assertTrue(rig.requests.filter { it.url.protocol.name == "http" }.none { it.headers.contains(KOSYNC_GUESSED_SCHEME_HEADER) })
    }

    @Test
    fun `once http is typed out the login goes over http without asking`() = runTest {
        val rig = AccountRig(handler = httpOnlyHandler())

        assertEquals(KosyncOutcome.Done(Unit), rig.service.signIn("http://192.168.1.5:17200", "rok", "correct horse"))
        assertEquals("http://192.168.1.5:17200", rig.registry.servers.value.single().baseUrl)
    }

    @Test
    fun `an address that answers over https is not tried over http`() = runTest {
        val rig = AccountRig { json(HttpStatusCode.OK, "{}") }

        val result = rig.service.testConnection("sync.example.com", "", "")

        assertEquals(KosyncOutcome.Done(KosyncChecked.ServerAnswers), result)
        assertEquals(1, rig.requests.size)
    }

    @Test
    fun `an address typed with http or https is never tried the other way`() = runTest {
        val rig = AccountRig { throw RuntimeException("connection refused") }

        assertEquals(KosyncOutcome.Failed(KosyncProblem.Unreachable), rig.service.testConnection("https://nas.home", "", ""))
        assertEquals(KosyncOutcome.Failed(KosyncProblem.Unreachable), rig.service.testConnection("http://nas.home", "", ""))
        assertEquals(listOf("https://nas.home/healthcheck", "http://nas.home/healthcheck"), rig.requests.map { it.url.toString() })
    }

    @Test
    fun `when neither answers the https failure is the one told`() = runTest {
        val rig = AccountRig { throw RuntimeException("connection refused") }

        assertEquals(KosyncOutcome.Failed(KosyncProblem.Unreachable), rig.service.testConnection("nas.home:17200", "", ""))
        assertEquals(KosyncOutcome.Failed(KosyncProblem.Unreachable), rig.service.signIn("nas.home:17200", "rok", "pw"))
        assertEquals(4, rig.requests.size)
        assertTrue(rig.sentOverHttp().all { it.url.encodedPath == "/healthcheck" })
    }

    @Test
    fun `a server that answered with a refusal over https is not asked again over http`() = runTest {
        val rig = AccountRig { request -> if (request.url.encodedPath == "/healthcheck") json(HttpStatusCode.OK, "{}") else json(HttpStatusCode.Unauthorized, "{}") }

        assertEquals(KosyncOutcome.Failed(KosyncProblem.WrongLogin), rig.service.testConnection("sync.example.com", "rok", "nope"))
        assertTrue(rig.requests.none { it.url.protocol.name == "http" })
    }

    @Test
    fun `an http address that is not a KOReader sync server is not offered`() = runTest {
        val rig = AccountRig { request ->
            if (request.url.protocol.name == "https") throw RuntimeException("SSL handshake failed")
            respond("<html>router login</html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html"))
        }

        assertEquals(KosyncOutcome.Failed(KosyncProblem.Unreachable), rig.service.signIn("192.168.1.1", "rok", "pw"))
    }

    // ---- Pull now that the open gave up on ------------------------------------------------------------------

    @Test
    fun `pull now says still checking when the open gave up waiting for the server`() = runTest {
        val rig = AccountRig().also { it.signedIn() }
        rig.sync.during = { rig.issues.waitBegan() }

        assertEquals(KosyncPulled.StillChecking, rig.service.pullNow("book-1"))
    }

    // ---- books KOReader sync cannot hold --------------------------------------------------------------------------

    @Test
    fun `a book converted from MOBI or AZW3 gets no pull and is not syncable`() = runTest {
        val rig = AccountRig(converted = setOf("book-1")).also { it.signedIn() }

        assertFalse(rig.service.syncsBook("book-1"))
        assertEquals(KosyncPulled.NotSynced, rig.service.pullNow("book-1"))
        assertTrue(rig.sync.requests.isEmpty())
    }

    @Test
    fun `an ordinary book and one not on this device are syncable as far as the format goes`() = runTest {
        val rig = AccountRig(located = emptySet()).also { it.signedIn() }

        assertTrue(rig.service.syncsBook("book-1"))
    }

    // ---- create account -----------------------------------------------------------------------------

    @Test
    fun `create account registers the name with the key and then keeps the account`() = runTest {
        val rig = AccountRig { request -> if (request.url.encodedPath == "/users/create") json(HttpStatusCode.Created, """{"username":"rok"}""") else json(HttpStatusCode.OK, "{}") }

        assertEquals(KosyncOutcome.Done(Unit), rig.service.createAccount(ADDRESS, "rok", "correct horse"))

        val create = rig.requests.single { it.url.encodedPath == "/users/create" }
        assertEquals(io.ktor.http.HttpMethod.Post, create.method)
        assertFalse(create.body.toString().contains("correct horse"))
        assertEquals(KEY, rig.registry.logins.value.values.single().accessToken)
        assertTrue(rig.registry.servers.value.single().enabled)
    }

    @Test
    fun `create account with a name that is taken is user taken and keeps nothing`() = runTest {
        val rig = AccountRig { json(HttpStatusCode.PaymentRequired, """{"code":2002,"message":"Username is already registered."}""") }

        assertEquals(KosyncOutcome.Failed(KosyncProblem.UserTaken), rig.service.createAccount(ADDRESS, "rok", "pw"))
        assertTrue(rig.registry.servers.value.isEmpty())
    }

    @Test
    fun `create account on a server that is closed to new users says so`() = runTest {
        val rig = AccountRig { json(HttpStatusCode.PaymentRequired, """{"code":2005,"message":"User registration is disabled."}""") }

        assertEquals(KosyncOutcome.Failed(KosyncProblem.RegistrationClosed), rig.service.createAccount(ADDRESS, "rok", "pw"))
        assertTrue(rig.registry.servers.value.isEmpty())
    }

    // ---- the account and its trouble ------------------------------------------------------------------

    @Test
    fun `no account while no KOReader server is signed in`() = runTest {
        val rig = AccountRig()
        rig.registry.servers.value = listOf(ServerConfig("abs-1", "ABS", ServerType.Audiobookshelf, "http://abs", 1L))
        rig.registry.logins.value = mapOf("abs-1" to ServerCredentials("abs-1", "u", "t"))

        assertNull(rig.service.observeAccount().first())
    }

    @Test
    fun `a KOReader server another phone set up is listed signed out with no sign-in name and asks to sign in again`() = runTest {
        val rig = AccountRig()
        rig.registry.servers.value = listOf(ServerConfig("kosync-1", "KOReader sync", ServerType.Kosync, ADDRESS, 1L))

        val account = rig.service.observeAccount().first()!!

        assertEquals(ADDRESS, account.address)
        assertEquals("", account.username)
        assertEquals(KosyncProblem.SavedLoginRefused, account.trouble)
        assertEquals(KosyncOutcome.Failed(KosyncProblem.SavedLoginRefused), rig.service.checkConnection(), "no login is sent: none is saved")
    }

    @Test
    fun `the account is the signed in KOReader server with its name and address`() = runTest {
        val rig = AccountRig().also { it.signedIn() }
        rig.registry.servers.value = rig.registry.servers.value.map { it.copy(lastConnectedAt = 5_000L) }

        val account = rig.service.observeAccount().first()!!

        assertEquals("kosync-1", account.serverId)
        assertEquals(ADDRESS, account.address)
        assertEquals("rok", account.username)
        assertTrue(account.autoSync)
        assertEquals(5_000L, account.lastExchangeAt)
        assertNull(account.trouble)
    }

    @Test
    fun `what the sync run reported is the account's trouble in plain terms`() = runTest {
        val rig = AccountRig().also { it.signedIn() }
        val table = mapOf(
            "KOReader sync: sign in again, the server refused the saved login" to KosyncProblem.SavedLoginRefused,
            "KOReader sync: server not reachable, 3 waiting" to KosyncProblem.Unreachable,
            "KOReader sync: server not reachable" to KosyncProblem.Unreachable,
            "KOReader sync: server not reachable (error 522)" to KosyncProblem.NotAnswering(522),
            "KOReader sync: server error 500" to KosyncProblem.ServerError(500),
            "KOReader sync: the address is not a KOReader sync server (200)" to KosyncProblem.NotKosync,
            "KOReader sync: The server moved to https://new.example.com; update the address" to KosyncProblem.Moved("https://new.example.com"),
            "KOReader sync: The server moved; update the address" to KosyncProblem.Moved(null),
            "KOReader sync: the server refused the request (403)" to KosyncProblem.Refused,
            "KOReader sync: could not queue the place (disk full)" to KosyncProblem.Other("could not queue the place (disk full)"),
        )
        for ((text, expected) in table) {
            rig.sync.issues.value = mapOf("KOReader sync" to text)
            assertEquals(expected, rig.service.observeAccount().first()!!.trouble, text)
        }
        rig.sync.issues.value = emptyMap()
        assertNull(rig.service.observeAccount().first()!!.trouble)
    }

    @Test
    fun `trouble from another destination is not the account's`() = runTest {
        val rig = AccountRig().also { it.signedIn() }
        rig.sync.issues.value = mapOf("Storyteller" to "Storyteller: server error 500")

        assertNull(rig.service.observeAccount().first()!!.trouble)
    }

    @Test
    fun `an account that is off reports no trouble because nothing is sent`() = runTest {
        val rig = AccountRig().also { it.signedIn(enabled = false) }
        rig.sync.issues.value = mapOf("KOReader sync" to "KOReader sync: server error 500")

        val account = rig.service.observeAccount().first()!!

        assertFalse(account.autoSync)
        assertNull(account.trouble)
    }

    // ---- auto sync and removal -----------------------------------------------------------------------

    @Test
    fun `auto sync off keeps the login and turns the account off and on again`() = runTest {
        val rig = AccountRig().also { it.signedIn() }

        rig.service.setAutoSync(false)
        assertFalse(rig.registry.servers.value.single().enabled)
        assertEquals(KEY, rig.registry.logins.value.getValue("kosync-1").accessToken)
        assertFalse(rig.service.observeAccount().first()!!.autoSync)

        rig.service.setAutoSync(true)
        assertTrue(rig.registry.servers.value.single().enabled)
    }

    @Test
    fun `remove clears the login and the account and nothing else`() = runTest {
        val rig = AccountRig().also { it.signedIn() }
        rig.registry.servers.value = rig.registry.servers.value + ServerConfig("abs-1", "ABS", ServerType.Audiobookshelf, "http://abs", 1L)
        rig.registry.logins.value = rig.registry.logins.value + ("abs-1" to ServerCredentials("abs-1", "u", "t"))
        rig.positions.local["book-1"] = place("book-1", "2026-11-12T10:00:00Z")

        rig.service.remove()

        assertEquals(listOf("abs-1"), rig.registry.servers.value.map { it.id })
        assertEquals(setOf("abs-1"), rig.registry.logins.value.keys)
        assertTrue(rig.positions.local.containsKey("book-1"))
        assertNull(rig.service.observeAccount().first())
    }

    // ---- the live check of the saved account -------------------------------------------------------------

    @Test
    fun `check connection tests the saved key on the saved address`() = runTest {
        val rig = AccountRig().also { it.signedIn() }

        assertEquals(KosyncOutcome.Done(Unit), rig.service.checkConnection())

        assertEquals(listOf("/healthcheck", "/users/auth"), rig.requests.map { it.url.encodedPath })
        assertEquals(KEY, rig.requests.last().headers["x-auth-key"])
        assertEquals("rok", rig.requests.last().headers["x-auth-user"])
    }

    @Test
    fun `check connection with a key the server refuses is the saved login refused`() = runTest {
        val rig = AccountRig { request -> if (request.url.encodedPath == "/healthcheck") json(HttpStatusCode.OK, "{}") else json(HttpStatusCode.Unauthorized, "{}") }.also { it.signedIn() }

        assertEquals(KosyncOutcome.Failed(KosyncProblem.SavedLoginRefused), rig.service.checkConnection())
    }

    @Test
    fun `check connection with the server stopped is a problem and changes nothing`() = runTest {
        val rig = AccountRig { throw RuntimeException("connection refused") }.also { it.signedIn() }

        assertEquals(KosyncOutcome.Failed(KosyncProblem.Unreachable), rig.service.checkConnection())
        assertEquals(1, rig.registry.servers.value.size)
    }

    @Test
    fun `check connection with no account does nothing`() = runTest {
        val rig = AccountRig()

        assertEquals(KosyncOutcome.Failed(KosyncProblem.Other("No KOReader sync account")), rig.service.checkConnection())
        assertTrue(rig.requests.isEmpty())
    }

    // ---- pull now ---------------------------------------------------------------------------------------------

    @Test
    fun `pull now asks for this one book as an open does`() = runTest {
        val rig = AccountRig().also { it.signedIn() }

        assertEquals(KosyncPulled.Checked, rig.service.pullNow("book-1"))

        val request = rig.sync.requests.single()
        assertEquals(SyncTriggerReason.BOOK_OPEN, request.reason)
        assertEquals(SyncScope.Books(setOf("book-1")), request.scope)
    }

    @Test
    fun `pull now with auto sync off or no account asks nobody`() = runTest {
        val off = AccountRig().also { it.signedIn(enabled = false) }
        val none = AccountRig()

        assertEquals(KosyncPulled.Off, off.service.pullNow("book-1"))
        assertEquals(KosyncPulled.Off, none.service.pullNow("book-1"))
        assertTrue(off.sync.requests.isEmpty() && none.sync.requests.isEmpty())
    }

    @Test
    fun `pull now for a book with no file on this device says so and asks nobody`() = runTest {
        val rig = AccountRig(located = emptySet()).also { it.signedIn() }

        assertEquals(KosyncPulled.NoFile, rig.service.pullNow("book-1"))
        assertTrue(rig.sync.requests.isEmpty())
    }

    @Test
    fun `pull now reports the trouble the run left`() = runTest {
        val rig = AccountRig().also { it.signedIn() }
        rig.sync.during = { rig.sync.issues.value = mapOf("KOReader sync" to "KOReader sync: server not reachable") }

        assertEquals(KosyncPulled.Trouble(KosyncProblem.Unreachable), rig.service.pullNow("book-1"))
    }

    // ---- Advanced settings typed while adding the account ---------------------------------------

    private val secret = ServerHeader("CF-Access-Client-Secret", "s3cret")
    private val localAddress = "http://192.168.1.10:17200"
    private fun accessWithRegistry(registry: ServerRegistry): ServerAccess {
        val engines = object : HttpClientEngineFactory<MockEngineConfig> {
            override fun create(block: MockEngineConfig.() -> Unit): HttpClientEngine = MockEngine { json(HttpStatusCode.OK, "{}") }
        }
        return ServerAccessImpl(engines, lazyOf(registry), NoLocalNetwork)
    }

    @Test
    fun `a test connection and a sign in send the headers typed in Advanced to the address and nowhere else`() = runTest {
        val rig = AccountRig(accessFor = ::accessWithRegistry) { json(HttpStatusCode.OK, """{"authorized":"OK"}""") }
        val pending = pendingServerAccess(ServerType.Kosync, ADDRESS, listOf(secret), localAddress)

        withContext(pending) { rig.service.testConnection(ADDRESS, "rok", "correct horse") }
        withContext(pending) { rig.service.signIn(ADDRESS, "rok", "correct horse") }

        assertTrue(rig.requests.size >= 3, "requests ${rig.requests.map { it.url.encodedPath }}")
        assertTrue(rig.requests.all { it.headers[secret.name] == secret.value }, "every add-time request carries the header: ${rig.requests.map { it.url.encodedPath to it.headers[secret.name] }}")
        // Outside the add flow the very same service sends nothing extra.
        rig.requests.clear()
        rig.service.testConnection("http://other.home:17200", "", "")
        assertTrue(rig.requests.none { it.headers[secret.name] != null })
    }

    @Test
    fun `a sign in inside Advanced settings keeps the headers and local address on the new account`() = runTest {
        val rig = AccountRig { json(HttpStatusCode.OK, """{"authorized":"OK"}""") }

        val result = withContext(pendingServerAccess(ServerType.Kosync, ADDRESS, listOf(secret), localAddress)) {
            rig.service.signIn(ADDRESS, "rok", "correct horse")
        }

        assertEquals(KosyncOutcome.Done(Unit), result)
        val saved = rig.registry.servers.value.single()
        assertEquals(listOf(secret), saved.headers)
        assertEquals(localAddress, saved.localAddress)
    }

    @Test
    fun `a new account made inside Advanced settings keeps them too`() = runTest {
        val rig = AccountRig { request -> if (request.url.encodedPath == "/users/create") json(HttpStatusCode.Created, """{"username":"rok"}""") else json(HttpStatusCode.OK, "{}") }
        rig.service.background = this

        withContext(pendingServerAccess(ServerType.Kosync, ADDRESS, listOf(secret), null)) {
            rig.service.createAccount(ADDRESS, "rok", "correct horse")
        }

        assertEquals(listOf(secret), rig.registry.servers.value.single().headers)
    }

    @Test
    fun `a failed sign in saves nothing from Advanced`() = runTest {
        val rig = AccountRig { json(HttpStatusCode.Unauthorized, """{"code":2001,"message":"Unauthorized"}""") }

        withContext(pendingServerAccess(ServerType.Kosync, ADDRESS, listOf(secret), localAddress)) {
            rig.service.signIn(ADDRESS, "rok", "nope")
        }

        assertTrue(rig.registry.servers.value.isEmpty())
    }
}
