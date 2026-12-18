package com.retro99.hardcover

import com.retro99.base.network.parseRetryAfterMillis
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readRemaining
import kotlinx.io.readString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/** Where Hardcover is: api.hardcover.app, except in a debug build pointed at a local stub. */
fun interface HardcoverBaseUrl {
    fun get(): String
}

@Single(binds = [HardcoverBaseUrl::class])
class ProductionHardcoverBaseUrl : HardcoverBaseUrl {
    override fun get(): String = Hardcover.BASE_URL
}

/** The calls Parrot makes to Hardcover's GraphQL API. The token goes in the Authorization header only. */
interface HardcoverApi {
    /** `me`: the account the token belongs to. */
    suspend fun me(token: String): HardcoverResult<HardcoverAccount>

    /** Hardcover books with an edition of one of [isbns] (already normalised). */
    suspend fun findByIsbn(token: String, isbns: List<String>): HardcoverResult<List<HardcoverBookHit>>

    /** Hardcover's book search for [query] (title and author text). */
    suspend fun search(token: String, query: String): HardcoverResult<List<HardcoverBookHit>>

    /** The reader's library entry for [bookId]; Ok(null) when the book is not in their library. */
    suspend fun entry(token: String, bookId: Long): HardcoverResult<HardcoverEntry?>

    suspend fun insertEntry(token: String, bookId: Long, editionId: Long?, statusId: Int): HardcoverResult<HardcoverEntry>

    suspend fun setStatus(token: String, userBookId: Long, statusId: Int): HardcoverResult<HardcoverEntry>

    /** [rating] 0.5..5 in halves, or null to remove it. */
    suspend fun setRating(token: String, userBookId: Long, rating: Double?): HardcoverResult<HardcoverEntry>

    suspend fun setProgress(token: String, readId: Long, page: Int): HardcoverResult<Unit>

    /** Closes the read [readId] on [date] ("YYYY-MM-DD"): setting the status to Read leaves the open read without a finish date. */
    suspend fun finishRead(token: String, readId: Long, date: String): HardcoverResult<Unit>

    /** Starts a read for the entry [userBookId] at [page] ([editionId] when the match has one); Ok holds the new read's id. */
    suspend fun startRead(token: String, userBookId: Long, editionId: Long?, page: Int): HardcoverResult<Long>
}

/**
 * Hardcover GraphQL (https://api.hardcover.app/v1/graphql, "Bearer" token). Every request has a timeout and every answer is read
 * under a size limit. Nothing here logs: not the token, not the bodies.
 */
@Single(binds = [HardcoverApi::class])
class HardcoverHttpApi(
    @Provided httpClient: HttpClient,
    private val baseUrl: HardcoverBaseUrl,
    private val clockMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : HardcoverApi {
    /** Never follows a redirect: the Bearer token must not travel to a host other than Hardcover's. */
    private val httpClient: HttpClient = httpClient.config { followRedirects = false }

    override suspend fun me(token: String): HardcoverResult<HardcoverAccount> =
        call(token, "query { me { id username } }") { data ->
            val me = data["me"].firstObject() ?: return@call null
            HardcoverAccount(me["id"].long() ?: return@call null, me["username"].text() ?: return@call null)
        }

    override suspend fun findByIsbn(token: String, isbns: List<String>): HardcoverResult<List<HardcoverBookHit>> {
        if (isbns.isEmpty()) return HardcoverResult.Ok(emptyList())
        val variables = buildJsonObject { put("isbns", JsonArray(isbns.map(::JsonPrimitive))) }
        return call(token, ISBN_QUERY, variables) { data ->
            (data["editions"] as? JsonArray)?.mapNotNull { edition ->
                val e = edition as? JsonObject ?: return@mapNotNull null
                val book = e["book"] as? JsonObject ?: return@mapNotNull null
                HardcoverBookHit(
                    bookId = book["id"].long() ?: return@mapNotNull null,
                    editionId = e["id"].long(),
                    title = book["title"].text() ?: return@mapNotNull null,
                    authors = (book["contributions"] as? JsonArray).orEmpty()
                        .mapNotNull { (((it as? JsonObject)?.get("author")) as? JsonObject)?.get("name").text() }
                        .distinct().joinToString(", "),
                    pages = e["pages"].int(),
                    year = null,
                    byIsbn = true,
                )
            }?.distinctBy { it.bookId }
        }
    }

    override suspend fun search(token: String, query: String): HardcoverResult<List<HardcoverBookHit>> {
        val variables = buildJsonObject { put("q", query) }
        return call(token, SEARCH_QUERY, variables) { data ->
            val results = (data["search"] as? JsonObject)?.get("results")
            // `results` is a JSON scalar: an object, or the same object as text.
            val obj = when (results) {
                is JsonObject -> results
                is JsonPrimitive -> results.contentOrNull?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                else -> null
            } ?: return@call null
            (obj["hits"] as? JsonArray)?.mapNotNull { hit ->
                val doc = ((hit as? JsonObject)?.get("document")) as? JsonObject ?: return@mapNotNull null
                HardcoverBookHit(
                    bookId = doc["id"].long() ?: return@mapNotNull null,
                    editionId = null,
                    title = doc["title"].text() ?: return@mapNotNull null,
                    authors = (doc["author_names"] as? JsonArray).orEmpty().mapNotNull { it.text() }.joinToString(", "),
                    pages = doc["pages"].int()?.takeIf { it > 0 },
                    year = doc["release_year"].int(),
                    byIsbn = false,
                )
            }
        }
    }

    override suspend fun entry(token: String, bookId: Long): HardcoverResult<HardcoverEntry?> {
        val variables = buildJsonObject { put("bookId", bookId) }
        return when (val answer = callRaw(token, ENTRY_QUERY, variables)) {
            is HardcoverResult.Ok -> {
                val rows = answer.value["me"].firstObject()?.get("user_books") as? JsonArray ?: return HardcoverResult.Unexpected
                if (rows.isEmpty()) HardcoverResult.Ok(null)
                else (rows.first() as? JsonObject)?.let(::entryOf)?.let { HardcoverResult.Ok<HardcoverEntry?>(it) } ?: HardcoverResult.Unexpected
            }
            else -> answer.failure()
        }
    }

    override suspend fun insertEntry(token: String, bookId: Long, editionId: Long?, statusId: Int): HardcoverResult<HardcoverEntry> {
        val edition = if (editionId != null) ", edition_id: $editionId" else ""
        return mutation(token, "insert_user_book(object: {book_id: $bookId, status_id: $statusId$edition}) { error user_book { $ENTRY_FIELDS } }", "user_book")
    }

    override suspend fun setStatus(token: String, userBookId: Long, statusId: Int): HardcoverResult<HardcoverEntry> =
        mutation(token, "update_user_book(id: $userBookId, object: {status_id: $statusId}) { error user_book { $ENTRY_FIELDS } }", "user_book")

    override suspend fun setRating(token: String, userBookId: Long, rating: Double?): HardcoverResult<HardcoverEntry> {
        val value = rating?.let { it.coerceIn(0.5, 5.0).toString() } ?: "null"
        return mutation(token, "update_user_book(id: $userBookId, object: {rating: $value}) { error user_book { $ENTRY_FIELDS } }", "user_book")
    }

    override suspend fun setProgress(token: String, readId: Long, page: Int): HardcoverResult<Unit> {
        val field = "update_user_book_read"
        return when (val answer = callRaw(token, "mutation { $field(id: $readId, object: {progress_pages: $page}) { error user_book_read { id progress_pages } } }")) {
            is HardcoverResult.Ok -> {
                val payload = answer.value[field] as? JsonObject ?: return HardcoverResult.Unexpected
                if (payload["error"].text() != null) HardcoverResult.Unexpected else HardcoverResult.Ok(Unit)
            }
            else -> answer.failure()
        }
    }

    override suspend fun finishRead(token: String, readId: Long, date: String): HardcoverResult<Unit> {
        val field = "update_user_book_read"
        return when (val answer = callRaw(token, "mutation { $field(id: $readId, object: {finished_at: \"$date\"}) { error user_book_read { id finished_at } } }")) {
            is HardcoverResult.Ok -> {
                val payload = answer.value[field] as? JsonObject ?: return HardcoverResult.Unexpected
                if (payload["error"].text() != null) HardcoverResult.Unexpected else HardcoverResult.Ok(Unit)
            }
            else -> answer.failure()
        }
    }

    override suspend fun startRead(token: String, userBookId: Long, editionId: Long?, page: Int): HardcoverResult<Long> {
        val field = "insert_user_book_read"
        val edition = if (editionId != null) ", edition_id: $editionId" else ""
        val query = "mutation { $field(user_book_id: $userBookId, user_book_read: {progress_pages: $page$edition}) { error user_book_read { id progress_pages } } }"
        return when (val answer = callRaw(token, query)) {
            is HardcoverResult.Ok -> {
                val payload = answer.value[field] as? JsonObject ?: return HardcoverResult.Unexpected
                if (payload["error"].text() != null) return HardcoverResult.Unexpected
                (payload["user_book_read"] as? JsonObject)?.get("id").long()?.let { HardcoverResult.Ok(it) } ?: HardcoverResult.Unexpected
            }
            else -> answer.failure()
        }
    }

    private suspend fun mutation(token: String, body: String, resultField: String): HardcoverResult<HardcoverEntry> {
        val field = body.substringBefore('(')
        return when (val answer = callRaw(token, "mutation { $body }")) {
            is HardcoverResult.Ok -> {
                val payload = answer.value[field] as? JsonObject ?: return HardcoverResult.Unexpected
                if (payload["error"].text() != null) return HardcoverResult.Unexpected
                (payload[resultField] as? JsonObject)?.let(::entryOf)?.let { HardcoverResult.Ok(it) } ?: HardcoverResult.Unexpected
            }
            else -> answer.failure()
        }
    }

    private fun entryOf(row: JsonObject): HardcoverEntry? {
        val read = (row["user_book_reads"] as? JsonArray)?.firstOrNull() as? JsonObject
        return HardcoverEntry(
            userBookId = row["id"].long() ?: return null,
            statusId = row["status_id"].int() ?: return null,
            rating = row["rating"].double(),
            readId = read?.get("id").long(),
            readPages = read?.get("progress_pages").int(),
            editionPages = ((row["edition"] as? JsonObject)?.get("pages")).int() ?: ((read?.get("edition") as? JsonObject)?.get("pages")).int(),
        )
    }

    private suspend fun <T> call(
        token: String,
        query: String,
        variables: JsonObject? = null,
        parse: (JsonObject) -> T?,
    ): HardcoverResult<T> = when (val answer = callRaw(token, query, variables)) {
        is HardcoverResult.Ok -> parse(answer.value)?.let { HardcoverResult.Ok(it) } ?: HardcoverResult.Unexpected
        else -> answer.failure()
    }

    @Suppress("UNCHECKED_CAST")
    private fun HardcoverResult<*>.failure(): HardcoverResult<Nothing> = this as HardcoverResult<Nothing>

    /** POSTs one GraphQL request; Ok holds the answer's `data` object. */
    private suspend fun callRaw(token: String, query: String, variables: JsonObject? = null): HardcoverResult<JsonObject> = try {
        // A token that cannot be a header value would throw in the engine and read as "offline": it is a bad token.
        val bare = token.removePrefix("Bearer ").trim()
        if (!Hardcover.isUsableToken(bare)) return HardcoverResult.Unauthorized
        val body = buildJsonObject {
            put("query", query)
            if (variables != null) put("variables", variables)
        }
        val response = httpClient.post(baseUrl.get().trimEnd('/') + Hardcover.GRAPHQL_PATH) {
            header(HttpHeaders.Authorization, "Bearer $bare")
            header(HttpHeaders.UserAgent, Hardcover.USER_AGENT)
            header(HttpHeaders.Accept, ContentType.Application.Json.toString())
            setBody(TextContent(body.toString(), ContentType.Application.Json))
            timeout { requestTimeoutMillis = Hardcover.TIMEOUT_MS }
        }
        interpret(response)
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpRequestTimeoutException) {
        HardcoverResult.Unavailable
    } catch (e: Exception) {
        // No connection or no name lookup. shortcut: every other transport failure reads as offline too.
        HardcoverResult.Offline
    }

    private suspend fun interpret(response: HttpResponse): HardcoverResult<JsonObject> {
        val status = response.status.value
        val declared = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (declared != null && declared > Hardcover.MAX_RESPONSE_BYTES) return HardcoverResult.Unexpected
        val text = readLimited(response) ?: return HardcoverResult.Unexpected
        return when {
            status == 401 -> HardcoverResult.Unauthorized
            status == 403 -> HardcoverResult.MissingScope(scopeOf(text))
            status == 429 -> HardcoverResult.RetryAfter(
                parseRetryAfterMillis(response.headers[HttpHeaders.RetryAfter], clockMillis())?.div(1000)?.coerceIn(1, 3_600) ?: 60,
            )
            status == 408 || status in 500..599 -> HardcoverResult.Unavailable
            status != 200 -> HardcoverResult.Unexpected
            else -> parseData(text)
        }
    }

    /** At most [Hardcover.MAX_RESPONSE_BYTES] of the body; null when there is more. */
    private suspend fun readLimited(response: HttpResponse): String? {
        val channel = response.bodyAsChannel()
        return try {
            val bytes = channel.readRemaining(Hardcover.MAX_RESPONSE_BYTES + 1)
            val text = bytes.readString()
            text.takeIf { it.length <= Hardcover.MAX_RESPONSE_BYTES }
        } finally {
            channel.cancel(null)
        }
    }

    private fun scopeOf(text: String): String? =
        runCatching { (Json.parseToJsonElement(text) as? JsonObject)?.get("scope").text() }.getOrNull()

    private fun parseData(text: String): HardcoverResult<JsonObject> {
        val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return HardcoverResult.Unexpected
        val data = root["data"] as? JsonObject
        val errors = root["errors"] as? JsonArray
        if (data == null || (errors != null && errors.isNotEmpty() && data.values.all { it is JsonNull })) {
            val messages = errors.orEmpty().joinToString(" ") { ((it as? JsonObject)?.get("message")).text().orEmpty() }.lowercase()
            return when {
                authenticationFailed(errors) -> HardcoverResult.Unauthorized
                "scope" in messages || "permission" in messages -> HardcoverResult.MissingScope(null)
                "timeout" in messages -> HardcoverResult.Unavailable
                else -> HardcoverResult.Unexpected
            }
        }
        return HardcoverResult.Ok(data)
    }

    /**
     * Only Hardcover's own authentication errors (Hasura's `extensions.code`, or its fixed "Could not verify JWT" text) lock the token:
     * any other error that happens to contain "token" or "expired" (a book called that, echoed back) must not.
     */
    private fun authenticationFailed(errors: JsonArray?): Boolean = errors.orEmpty().any { error ->
        val obj = error as? JsonObject
        val code = ((obj?.get("extensions")) as? JsonObject)?.get("code").text()
        code in AUTH_CODES || obj?.get("message").text()?.startsWith("Could not verify JWT", ignoreCase = true) == true
    }

    private companion object {
        val AUTH_CODES = setOf("invalid-jwt", "access-denied", "invalid-headers", "unauthorized", "unauthenticated")

        const val ENTRY_FIELDS = "id status_id rating edition { pages } " +
            "user_book_reads(where: {finished_at: {_is_null: true}}, order_by: {id: desc}, limit: 1) { id progress_pages edition { pages } }"

        const val ENTRY_QUERY = "query(\$bookId: Int!) { me { user_books(where: {book_id: {_eq: \$bookId}}, limit: 1) { $ENTRY_FIELDS } } }"

        const val ISBN_QUERY = "query(\$isbns: [String!]!) { editions(where: {_or: [{isbn_13: {_in: \$isbns}}, {isbn_10: {_in: \$isbns}}]}, limit: 5) " +
            "{ id pages book { id title contributions { author { name } } } } }"

        const val SEARCH_QUERY = "query(\$q: String!) { search(query: \$q, query_type: \"Book\", per_page: 5, page: 1) { results } }"
    }
}

/** `me` is a list in Hardcover's schema and an object in the docs' examples: take the first object of either. */
private fun JsonElement?.firstObject(): JsonObject? = when (this) {
    is JsonObject -> this
    is JsonArray -> firstOrNull() as? JsonObject
    else -> null
}

private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf { it.isNotEmpty() }
private fun JsonElement?.long(): Long? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }
private fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
private fun JsonElement?.double(): Double? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.doubleOrNull }
