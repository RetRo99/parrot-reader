package com.retro99.reader.ui.navigator

import com.retro99.base.nowMillis
import kotlin.random.Random
import com.retro99.reader.ui.tts.TtsSentence
import kotlinx.serialization.Serializable

/**
 * The sentence read aloud last reached in a book (RA-12): its chapter and its element. It is
 * kept in the user's preferences, beside the reading position, so no database change is needed.
 */
@Serializable
data class ReadAloudSentencePlace(
    val href: String,
    /** Null when the sentence ids are not the page's (a media-overlay book): the chapter alone. */
    val elementId: String?,
    /** Saved after the reader closed (RA-11): the next reopen goes to it, once. */
    val closed: Boolean = false,
    /** When it was saved, epoch milliseconds: newer reading on another device wins over it. */
    val savedAtMs: Long = 0L,
    /** The run of the app that saved it ([ReadAloudProcess.sessionId]); null for a place saved before this field. */
    val sessionId: String? = null,
)

/** How often the place is written while reading; pauses, stops and chapter changes write at once. */
internal const val READ_ALOUD_PLACE_WRITE_INTERVAL_MS = 10_000L

/**
 * Keeps the place as sentences start and writes it at most once every
 * [READ_ALOUD_PLACE_WRITE_INTERVAL_MS], at once for a new chapter, and on [flush] (pause, stop,
 * close). The store is the encrypted preferences file that also holds the sign-in.
 */
internal class SentencePlaceSaver(
    private val save: (ReadAloudSentencePlace) -> Unit,
    private val now: () -> Long = ::nowMillis,
    private val sessionId: String = ReadAloudProcess.sessionId,
) {
    private var pending: ReadAloudSentencePlace? = null
    private var written: ReadAloudSentencePlace? = null
    private var stopped = false

    fun onSentenceStarted(href: String?, sentence: TtsSentence?, closed: Boolean = false) {
        if (stopped || href == null) return
        val id = sentence?.elementId ?: return
        val place = ReadAloudSentencePlace(href, id, closed, now(), sessionId)
        if (place.sameSpot(pending ?: written)) return
        pending = place
        val last = written
        if (last == null || last.href != href || place.savedAtMs - last.savedAtMs >= READ_ALOUD_PLACE_WRITE_INTERVAL_MS) {
            flush()
        }
    }

    /** Writes the place not yet written, if any. */
    fun flush() {
        val place = pending ?: return
        pending = null
        if (stopped) return
        written = place
        save(place)
    }

    /** A reader rejoined this voice. A future fresh open must not land on this old closed place. */
    fun consumeClosedPlace() {
        val place = pending ?: written ?: return
        if (place.closed) {
            pending = place.copy(closed = false)
            flush()
        }
    }

    /** A chapter's start, the chapter alone (a pause at the end of the one before; a failed read). */
    fun saveChapterStart(href: String, closed: Boolean = false) {
        pending = null
        if (stopped) return
        written = ReadAloudSentencePlace(href, null, closed, now(), sessionId).also(save)
    }

    /** The book was deleted or its account signed out: nothing more is written. */
    fun stop() {
        stopped = true
        pending = null
    }

    private fun ReadAloudSentencePlace.sameSpot(other: ReadAloudSentencePlace?): Boolean =
        other != null && href == other.href && elementId == other.elementId && closed == other.closed
}

/**
 * Where a fresh Listen starts after a reopen or process death: the saved sentence only when it
 * is in the chapter on screen and on the page shown or ahead of it, else null (the first sentence
 * on the page decides; RA-9).
 */
internal suspend fun resumeIndexFromPlace(
    place: ReadAloudSentencePlace?,
    chapterHref: String?,
    sentences: List<TtsSentence>,
    /** The first sentence on the page shown; null when it cannot be told. */
    firstVisibleElementId: suspend () -> String? = { null },
    /** The place was saved by an earlier run of the app (a kill or restart), not by this one. */
    fromEarlierProcess: Boolean = false,
    isOnPage: suspend (elementId: String) -> Boolean,
): Int? {
    val elementId = place?.elementId ?: return null
    if (place.href != chapterHref) return null
    val index = sentences.indexOfFirst { sentence -> sentence.elementId == elementId }.takeIf { it >= 0 } ?: return null
    if (isOnPage(elementId)) return index
    // QA-BUG-0197: after a kill the reader reopens on a page *before* the kept sentence (its reading position lagged the
    // voice). Only a place saved by an earlier run counts; in a live session a page the reader chose wins (RA-9).
    val firstVisibleIndex = firstVisibleElementId()?.let { id -> sentences.indexOfFirst { it.elementId == id } }
    return index.takeIf { fromEarlierProcess && firstVisibleIndex != null && firstVisibleIndex in 0 until index }
}

/**
 * The place a reopen goes to: one saved after the reader closed, unless the book was read on
 * another device after it was saved.
 */
internal fun closedPlaceToLand(place: ReadAloudSentencePlace?, otherDeviceReadAtMs: Long?): ReadAloudSentencePlace? =
    place?.takeIf { it.closed && (otherDeviceReadAtMs == null || otherDeviceReadAtMs <= it.savedAtMs) }

/**
 * A sentence's number in its chapter as the reader counts them: a sentence longer than the
 * chunker's limit is read in pieces that share its page id, and they share its number (RA-31).
 */
internal fun pageSentenceNumber(sentences: List<TtsSentence>, index: Int): Int {
    if (index !in sentences.indices) return index + 1
    return pageSentenceCount(sentences.subList(0, index + 1))
}

/** How many page sentences [sentences] holds: a piece with its predecessor's id is not a new one. */
internal fun pageSentenceCount(sentences: List<TtsSentence>): Int =
    sentences.indices.count { i -> i == 0 || sentences[i].elementId == null || sentences[i].elementId != sentences[i - 1].elementId }

/** This run of the app: a random id, so a place can tell whether this run or an earlier one saved it. */
internal object ReadAloudProcess {
    val sessionId: String = Random.nextLong().toString(16)
}

/** Whether this place was saved by another run of the app (an earlier one, or another device): the session id differs. */
internal fun ReadAloudSentencePlace?.isFromEarlierProcess(): Boolean =
    this != null && sessionId != ReadAloudProcess.sessionId
