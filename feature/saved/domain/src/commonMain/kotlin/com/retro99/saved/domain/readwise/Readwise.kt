package com.retro99.saved.domain.readwise

import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.model.SavedItemType
import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant

/** Sending highlights to the reader's own Readwise account (design/READWISE_DESIGN.md). */
object Readwise {
    const val TOKEN_PAGE = "https://readwise.io/access_token"
    const val PRIVACY_PAGE = "https://readwise.io/privacy"
    const val BASE_URL = "https://readwise.io"

    /** Highlights per POST; Readwise documents no maximum. */
    const val BATCH_SIZE = 100

    // Readwise's field limits (API notes 7).
    const val MAX_TEXT = 8191
    const val MAX_NOTE = 8191
    const val MAX_TITLE = 511
    const val MAX_AUTHOR = 1024

    /**
     * What Readwise gets from [books]: every highlight with text, its note, the book's title and
     * author, and its order in the book (1, 2, 3… in the order given, which is book order).
     */
    fun highlights(books: List<SavedItemsExport.BookNotes>): List<ReadwiseHighlight> = books.flatMap { book ->
        book.items.filter { item -> item.type == SavedItemType.Highlight && item.text != null }
            .mapIndexed { index, item ->
                ReadwiseHighlight(
                    id = item.id,
                    bookKey = item.book.key,
                    text = item.text!!.cap(MAX_TEXT),
                    title = book.title.ifBlank { item.book.title.orEmpty() }.cap(MAX_TITLE),
                    author = book.author?.takeIf { it.isNotBlank() }?.cap(MAX_AUTHOR),
                    // Tags go inline at the note's start, as in the Readwise CSV.
                    note = SavedItemsExport.readwiseNote(item)?.cap(MAX_NOTE),
                    location = index + 1,
                    highlightedAt = item.createdAt,
                )
            }
    }

    /** Cut to [max] UTF-16 units, never through a surrogate pair. */
    internal fun String.cap(max: Int): String {
        if (length <= max) return this
        val end = if (this[max - 1].isHighSurrogate()) max - 1 else max
        return substring(0, end)
    }
}

/** One highlight as Readwise takes it: location_type "order", category "books", source "parrot". */
data class ReadwiseHighlight(
    /** Parrot's saved-item id; never sent, it keys the sent record. */
    val id: String,
    val bookKey: String,
    val text: String,
    val title: String,
    val author: String?,
    val note: String?,
    val location: Int,
    val highlightedAt: Instant,
)

sealed interface ReadwiseResult {
    data object Ok : ReadwiseResult
    /** 401 or 403: the token is wrong or was replaced. */
    data object Unauthorized : ReadwiseResult
    data object Offline : ReadwiseResult
    /** 5xx, a timeout or an answer Parrot doesn't understand. */
    data object Unavailable : ReadwiseResult
    /** 429: wait this long and send the same batch again. */
    data class RetryAfter(val seconds: Long) : ReadwiseResult
}

interface ReadwiseApi {
    /** GET /api/v2/auth/: 204 is [ReadwiseResult.Ok]. */
    suspend fun checkToken(token: String): ReadwiseResult

    /** POST /api/v2/highlights/ with these highlights in one request: 200 is [ReadwiseResult.Ok]. */
    suspend fun send(token: String, highlights: List<ReadwiseHighlight>): ReadwiseResult
}

/** This device's Readwise state for the active profile. */
data class ReadwiseLocal(
    val connected: Boolean = false,
    /** Readwise turned the saved token down on a send. */
    val expired: Boolean = false,
    /** The first-send notice was accepted on this device. */
    val noticeAccepted: Boolean = false,
    val lastSentAt: Instant? = null,
    val lastSentCount: Int = 0,
    /** Highlight id → book key, of every highlight already sent from this profile. */
    val sent: Map<String, String> = emptyMap(),
)

/**
 * Local only: the token encrypted on this device (never synced, backed up or logged), the
 * first-send notice flag, and the sent record (a table in the profile's database, kept on disconnect).
 */
interface ReadwiseStore {
    val local: Flow<ReadwiseLocal>
    suspend fun token(): String?
    /** Saves the token and clears the expired mark. */
    suspend fun saveToken(token: String)
    /** Forgets the token and the expired mark; keeps the sent record. */
    suspend fun forget()
    suspend fun setExpired()
    suspend fun acceptNotice()
    /** Marks a batch sent, after Readwise answered 200 for it. */
    suspend fun markSent(highlights: List<ReadwiseHighlight>, at: Instant)
    suspend fun setLastSent(at: Instant, count: Int)
}
