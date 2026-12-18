package com.retro99.hardcover

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HardcoverApiTest {
    private val token = "secret-token-123"
    private val requests = mutableListOf<HttpRequestData>()

    private fun api(status: HttpStatusCode = HttpStatusCode.OK, body: String, vararg headers: Pair<String, String>, fail: Exception? = null): HardcoverHttpApi {
        val engine = MockEngine { request ->
            requests += request
            if (fail != null) throw fail
            respond(body, status, headersOf(HttpHeaders.ContentType to listOf("application/json"), *headers.map { it.first to listOf(it.second) }.toTypedArray()))
        }
        return HardcoverHttpApi(HttpClient(engine) { install(HttpTimeout) }, { "http://stub" })
    }

    private fun sent() = Json.parseToJsonElement((requests.last().body as TextContent).text).jsonObject

    @Test
    fun meSendsTheBearerTokenOnlyInTheHeaderAndReadsTheAccount() = runTest {
        val result = api(body = """{"data":{"me":[{"id":42,"username":"reader"}]}}""").me(token)
        assertEquals(HardcoverResult.Ok(HardcoverAccount(42, "reader")), result)
        val request = requests.single()
        assertEquals("Bearer $token", request.headers[HttpHeaders.Authorization])
        assertEquals("http://stub/v1/graphql", request.url.toString())
        assertFalse(token in (request.body as TextContent).text)
        assertTrue(request.headers[HttpHeaders.UserAgent]!!.startsWith("Parrot"))
        assertTrue("me" in sent()["query"]!!.jsonPrimitive.content)
    }

    @Test
    fun meAcceptsTheDocsObjectFormToo() = runTest {
        assertEquals(HardcoverResult.Ok(HardcoverAccount(1, "a")), api(body = """{"data":{"me":{"id":1,"username":"a"}}}""").me(token))
    }

    @Test
    fun aTokenWithAControlCharacterOrASpaceInsideIsRefusedBeforeAnythingIsSent() = runTest {
        assertEquals(HardcoverResult.Unauthorized, api(body = """{"data":{"me":[{"id":1,"username":"x"}]}}""").me("abc\ndef"))
        assertEquals(HardcoverResult.Unauthorized, api(body = "{}").me("abc def"))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun aPastedBearerPrefixIsNotDoubled() = runTest {
        api(body = """{"data":{"me":[{"id":1,"username":"a"}]}}""").me("Bearer $token")
        assertEquals("Bearer $token", requests.single().headers[HttpHeaders.Authorization])
    }

    @Test
    fun everyAnswerHasAPlainOutcome() = runTest {
        assertEquals(HardcoverResult.Unauthorized, api(HttpStatusCode.Unauthorized, """{"error":"invalid_token"}""").me(token))
        assertEquals(HardcoverResult.MissingScope("write:library"), api(HttpStatusCode.Forbidden, """{"error":"insufficient_scope","scope":"write:library"}""").me(token))
        assertEquals(HardcoverResult.MissingScope(null), api(HttpStatusCode.Forbidden, "no json").me(token))
        assertEquals(HardcoverResult.RetryAfter(17), api(HttpStatusCode.TooManyRequests, "{}", HttpHeaders.RetryAfter to "17").me(token))
        assertEquals(HardcoverResult.RetryAfter(60), api(HttpStatusCode.TooManyRequests, "{}").me(token))
        assertEquals(HardcoverResult.Unavailable, api(HttpStatusCode.ServiceUnavailable, "{}").me(token))
        assertEquals(HardcoverResult.Unavailable, api(HttpStatusCode.RequestTimeout, "{}").me(token))
        assertEquals(HardcoverResult.Unavailable, api(HttpStatusCode.InternalServerError, "oops").me(token))
        assertEquals(HardcoverResult.Unexpected, api(HttpStatusCode.NotFound, "{}").me(token))
        assertEquals(HardcoverResult.Unexpected, api(body = "<html>captive portal</html>").me(token))
        assertEquals(HardcoverResult.Unexpected, api(body = """{"data":{"me":[]}}""").me(token))
        assertEquals(HardcoverResult.Unexpected, api(body = """{"data":{"other":1}}""").me(token))
        assertEquals(HardcoverResult.Offline, api(body = "", fail = RuntimeException("no route")).me(token))
    }

    @Test
    fun aGraphqlErrorBodyIsClassified() = runTest {
        assertEquals(HardcoverResult.Unauthorized, api(body = """{"errors":[{"message":"Could not verify JWT: JWTExpired"}]}""").me(token))
        assertEquals(HardcoverResult.MissingScope(null), api(body = """{"errors":[{"message":"insufficient permission"}]}""").me(token))
        assertEquals(HardcoverResult.Unexpected, api(body = """{"errors":[{"message":"field not found"}]}""").me(token))
    }

    @Test
    fun anAnswerOverTheSizeLimitIsRefused() = runTest {
        val huge = """{"data":{"me":[{"id":1,"username":"${"a".repeat((Hardcover.MAX_RESPONSE_BYTES + 10).toInt())}"}]}}"""
        assertEquals(HardcoverResult.Unexpected, api(body = huge).me(token))
    }

    @Test
    fun isbnSearchReadsBookEditionPagesAndAuthors() = runTest {
        val body = """{"data":{"editions":[
            {"id":900,"pages":310,"book":{"id":7,"title":"The Hobbit","contributions":[{"author":{"name":"J.R.R. Tolkien"}}]}},
            {"id":901,"pages":null,"book":{"id":7,"title":"The Hobbit","contributions":[]}}]}}"""
        val result = api(body = body).findByIsbn(token, listOf("9780547928227"))
        val hits = (result as HardcoverResult.Ok).value
        assertEquals(1, hits.size) // one book, however many editions matched
        assertEquals(HardcoverBookHit(7, 900, "The Hobbit", "J.R.R. Tolkien", 310, null, true), hits.single())
        assertEquals("""["9780547928227"]""", sent()["variables"]!!.jsonObject["isbns"].toString())
    }

    @Test
    fun titleSearchReadsTheTypesenseHits() = runTest {
        val body = """{"data":{"search":{"results":{"hits":[
            {"document":{"id":"7","title":"The Hobbit","author_names":["J.R.R. Tolkien"],"pages":300,"release_year":1937}},
            {"document":{"id":"8","title":"Odd","author_names":[],"pages":0}},
            {"document":{"title":"no id"}}]}}}}"""
        val hits = (api(body = body).search(token, "hobbit tolkien") as HardcoverResult.Ok).value
        assertEquals(listOf(HardcoverBookHit(7, null, "The Hobbit", "J.R.R. Tolkien", 300, 1937, false), HardcoverBookHit(8, null, "Odd", "", null, null, false)), hits)
        assertEquals("hobbit tolkien", sent()["variables"]!!.jsonObject["q"]!!.jsonPrimitive.content)
    }

    @Test
    fun theSearchResultsMayComeAsText() = runTest {
        val inner = """{"hits":[{"document":{"id":"7","title":"T"}}]}""".replace("\"", "\\\"")
        val hits = (api(body = """{"data":{"search":{"results":"$inner"}}}""").search(token, "t") as HardcoverResult.Ok).value
        assertEquals(1, hits.size)
    }

    private val entryRow = """{"id":55,"status_id":2,"rating":4.5,"edition":{"pages":320},
        "user_book_reads":[{"id":66,"progress_pages":100,"edition":{"pages":300}}]}"""

    @Test
    fun anEntryCarriesItsStatusRatingAndTheOpenRead() = runTest {
        val result = api(body = """{"data":{"me":[{"user_books":[$entryRow]}]}}""").entry(token, 7)
        assertEquals(HardcoverResult.Ok<HardcoverEntry?>(HardcoverEntry(55, 2, 4.5, 66, 100, 320)), result)
        assertEquals(7L, sent()["variables"]!!.jsonObject["bookId"]!!.jsonPrimitive.content.toLong())
    }

    @Test
    fun aBookNotInTheLibraryIsNullAndAMalformedAnswerIsUnexpected() = runTest {
        assertEquals(HardcoverResult.Ok(null), api(body = """{"data":{"me":[{"user_books":[]}]}}""").entry(token, 7))
        assertEquals(HardcoverResult.Unexpected, api(body = """{"data":{"me":[{"user_books":[{"id":1}]}]}}""").entry(token, 7))
        assertEquals(HardcoverResult.Unexpected, api(body = """{"data":{"me":[{}]}}""").entry(token, 7))
    }

    @Test
    fun mutationsAreBuiltWithIntegersOnlyAndReadTheirEntry() = runTest {
        val ok = """{"data":{"insert_user_book":{"error":null,"user_book":$entryRow}}}"""
        val inserted = api(body = ok).insertEntry(token, 7, 900, 2)
        assertEquals(55L, (inserted as HardcoverResult.Ok).value.userBookId)
        val query = sent()["query"]!!.jsonPrimitive.content
        assertTrue("insert_user_book(object: {book_id: 7, status_id: 2, edition_id: 900})" in query, query)
        api(body = ok).insertEntry(token, 7, null, 1)
        assertFalse("edition_id" in sent()["query"]!!.jsonPrimitive.content)

        api(body = """{"data":{"update_user_book":{"error":null,"user_book":$entryRow}}}""").setStatus(token, 55, 3)
        assertTrue("update_user_book(id: 55, object: {status_id: 3})" in sent()["query"]!!.jsonPrimitive.content)
        api(body = """{"data":{"update_user_book":{"error":null,"user_book":$entryRow}}}""").setRating(token, 55, 4.5)
        assertTrue("object: {rating: 4.5}" in sent()["query"]!!.jsonPrimitive.content)
        api(body = """{"data":{"update_user_book":{"error":null,"user_book":$entryRow}}}""").setRating(token, 55, null)
        assertTrue("object: {rating: null}" in sent()["query"]!!.jsonPrimitive.content)
        api(body = """{"data":{"update_user_book":{"error":null,"user_book":$entryRow}}}""").setRating(token, 55, 99.0)
        assertTrue("object: {rating: 5.0}" in sent()["query"]!!.jsonPrimitive.content)
        assertEquals(HardcoverResult.Ok(Unit), api(body = """{"data":{"update_user_book_read":{"error":null,"user_book_read":{"id":66,"progress_pages":120}}}}""").setProgress(token, 66, 120))
        assertTrue("update_user_book_read(id: 66, object: {progress_pages: 120})" in sent()["query"]!!.jsonPrimitive.content)
    }

    @Test
    fun startingAReadSendsTheEntryAndPageAndReadsTheNewReadId() = runTest {
        val ok = """{"data":{"insert_user_book_read":{"error":null,"user_book_read":{"id":66,"progress_pages":120}}}}"""
        assertEquals(HardcoverResult.Ok(66L), api(body = ok).startRead(token, 55, 900, 120))
        val query = sent()["query"]!!.jsonPrimitive.content
        assertTrue("insert_user_book_read(user_book_id: 55, user_book_read: {progress_pages: 120, edition_id: 900})" in query, query)
        api(body = ok).startRead(token, 55, null, 120)
        assertFalse("edition_id" in sent()["query"]!!.jsonPrimitive.content)
        // No read in the answer, or an error: not a committed write.
        assertEquals(HardcoverResult.Unexpected, api(body = """{"data":{"insert_user_book_read":{"error":null,"user_book_read":null}}}""").startRead(token, 55, null, 1))
        assertEquals(HardcoverResult.Unexpected, api(body = """{"data":{"insert_user_book_read":{"error":"no","user_book_read":null}}}""").startRead(token, 55, null, 1))
    }

    @Test
    fun finishingAReadSendsTheDateAndAnErrorIsNotACommittedWrite() = runTest {
        val ok = """{"data":{"update_user_book_read":{"error":null,"user_book_read":{"id":66,"finished_at":"2026-11-14"}}}}"""
        assertEquals(HardcoverResult.Ok(Unit), api(body = ok).finishRead(token, 66, "2026-11-14"))
        assertTrue("""update_user_book_read(id: 66, object: {finished_at: "2026-11-14"})""" in sent()["query"]!!.jsonPrimitive.content)
        assertEquals(HardcoverResult.Unexpected, api(body = """{"data":{"update_user_book_read":{"error":"no","user_book_read":null}}}""").finishRead(token, 66, "2026-11-14"))
    }

    @Test
    fun aMutationThatReportsAnErrorIsNotACommittedWrite() = runTest {
        assertEquals(HardcoverResult.Unexpected, api(body = """{"data":{"update_user_book":{"error":"not allowed","user_book":null}}}""").setStatus(token, 55, 3))
        assertEquals(HardcoverResult.Unexpected, api(body = """{"data":{"update_user_book_read":{"error":"no","user_book_read":null}}}""").setProgress(token, 66, 1))
        assertEquals(HardcoverResult.Unexpected, api(body = """{"data":{"update_user_book":null}}""").setStatus(token, 55, 3))
    }

    @Test
    fun noIsbnMeansNoRequest() = runTest {
        assertEquals(HardcoverResult.Ok(emptyList<HardcoverBookHit>()), api(body = "{}").findByIsbn(token, emptyList()))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun theProductionAddressIsHardcoversOwn() {
        assertEquals("https://api.hardcover.app", ProductionHardcoverBaseUrl().get())
        assertIs<HardcoverBaseUrl>(ProductionHardcoverBaseUrl())
        assertNull(null)
    }

    @Test
    fun onlyAnAuthenticationErrorOfHardcoverLocksTheTokenNotAnyTextWithTheWordInIt() = runTest {
        // QA-BUG-NEW-feat-hardcover review: free text such as a book titled "Expired" echoed in a search error must not lock the account.
        assertEquals(HardcoverResult.Unexpected, api(body = """{"errors":[{"message":"unexpected token near 'Expired' in query"}]}""").me(token))
        assertEquals(HardcoverResult.Unexpected, api(body = """{"errors":[{"message":"unauthenticated users cannot search"}]}""").search(token, "Expired"))
        assertEquals(HardcoverResult.Unexpected, api(body = """{"errors":[{"message":"jwt is a word in this title"}]}""").me(token))
        assertEquals(HardcoverResult.Unauthorized, api(body = """{"errors":[{"message":"x","extensions":{"code":"invalid-jwt"}}]}""").me(token))
        assertEquals(HardcoverResult.Unauthorized, api(body = """{"errors":[{"message":"x","extensions":{"code":"access-denied"}}]}""").me(token))
    }

    @Test
    fun everyHalfStepRatingIsRenderedAsAPlainDecimal() = runTest {
        val ok = """{"data":{"update_user_book":{"error":null,"user_book":$entryRow}}}"""
        for (half in 1..10) {
            val rating = half / 2.0
            api(body = ok).setRating(token, 55, rating)
            val expected = "object: {rating: ${half / 2}.${if (half % 2 == 0) 0 else 5}}"
            assertTrue(expected in sent()["query"]!!.jsonPrimitive.content, sent()["query"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun aRedirectIsNeverFollowedSoTheTokenCannotLeaveForAnotherHost() = runTest {
        for (status in listOf(HttpStatusCode.MovedPermanently, HttpStatusCode.Found, HttpStatusCode.SeeOther, HttpStatusCode.TemporaryRedirect, HttpStatusCode.PermanentRedirect)) {
            val seen = mutableListOf<String>()
            val engine = MockEngine { request ->
                seen += request.url.toString()
                if (request.url.host == "stub") respond("", status, headersOf(HttpHeaders.Location to listOf("http://elsewhere/v1/graphql")))
                else respond("""{"data":{"me":[{"id":1,"username":"a"}]}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
            }
            val result = HardcoverHttpApi(HttpClient(engine) { install(HttpTimeout) }, { "http://stub" }).me(token)
            assertEquals(HardcoverResult.Unexpected, result, "status $status")
            assertEquals(listOf("http://stub/v1/graphql"), seen, "status $status")
        }
    }
}
