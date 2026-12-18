package com.retro99.saved.domain.readwise

import kotlinx.coroutines.CancellationException
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.SavedItemsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** The send in progress or the last one's result; one send at a time, for all entries. */
sealed interface ReadwiseSend {
    data object Idle : ReadwiseSend
    data class Sending(val done: Int, val total: Int) : ReadwiseSend
    data class Sent(val count: Int) : ReadwiseSend
    /** Everything in the scope was already in Readwise. */
    data class NothingNew(val total: Int) : ReadwiseSend
    data class Failed(val sent: Int, val total: Int, val reason: Reason) : ReadwiseSend {
        val notSent: Int get() = total - sent
    }

    enum class Reason { Offline, Unavailable, Expired }
}

/**
 * Connects, sends and disconnects. A send runs in this singleton's scope, so closing the sheet
 * doesn't stop it. Each batch is marked sent only after Readwise answered 200 for it.
 */
@Single
class ReadwiseService(
    @Provided private val api: ReadwiseApi,
    @Provided private val store: ReadwiseStore,
    @Provided private val repository: SavedItemsRepository,
) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val local: StateFlow<ReadwiseLocal> = store.local.stateIn(scope, SharingStarted.Eagerly, ReadwiseLocal())

    private val sendState = MutableStateFlow<ReadwiseSend>(ReadwiseSend.Idle)
    val send: StateFlow<ReadwiseSend> = sendState.asStateFlow()

    /** Every book's items, for "Send now" and auto-send; titles are the items' snapshots. */
    val allBooks: Flow<List<SavedItemsExport.BookNotes>> = repository.observeAll().map { items ->
        items.groupBy { item -> item.book.key }.map { (_, bookItems) ->
            SavedItemsExport.BookNotes(
                title = bookItems.firstNotNullOfOrNull { item -> item.book.title }.orEmpty(),
                author = bookItems.firstNotNullOfOrNull { item -> item.book.author },
                items = bookItems.sortedWith(SavedItemsExport.BOOK_ORDER),
            )
        }
    }

    /** Checks the token with Readwise and saves it on 204. */
    suspend fun connect(token: String): ReadwiseResult {
        val trimmed = token.trim()
        val result = when (val answer = api.checkToken(trimmed)) {
            is ReadwiseResult.RetryAfter -> ReadwiseResult.Unavailable
            else -> answer
        }
        if (result == ReadwiseResult.Ok) {
            try {
                store.saveToken(trimmed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) { // a refused sealed write on the web is a JS error, a Throwable and not an Exception
                return ReadwiseResult.Unavailable
            }
            sendState.value = ReadwiseSend.Idle
        }
        return result
    }

    fun disconnect() {
        scope.launch { store.forget() }
        sendState.value = ReadwiseSend.Idle
    }

    fun acceptNotice() {
        scope.launch { store.acceptNotice() }
    }

    /** Sends [books]' new highlights; null sends every book's. Does nothing while a send runs. */
    fun send(books: List<SavedItemsExport.BookNotes>?) {
        if (sendState.value is ReadwiseSend.Sending) return
        sendState.value = ReadwiseSend.Sending(0, 0)
        scope.launch { sendNow(books ?: allBooks.first()) }
    }

    internal suspend fun sendNow(books: List<SavedItemsExport.BookNotes>) {
        val local = store.local.first()
        val token = store.token()
        if (token == null || local.expired) {
            sendState.value = ReadwiseSend.Idle
            return
        }
        val all = Readwise.highlights(books)
        val pending = all.filter { highlight -> highlight.id !in local.sent }
        if (pending.isEmpty()) {
            sendState.value = ReadwiseSend.NothingNew(all.size)
            return
        }
        var sent = 0
        sendState.value = ReadwiseSend.Sending(0, pending.size)
        for (batch in pending.chunked(Readwise.BATCH_SIZE)) {
            var result = api.send(token, batch)
            var waits = 0
            // 429 is not an error to the reader: wait as asked and send the same batch again.
            while (result is ReadwiseResult.RetryAfter && waits++ < MAX_RATE_LIMIT_WAITS) {
                delay(result.seconds.coerceIn(1, MAX_RETRY_AFTER_SECONDS).seconds)
                result = api.send(token, batch)
            }
            if (result != ReadwiseResult.Ok) {
                if (result == ReadwiseResult.Unauthorized) store.setExpired()
                finish(sent)
                sendState.value = ReadwiseSend.Failed(
                    sent = sent,
                    total = pending.size,
                    reason = when (result) {
                        ReadwiseResult.Unauthorized -> ReadwiseSend.Reason.Expired
                        ReadwiseResult.Offline -> ReadwiseSend.Reason.Offline
                        else -> ReadwiseSend.Reason.Unavailable
                    },
                )
                return
            }
            store.markSent(batch, Clock.System.now())
            sent += batch.size
            sendState.value = ReadwiseSend.Sending(sent, pending.size)
        }
        finish(sent)
        sendState.value = ReadwiseSend.Sent(sent)
    }

    private suspend fun finish(sent: Int) {
        if (sent > 0) store.setLastSent(Clock.System.now(), sent)
    }

    companion object {
        /** Highlights in [books] not yet sent from this profile. */
        fun pending(books: List<SavedItemsExport.BookNotes>, local: ReadwiseLocal): List<ReadwiseHighlight> =
            Readwise.highlights(books).filter { highlight -> highlight.id !in local.sent }

        private const val MAX_RATE_LIMIT_WAITS = 10
        private const val MAX_RETRY_AFTER_SECONDS = 300L
    }
}
