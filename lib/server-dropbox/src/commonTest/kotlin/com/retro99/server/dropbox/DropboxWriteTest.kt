package com.retro99.server.dropbox

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.Url
import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val FOLDER = "/Parrot/Prepared audio/run1-check"
private const val FILE = "$FOLDER/a.txt"

class DropboxWriteTest {
    private val delays = mutableListOf<Long>()

    private fun api(fake: FakeDropbox): DropboxApi {
        val config = DropboxConfiguration(TEST_KEY)
        return DropboxApi(config, DropboxTokens(DropboxOAuth(config, fake.client), "RT-1") { 0L }, fake.client) { delays += it }
    }

    private fun server(other: io.ktor.client.engine.mock.MockRequestHandleScope.(io.ktor.client.request.HttpRequestData, Int) -> io.ktor.client.request.HttpResponseData) =
        FakeDropbox { req, n ->
            if (req.route == "/oauth2/token") json("""{"access_token":"AT-$n","token_type":"bearer","expires_in":14400}""") else other(req, n)
        }

    private val FakeDropbox.apiRequests get() = requests.filter { it.route != "/oauth2/token" }

    private fun FakeDropbox.bodyOf(i: Int) = bodies[requests.indexOf(apiRequests[i])]

    @Test
    fun `upload sends the bytes to the content host in overwrite mode`() = runTest {
        val fake = server { _, _ -> json("""{"name":"a.txt","size":5}""") }
        api(fake).upload(FILE, "hello".encodeToByteArray())
        val request = fake.apiRequests.single()
        assertEquals("content.dropboxapi.com", request.url.host)
        assertEquals("/2/files/upload", request.route)
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("application/octet-stream", request.body.contentType.toString())
        val arg = Json.parseToJsonElement(request.headers["Dropbox-API-Arg"]!!).jsonObject
        assertEquals(FILE, arg["path"]!!.jsonPrimitive.content)
        assertEquals("overwrite", arg["mode"]!!.jsonPrimitive.content)
        assertEquals("hello", fake.bodyOf(0))
        assertEquals("Bearer AT-1", request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun `uploading the same path twice sends two overwrites and both succeed`() = runTest {
        val fake = server { _, _ -> json("""{"name":"a.txt","size":5}""") }
        val api = api(fake)
        api.upload(FILE, "one".encodeToByteArray())
        api.upload(FILE, "two".encodeToByteArray())
        assertEquals(listOf("one", "two"), listOf(fake.bodyOf(0), fake.bodyOf(1)))
        assertTrue(fake.apiRequests.all { "overwrite" in it.headers["Dropbox-API-Arg"]!! })
    }

    @Test
    fun `an upload over the size limit is refused before any request`() = runTest {
        val fake = server { _, _ -> error("no request expected") }
        assertFailsWith<DropboxException.TooLarge> { api(fake).upload(FILE, ByteArray(11), maxBytes = 10) }
        assertEquals(0, fake.requests.size)
    }

    @Test
    fun `a caller cannot raise the upload limit above 150 MB`() {
        assertEquals(DropboxApi.MAX_UPLOAD_BYTES, DropboxApi.uploadLimit(Long.MAX_VALUE))
        assertEquals(DropboxApi.MAX_UPLOAD_BYTES, DropboxApi.uploadLimit(DropboxApi.MAX_UPLOAD_BYTES + 1))
        assertEquals(10L, DropboxApi.uploadLimit(10))
    }

    @Test
    fun `the Dropbox-API-Arg header is ASCII and decodes back to the same path`() = runTest {
        val path = "$FOLDER/\u00e9t\u00fc \uD83D\uDE00.txt"
        val fake = server { _, _ -> json("""{"name":"a","size":1}""") }
        api(fake).upload(path, ByteArray(1))
        val header = fake.apiRequests.single().headers["Dropbox-API-Arg"]!!
        assertTrue(header.all { it.code < 128 })
        assertEquals(path, Json.parseToJsonElement(header).jsonObject["path"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a successful write clears the needs-write flag`() = runTest {
        val store = DropboxStateStore(InMemoryPreferences()) { "user" }
        store.noteWriteScope("s", false)
        assertTrue(store.get("s").needsWritePermission)
        store.markingMissingScope("s") { }
        assertFalse(store.get("s").needsWritePermission)
    }

    @Test
    fun `delete posts delete_v2 with the path`() = runTest {
        val fake = server { _, _ -> json("""{"metadata":{".tag":"file","name":"a.txt"}}""") }
        api(fake).delete(FILE)
        assertEquals("/2/files/delete_v2", fake.apiRequests.single().route)
        assertEquals(FILE, Json.parseToJsonElement(fake.bodyOf(0)).jsonObject["path"]!!.jsonPrimitive.content)
    }

    @Test
    fun `create folder posts create_folder_v2 and an existing folder is success`() = runTest {
        var calls = 0
        val fake = server { _, _ ->
            if (++calls == 1) json("""{"metadata":{"name":"run1-check"}}""")
            else json("""{"error_summary":"path/conflict/folder/..","error":{".tag":"path","path":{".tag":"conflict","conflict":{".tag":"folder"}}}}""", HttpStatusCode.Conflict)
        }
        val api = api(fake)
        api.createFolder(FOLDER)
        api.createFolder(FOLDER)
        assertEquals("/2/files/create_folder_v2", fake.apiRequests[0].route)
        assertEquals(FOLDER, Json.parseToJsonElement(fake.bodyOf(0)).jsonObject["path"]!!.jsonPrimitive.content)
        assertEquals(2, fake.apiRequests.size)
    }

    @Test
    fun `a file where the folder should be is a write conflict`() = runTest {
        val fake = server { _, _ ->
            json("""{"error":{".tag":"path","path":{".tag":"conflict","conflict":{".tag":"file"}}}}""", HttpStatusCode.Conflict)
        }
        assertFailsWith<DropboxException.WriteConflict> { api(fake).createFolder(FOLDER) }
    }

    @Test
    fun `insufficient space on upload is its own error`() = runTest {
        val fake = server { _, _ ->
            json("""{"error_summary":"path/insufficient_space/..","error":{".tag":"path","reason":{".tag":"insufficient_space"}}}""", HttpStatusCode.Conflict)
        }
        val e = assertFailsWith<DropboxException.InsufficientSpace> { api(fake).upload(FILE, ByteArray(3)) }
        assertFalse(e.toString().contains("a.txt"))
    }

    @Test
    fun `a write conflict on upload is its own error`() = runTest {
        val fake = server { _, _ ->
            json("""{"error":{".tag":"path","reason":{".tag":"conflict","conflict":{".tag":"folder"}}}}""", HttpStatusCode.Conflict)
        }
        assertFailsWith<DropboxException.WriteConflict> { api(fake).upload(FILE, ByteArray(3)) }
    }

    @Test
    fun `deleting a path that is not there is path not found`() = runTest {
        val fake = server { _, _ ->
            json("""{"error":{".tag":"path_lookup","path_lookup":{".tag":"not_found"}}}""", HttpStatusCode.Conflict)
        }
        assertFailsWith<DropboxException.PathNotFound> { api(fake).delete(FILE) }
    }

    @Test
    fun `429 on upload waits Retry-After and sends the same bytes again`() = runTest {
        var calls = 0
        val fake = server { _, _ ->
            if (++calls == 1) respond("{}", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "9"))
            else json("""{"name":"a.txt"}""")
        }
        api(fake).upload(FILE, "bytes".encodeToByteArray())
        assertEquals(listOf(9_000L), delays)
        assertEquals(listOf("bytes", "bytes"), listOf(fake.bodyOf(0), fake.bodyOf(1)))
    }

    @Test
    fun `missing_scope on a write call is MissingScope whether Dropbox says 401 or 403`() = runTest {
        for (status in listOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden)) {
            val fake = server { _, _ ->
                json("""{"error_summary":"missing_scope/..","error":{".tag":"missing_scope","required_scope":"files.content.write"}}""", status)
            }
            assertFailsWith<DropboxException.MissingScope> { api(fake).upload(FILE, ByteArray(1)) }
            // A missing scope is not an expired token: no second token call.
            assertEquals(1, fake.requests.count { it.route == "/oauth2/token" })
        }
    }

    @Test
    fun `a plain 401 still refreshes once and then asks to reconnect`() = runTest {
        val fake = server { _, _ -> json("""{"error":{".tag":"invalid_access_token"}}""", HttpStatusCode.Unauthorized) }
        assertFailsWith<DropboxException.ReconnectRequired> { api(fake).delete(FILE) }
    }

    // The prefix guard: every write call refuses a path outside /Parrot/Prepared audio before any request.

    private val outside = listOf(
        "/", "", "/Parrot", "/Parrot/Prepared audioX/a", "/Parrot/Prepared audio/../Books/a", "/Books/a.epub",
        "/Parrot/Other/a", "id:ABC", "Parrot/Prepared audio/a", "/Parrot/Prepared audio/./a", "/Parrot/Prepared audio//a",
    )

    @Test
    fun `upload outside the prefix is refused without a request`() = runTest {
        val fake = server { _, _ -> error("no request expected") }
        outside.forEach { path -> assertFailsWith<DropboxException.OutsidePrefix>(path) { api(fake).upload(path, ByteArray(1)) } }
        assertEquals(0, fake.requests.size)
    }

    @Test
    fun `delete outside the prefix is refused without a request`() = runTest {
        val fake = server { _, _ -> error("no request expected") }
        outside.forEach { path -> assertFailsWith<DropboxException.OutsidePrefix>(path) { api(fake).delete(path) } }
        assertEquals(0, fake.requests.size)
    }

    @Test
    fun `create folder outside the prefix is refused without a request`() = runTest {
        val fake = server { _, _ -> error("no request expected") }
        outside.forEach { path -> assertFailsWith<DropboxException.OutsidePrefix>(path) { api(fake).createFolder(path) } }
        assertEquals(0, fake.requests.size)
    }

    @Test
    fun `paths under the prefix are allowed whatever the case`() = runTest {
        val fake = server { _, _ -> json("""{"metadata":{}}""") }
        val api = api(fake)
        api.createFolder("/Parrot/Prepared audio")
        api.createFolder("/parrot/prepared AUDIO/Book 1/en")
        api.delete("/Parrot/Prepared audio/Book 1/en/ch1.zip")
        assertEquals(3, fake.apiRequests.size)
    }

    @Test
    fun `reading is unchanged and still reaches outside the prefix`() = runTest {
        val fake = server { _, _ -> json("""{"entries":[],"cursor":"c","has_more":false}""") }
        api(fake).listFolder("/Books")
        assertEquals("/2/files/list_folder", fake.apiRequests.single().route)
    }

    // The token's scope list and the needs-write state.

    private suspend fun grantFrom(scope: String?): DropboxTokenGrant {
        val fake = FakeDropbox { _, _ ->
            val field = scope?.let { ""","scope":"$it"""" }.orEmpty()
            json("""{"access_token":"AT","token_type":"bearer","expires_in":14400,"refresh_token":"RT","account_id":"dbid:a"$field}""")
        }
        return DropboxOAuth(DropboxConfiguration(TEST_KEY), fake.client).exchangeCode("C", "V")
    }

    @Test
    fun `the sign-in asks for the write scope with the read ones`() {
        val url = Url(DropboxOAuth(DropboxConfiguration(TEST_KEY), FakeDropbox { _, _ -> error("") }.client).beginAuthorization().url)
        assertEquals(setOf("files.metadata.read", "files.content.read", "files.content.write"), url.parameters["scope"]!!.split(" ").toSet())
    }

    @Test
    fun `a token that lists the write scope has write`() = runTest {
        assertEquals(true, grantFrom("files.content.read files.metadata.read files.content.write").writeGranted)
    }

    @Test
    fun `a token whose scopes lack write has no write`() = runTest {
        assertEquals(false, grantFrom("files.content.read files.metadata.read").writeGranted)
    }

    @Test
    fun `a token without a scope list leaves write unknown`() = runTest {
        assertNull(grantFrom(null).writeGranted)
    }

    @Test
    fun `no write scope marks needs-write and a write scope clears it`() = runTest {
        val store = DropboxStateStore(InMemoryPreferences()) { "user" }
        assertFalse(store.get("s").needsWritePermission)
        store.noteWriteScope("s", false)
        assertTrue(store.get("s").needsWritePermission)
        store.noteWriteScope("s", null)
        assertTrue(store.get("s").needsWritePermission)
        store.noteWriteScope("s", true)
        assertFalse(store.get("s").needsWritePermission)
    }

    @Test
    fun `an old stored state without the flag still reads as no flag`() = runTest {
        val prefs = InMemoryPreferences()
        prefs.putString(com.retro99.preferences.api.PreferencesKey.UserScoped("user", "DropboxState_s"), """{"folderPath":"/b","firstScanDone":true}""")
        val state = DropboxStateStore(prefs) { "user" }.get("s")
        assertEquals("/b", state.folderPath)
        assertFalse(state.needsWritePermission)
    }

    @Test
    fun `a missing_scope write marks needs-write and reading keeps working`() = runTest {
        val store = DropboxStateStore(InMemoryPreferences()) { "user" }
        val fake = server { req, _ ->
            if (req.route == "/2/files/upload") json("""{"error":{".tag":"missing_scope","required_scope":"files.content.write"}}""", HttpStatusCode.Unauthorized)
            else json("""{"entries":[],"cursor":"c","has_more":false}""")
        }
        val api = api(fake)
        assertFailsWith<DropboxException.MissingScope> { store.markingMissingScope("s") { api.upload(FILE, ByteArray(1)) } }
        assertTrue(store.get("s").needsWritePermission)
        assertEquals("c", api.listFolder("/Books").cursor)
        // Other failures do not set it.
        store.noteWriteScope("s", true)
        assertFailsWith<DropboxException.Network> { store.markingMissingScope("s") { throw DropboxException.Network() } }
        assertFalse(store.get("s").needsWritePermission)
    }

    @Test
    fun `re-consent for write signs the same server in again and asks for the write scope`() = runTest {
        val callbacks = DropboxOAuthCallbackRegistry()
        var reconnectWith: String? = "unset"
        var opened: String? = null
        val fake = FakeDropbox { _, _ -> json(TOKEN_JSON) }
        val signIn = DropboxSignIn(
            config = DropboxConfiguration(TEST_KEY),
            http = { fake.client },
            callbacks = callbacks,
            connect = { _, reconnect -> reconnectWith = reconnect; DropboxConnectOutcome.Reconnected("srv-9") },
        )
        val result = signIn.reconsentForWrite("srv-9") { url ->
            opened = url
            callbacks.handleRedirect("parrot://dropbox/callback?code=C1&state=" + Url(url).parameters["state"]!!)
        }
        assertTrue(result is DropboxSignInResult.Reconnected)
        assertEquals("srv-9", reconnectWith)
        assertTrue("files.content.write" in Url(opened!!).parameters["scope"]!!)
    }

    @Test
    fun `the write scope of a new token is remembered so screens can stop saying read only`() = runTest {
        val store = DropboxStateStore(InMemoryPreferences()) { "user" }
        assertNull(store.get("s").writeGranted)
        store.noteWriteScope("s", false)
        assertEquals(false, store.get("s").writeGranted)
        store.noteWriteScope("s", null)
        assertEquals(false, store.get("s").writeGranted)
        store.noteWriteScope("s", true)
        assertEquals(true, store.get("s").writeGranted)
    }

    @Test
    fun `a successful write marks the token as able to write and a missing scope marks it as not`() = runTest {
        val store = DropboxStateStore(InMemoryPreferences()) { "user" }
        store.markingMissingScope("s") { }
        assertEquals(true, store.get("s").writeGranted)
        runCatching { store.markingMissingScope("s") { throw DropboxException.MissingScope() } }
        assertEquals(false, store.get("s").writeGranted)
        assertTrue(store.get("s").needsWritePermission)
    }
}
