package com.retro99.hardcover

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** Sending reading status, progress and rating to the reader's own Hardcover account (hardcover.app). */
object Hardcover {
    const val BASE_URL = "https://api.hardcover.app"
    const val GRAPHQL_PATH = "/v1/graphql"

    /** Where the reader makes a token (Hardcover's account, "Hardcover API"). */
    const val TOKEN_PAGE = "https://hardcover.app/account/api"

    const val STATUS_WANT_TO_READ = 1
    const val STATUS_READING = 2
    const val STATUS_READ = 3

    /** One request may take this long (Hardcover's own limit is 30 s; a phone gives up sooner). */
    const val TIMEOUT_MS = 15_000L

    /** The answer is read up to this many bytes; a longer one is not an answer from Hardcover. */
    const val MAX_RESPONSE_BYTES = 256L * 1024

    /** Hardcover's free plan: burst 10, 60 a minute. A pass sends for at most this many books, the rest wait for the next pass. */
    const val MAX_BOOKS_PER_PASS = 3

    /** A book Hardcover refused for its own sake is left alone this long before the next try. */
    const val BOOK_RETRY_SECONDS = 1_800L

    const val USER_AGENT = "Parrot reader (parrotapp.dev)"

    /** A token that can go in a header: no space, line break or other control character inside (the ends are trimmed before). */
    fun isUsableToken(token: String): Boolean = token.isNotEmpty() && token.none { it.isWhitespace() || it.isISOControl() }

    /** The status Parrot wants Hardcover to hold: Read once finished, Currently reading once started, else Want to read. */
    fun targetStatus(progress: Double?, finished: Boolean): Int = when {
        finished -> STATUS_READ
        (progress ?: 0.0) > 0.0 -> STATUS_READING
        else -> STATUS_WANT_TO_READ
    }

    /**
     * The page to log for [progress] (0..1) in an edition of [pages]: rounded, at least page 1 once the book is started, never past
     * the last page. Null when the edition has no page count: Parrot never guesses one.
     */
    fun pageFor(progress: Double, pages: Int?): Int? {
        if (pages == null || pages <= 0) return null
        val clamped = progress.coerceIn(0.0, 1.0)
        if (clamped <= 0.0) return 0
        return (clamped * pages).roundToInt().coerceIn(1, pages)
    }

    /** Whether moving from [sent] to [page] is worth a request: at least 1% of the book (and 1 page) further on. Never backwards. */
    fun progressWorthSending(sent: Int?, page: Int, pages: Int): Boolean {
        if (page <= 0) return false
        if (sent == null) return true
        return page - sent >= maxOf(1, pages / 100)
    }

    /** Wait this long (seconds) after the [failures]th failure in a row: 60, 120, 240 ... up to an hour. */
    fun backoffSeconds(failures: Int): Long {
        if (failures <= 0) return 0
        val exponent = (failures - 1).coerceAtMost(6)
        return minOf(3_600L, 60L shl exponent)
    }

    /**
     * An ISBN-10 or ISBN-13 from text such as "978-0-547-92822-7" or "urn:isbn:0547928221", or null when it is not a valid
     * one (wrong length or a failed check digit: a wrong ISBN would match the wrong book).
     */
    fun normaliseIsbn(raw: String?): String? {
        val text = raw?.uppercase()?.removePrefix("URN:ISBN:")?.filter { it.isDigit() || it == 'X' } ?: return null
        return when {
            text.length == 13 && text.all { it.isDigit() } && (text.startsWith("978") || text.startsWith("979")) && isbn13Ok(text) -> text
            text.length == 10 && text.dropLast(1).all { it.isDigit() } && isbn10Ok(text) -> text
            else -> null
        }
    }

    private fun isbn13Ok(text: String): Boolean =
        text.mapIndexed { i, c -> (c - '0') * if (i % 2 == 0) 1 else 3 }.sum() % 10 == 0

    private fun isbn10Ok(text: String): Boolean =
        text.mapIndexed { i, c -> (if (c == 'X') 10 else c - '0') * (10 - i) }.sum() % 11 == 0
}

/** The reader's Hardcover account as `me` shows it. */
data class HardcoverAccount(val id: Long, val username: String)

/** One Hardcover book the reader can pick as "this is the same book". */
data class HardcoverBookHit(
    val bookId: Long,
    /** The edition that matched the ISBN; null for a title search hit. */
    val editionId: Long?,
    val title: String,
    val authors: String,
    val pages: Int?,
    val year: Int?,
    /** Matched through an ISBN of the book, not through its title. */
    val byIsbn: Boolean,
)

/** The reader's library entry for a book, with the read in progress (if any). */
data class HardcoverEntry(
    val userBookId: Long,
    val statusId: Int,
    val rating: Double?,
    val readId: Long?,
    val readPages: Int?,
    /** The pages of the edition the entry is on, when Hardcover says. */
    val editionPages: Int?,
)

/** What a Hardcover call came to. */
sealed interface HardcoverResult<out T> {
    data class Ok<T>(val value: T) : HardcoverResult<T>

    /** 401: the token is wrong, was revoked or expired. */
    data object Unauthorized : HardcoverResult<Nothing>

    /** 403: the token lacks a permission ([scope] when Hardcover names it). */
    data class MissingScope(val scope: String?) : HardcoverResult<Nothing>

    /** No connection or no name lookup. */
    data object Offline : HardcoverResult<Nothing>

    /** 5xx, a timeout or a Hardcover trouble. */
    data object Unavailable : HardcoverResult<Nothing>

    /** 429: wait this long and try again. */
    data class RetryAfter(val seconds: Long) : HardcoverResult<Nothing>

    /** Hardcover answered with something Parrot does not understand: nothing is marked sent. */
    data object Unexpected : HardcoverResult<Nothing>
}

/** What is stored per book, and synced to Parrot Cloud with the book: the reader's confirmed match and rating. */
@Serializable
data class HardcoverLink(
    val bookId: Long,
    val editionId: Long? = null,
    val title: String = "",
    val pages: Int? = null,
    /** The reader's rating, 0.5 to 5 in halves; null for none. */
    val rating: Double? = null,
)

/** What Parrot last told Hardcover for a book. Local only. */
@Serializable
data class HardcoverPush(
    val userBookId: Long? = null,
    val status: Int? = null,
    val page: Int? = null,
    /** The rating last sent; -1.0 means "removed". */
    val rating: Double? = null,
    /** The book id this was sent for: a changed match starts again. */
    val bookId: Long? = null,
    val ratingOwner: RatingOwner? = null,
    val ratingEdit: RatingEdit? = null,
) {
    @Serializable
    data class RatingOwner(val profileId: String, val accountId: Long)

    /** Only an explicit local action can be queued. A null rating here is an explicit clear. */
    @Serializable
    data class RatingEdit(val id: String, val rating: Double?, val owner: RatingOwner)
}

/** A book's reading as Parrot knows it: progress 0..1, whether it counts as finished, and when it was (epoch millis; null when unknown). */
data class HardcoverReading(val progress: Double?, val finished: Boolean, val finishedAtMillis: Long? = null)
