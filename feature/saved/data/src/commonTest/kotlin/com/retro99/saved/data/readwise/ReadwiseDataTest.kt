package com.retro99.saved.data.readwise

import com.retro99.database.api.readwise.ReadwiseSentDatabase
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.saved.domain.readwise.ReadwiseHighlight
import com.retro99.saved.domain.readwise.ReadwiseResult
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ReadwiseDataTest {
    private val token = "secret-token-123"
    private val highlight = ReadwiseHighlight(
        id = "h1", bookKey = "library:a", text = "Quote", title = "Book", author = "Author", note = "Note",
        location = 3, highlightedAt = Instant.parse("2026-10-14T20:11:24Z"),
    )

    private fun api(vararg answers: Pair<HttpStatusCode, String?>, requests: MutableList<HttpRequestData>): ReadwiseHttpApi {
        val queue = answers.toMutableList()
        val engine = MockEngine { request ->
            requests += request
            val (status, retryAfter) = queue.removeAt(0)
            respond("", status, if (retryAfter != null) headersOf("Retry-After", retryAfter) else headersOf())
        }
        return ReadwiseHttpApi(HttpClient(engine)) { "http://mock" }
    }

    @Test
    fun bodyHasTheFieldsReadwiseTakes() {
        val body = ReadwiseHttpApi.body(listOf(highlight, highlight.copy(author = null, note = null)))
        val first = body["highlights"]!!.jsonArray[0].jsonObject
        assertEquals("Quote", first["text"]!!.jsonPrimitive.content)
        assertEquals("Book", first["title"]!!.jsonPrimitive.content)
        assertEquals("Author", first["author"]!!.jsonPrimitive.content)
        assertEquals("Note", first["note"]!!.jsonPrimitive.content)
        assertEquals(3, first["location"]!!.jsonPrimitive.content.toInt())
        assertEquals("order", first["location_type"]!!.jsonPrimitive.content)
        assertEquals("books", first["category"]!!.jsonPrimitive.content)
        assertEquals("parrot", first["source_type"]!!.jsonPrimitive.content)
        assertEquals("2026-10-14T20:11:24Z", first["highlighted_at"]!!.jsonPrimitive.content)
        assertFalse("source_url" in first)
        assertFalse("id" in first)
        val second = body["highlights"]!!.jsonArray[1].jsonObject
        assertFalse("author" in second)
        assertFalse("note" in second)
    }

    @Test
    fun mapsStatusesAndSendsTheTokenOnlyInTheHeader() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val api = api(
            HttpStatusCode.NoContent to null,
            HttpStatusCode.Unauthorized to null,
            HttpStatusCode.OK to null,
            HttpStatusCode.TooManyRequests to "17",
            HttpStatusCode.Forbidden to null,
            HttpStatusCode.BadGateway to null,
            requests = requests,
        )
        assertEquals(ReadwiseResult.Ok, api.checkToken(token))
        assertEquals(ReadwiseResult.Unauthorized, api.checkToken(token))
        assertEquals(ReadwiseResult.Ok, api.send(token, listOf(highlight)))
        assertEquals(ReadwiseResult.RetryAfter(17), api.send(token, listOf(highlight)))
        assertEquals(ReadwiseResult.Unauthorized, api.send(token, listOf(highlight)))
        assertEquals(ReadwiseResult.Unavailable, api.send(token, listOf(highlight)))
        assertEquals("http://mock/api/v2/auth/", requests[0].url.toString())
        assertEquals("http://mock/api/v2/highlights/", requests[2].url.toString())
        requests.forEach { request ->
            assertEquals("Token $token", request.headers["Authorization"])
            assertFalse(token in request.url.toString())
            val body = (request.body as? TextContent)?.text.orEmpty()
            assertFalse(token in body)
        }
        val sent = Json.parseToJsonElement((requests[2].body as TextContent).text).jsonObject
        assertEquals(1, sent["highlights"]!!.jsonArray.size)
    }

    @Test
    fun noConnectionReadsAsOffline() = runTest {
        val api = ReadwiseHttpApi(HttpClient(MockEngine { error("no route to host") })) { "http://mock" }
        assertEquals(ReadwiseResult.Offline, api.checkToken(token))
    }

    private class FakeSent : ReadwiseSentDatabase {
        val rows = MutableStateFlow<Map<String, String>>(emptyMap())
        override fun observeSent(): Flow<Map<String, String>> = rows
        override suspend fun markSent(sent: Map<String, String>, sentAtMillis: Long) {
            rows.value = rows.value + sent
        }
    }

    private class OneProfile(private val id: String) : UserRegistry {
        private val profile = UserProfile(id, "Test", createdAt = 0)
        override fun observeAllProfiles() = flowOf(listOf(profile))
        override suspend fun getAllProfiles() = listOf(profile)
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?) = profile
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String) = profile
        override fun observeActiveProfile() = flowOf(profile)
        override suspend fun getActiveProfile() = profile
        override fun getActiveProfileId() = id
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles() = true
        override fun isProfileActive() = true
    }

    @Test
    fun storeKeepsTheTokenPerProfileAndTheSentRecordOnDisconnect() = runTest {
        val preferences = InMemoryPreferences()
        val sent = FakeSent()
        val store = ReadwiseLocalStore(preferences, OneProfile("p1"), sent)
        store.saveToken(token)
        store.markSent(listOf(highlight), Instant.parse("2026-10-16T10:00:00Z"))
        val connected = store.local.first()
        assertTrue(connected.connected)
        assertEquals(mapOf("h1" to "library:a"), connected.sent)
        // Nothing a log line could print carries the token.
        assertFalse(token in connected.toString())
        assertEquals(token, store.token())
        // The stored form is the platform's: plain on Android and iPhone, sealed ("wc1:") by the web secret store.
        val stored = preferences.getStringOrNull(com.retro99.preferences.api.PreferencesKey.UserScoped("p1", "ReadwiseToken"))
        if (readwiseTokenIsSealed) {
            assertTrue(stored?.startsWith("wc1:") == true, "the web must store the token sealed, not plain")
            assertFalse(token in stored.orEmpty(), "the sealed form must not contain the token")
        } else {
            assertEquals(token, stored)
        }

        store.setExpired()
        assertTrue(store.local.first().expired)
        store.forget()
        val after = store.local.first()
        assertFalse(after.connected)
        assertFalse(after.expired)
        assertNull(store.token())
        assertEquals(1, after.sent.size)
    }
}
