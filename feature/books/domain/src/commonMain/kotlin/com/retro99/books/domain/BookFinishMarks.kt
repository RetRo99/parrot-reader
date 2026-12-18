package com.retro99.books.domain

import kotlinx.coroutines.flow.Flow

/** A hand "Mark as finished" or "Mark as unread", and when it was made. */
data class BookFinishMark(val finished: Boolean, val atMillis: Long)

/**
 * Hand marks are kept in the reader settings table, one key per book, so they sync through
 * Parrot Cloud without a migration, as the reading goals do. The reader ignores these keys.
 * The yearly books goal counts a hand-finished book in the year it was marked; a later
 * "Mark as unread" cancels the finishes before it.
 */
object BookFinishMarks {
    const val KEY_PREFIX = "book_mark_"
    private const val FINISHED = "finished"
    private const val UNREAD = "unread"

    // Parrot Cloud keys allow only letters, digits and '_', so the uuid's '-' become '_'.
    // shortcut: ids that differ only by '-' against '_' ("a-b", "a_b") share one key; real ids are
    // uuids (only '-') or Audiobookshelf `li_` ids (no '-'), so make the key a hash if a source mixes them.
    fun key(bookUuid: String): String = KEY_PREFIX + bookUuid.replace('-', '_')

    /**
     * A JSON string, as Parrot Cloud sends every setting value as JSON. It carries the book uuid
     * (server item ids such as Audiobookshelf's `li_...` hold '_', so the key cannot give it back);
     * a uuid with a quote or backslash is left out and read from the key.
     */
    fun encode(bookUuid: String, mark: BookFinishMark): String {
        val head = "${if (mark.finished) FINISHED else UNREAD}:${mark.atMillis}"
        val withId = if (bookUuid.any { it == '"' || it == '\\' || it.isISOControl() }) head else "$head:$bookUuid"
        return "\"$withId\""
    }

    /** The book uuid and its mark, or null for a key that is not a mark or a value it cannot read. */
    fun decode(key: String, value: String): Pair<String, BookFinishMark>? {
        if (!key.startsWith(KEY_PREFIX)) return null
        // Marks made before 2026-10-18 were stored without the JSON quotes.
        val parts = value.removeSurrounding("\"").split(':', limit = 3)
        val at = parts.getOrNull(1)?.toLongOrNull() ?: return null
        val finished = when (parts[0]) {
            FINISHED -> true
            UNREAD -> false
            else -> return null
        }
        // Older values hold no uuid: a key from before 2026-10-18 has the raw uuid, a newer one
        // has a standard uuid with '_' for '-'.
        val uuid = parts.getOrNull(2)?.takeIf { it.isNotEmpty() }
            ?: key.removePrefix(KEY_PREFIX).let { if (STANDARD_UUID_KEY.matches(it)) it.replace('_', '-') else it }
        return uuid to BookFinishMark(finished, at)
    }

    /** The latest of a book's marks (it can hold an old and a new key form); at the same time, finished wins. */
    fun latest(marks: Iterable<BookFinishMark>): BookFinishMark? =
        marks.maxWithOrNull(compareBy<BookFinishMark> { it.atMillis }.thenBy { it.finished })

    private val STANDARD_UUID_KEY = Regex("[0-9A-Fa-f]{8}(_[0-9A-Fa-f]{4}){3}_[0-9A-Fa-f]{12}")
}

/** Hand "Mark as finished" / "Mark as unread" for books. */
interface BookFinishMarksRepository {
    /** Marks the books now; returns each book's stored value before (null: none), for Undo. */
    suspend fun mark(bookUuids: Collection<String>, finished: Boolean): Map<String, String?>

    /** Puts back what [mark] returned. */
    suspend fun restore(previous: Map<String, String?>)

    /** The book's latest mark, null when it has none; follows every [mark] and synced change. */
    fun observe(bookUuid: String): Flow<BookFinishMark?>

    /** Every book's latest mark by book uuid; follows every [mark] and synced change. */
    fun observeAll(): Flow<Map<String, BookFinishMark>>
}
