package com.retro99.saved.domain.readwise

import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.SavedItemsRepository
import com.retro99.saved.domain.item
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ReadwiseServiceTest {

    private class FakeApi(var answers: MutableList<ReadwiseResult> = mutableListOf()) : ReadwiseApi {
        val sent = mutableListOf<List<ReadwiseHighlight>>()
        val tokens = mutableListOf<String>()
        override suspend fun checkToken(token: String): ReadwiseResult {
            tokens += token
            return answers.removeFirstOrNull() ?: ReadwiseResult.Ok
        }
        override suspend fun send(token: String, highlights: List<ReadwiseHighlight>): ReadwiseResult {
            tokens += token
            val answer = answers.removeFirstOrNull() ?: ReadwiseResult.Ok
            if (answer == ReadwiseResult.Ok) sent += highlights
            return answer
        }
    }

    private class FakeStore : ReadwiseStore {
        var savedToken: String? = null
        val state = MutableStateFlow(ReadwiseLocal())
        override val local: Flow<ReadwiseLocal> = state
        override suspend fun token() = savedToken
        override suspend fun saveToken(token: String) {
            savedToken = token
            state.value = state.value.copy(connected = true, expired = false)
        }
        override suspend fun forget() {
            savedToken = null
            state.value = state.value.copy(connected = false, expired = false)
        }
        override suspend fun setExpired() { state.value = state.value.copy(expired = true) }
        override suspend fun acceptNotice() { state.value = state.value.copy(noticeAccepted = true) }
        override suspend fun markSent(highlights: List<ReadwiseHighlight>, at: Instant) {
            state.value = state.value.copy(sent = state.value.sent + highlights.associate { it.id to it.bookKey })
        }
        override suspend fun setLastSent(at: Instant, count: Int) {
            state.value = state.value.copy(lastSentAt = at, lastSentCount = count)
        }
    }

    private val repository = object : SavedItemsRepository {
        override fun observeForBook(bookKeys: Set<String>, bookUuids: Set<String>) = flowOf(emptyList<SavedItem>())
        override fun observeAll() = flowOf(emptyList<SavedItem>())
        override suspend fun get(id: String): SavedItem? = null
        override suspend fun save(items: List<SavedItem>) = Unit
        override suspend fun delete(id: String): SavedItem? = null
        override suspend fun addTag(itemId: String, tag: String) = Unit
        override suspend fun removeTag(itemId: String, tag: String) = Unit
        override suspend fun getSnippetPending(bookUuid: String) = emptyList<SavedItem>()
        override fun observePendingSyncCount() = flowOf(0L)
    }

    private fun book(count: Int) = SavedItemsExport.BookNotes(
        title = "The Lantern Ferry",
        author = "A. Writer",
        items = (1..count).map { n -> item("h$n", note = if (n == 1) "  a note  " else null) },
    )

    @Test
    fun mapsHighlightsWithOrderAndCaps() {
        val long = "x".repeat(9000)
        val books = listOf(
            SavedItemsExport.BookNotes(
                title = "T".repeat(600),
                author = "",
                items = listOf(
                    item("b1", type = SavedItemType.Bookmark),
                    item("h1", quote = long, note = "n".repeat(9000)),
                    item("w1", type = SavedItemType.Word),
                    item("h2", quote = null),
                    item("h3"),
                ),
            ),
        )
        val mapped = Readwise.highlights(books)
        assertEquals(listOf("h1", "h3"), mapped.map { it.id })
        assertEquals(listOf(1, 2), mapped.map { it.location })
        assertEquals(Readwise.MAX_TEXT, mapped[0].text.length)
        assertEquals(Readwise.MAX_NOTE, mapped[0].note!!.length)
        assertEquals(Readwise.MAX_TITLE, mapped[0].title.length)
        assertNull(mapped[0].author)
        assertEquals("library:book-a", mapped[0].bookKey)
    }

    private class JsLikeError : Throwable("Secure storage is unavailable")

    /** A refused sealed write (web: no secure storage) must read as a failed connect, never escape connect. */
    @Test
    fun aTokenThatCannotBeSavedSecurelyIsAFailedConnectNotACrash() = runTest {
        val store = object : ReadwiseStore by FakeStore() {
            override suspend fun saveToken(token: String) = throw JsLikeError()
        }
        val result = ReadwiseService(FakeApi(), store, repository).connect("tok")
        assertEquals(ReadwiseResult.Unavailable, result)
    }

    @Test
    fun capNeverSplitsASurrogatePair() {
        with(Readwise) {
            val text = "a".repeat(9) + "😀"
            assertEquals("a".repeat(9), text.cap(10))
        }
    }

    @Test
    fun sendsInBatchesOfAHundredAndMarksEachAfter200() = runTest {
        val api = FakeApi()
        val store = FakeStore().apply { saveToken("tok") }
        val service = ReadwiseService(api, store, repository)
        service.sendNow(listOf(book(250)))
        assertEquals(listOf(100, 100, 50), api.sent.map { it.size })
        assertEquals(250, store.state.value.sent.size)
        assertEquals(ReadwiseSend.Sent(250), service.send.value)
        assertEquals(250, store.state.value.lastSentCount)
        assertEquals("a note", api.sent[0][0].note)
    }

    @Test
    fun sendsNothingTwice() = runTest {
        val api = FakeApi()
        val store = FakeStore().apply { saveToken("tok") }
        val service = ReadwiseService(api, store, repository)
        service.sendNow(listOf(book(3)))
        service.sendNow(listOf(book(5)))
        assertEquals(listOf(listOf("h1", "h2", "h3"), listOf("h4", "h5")), api.sent.map { batch -> batch.map { it.id } })
        service.sendNow(listOf(book(5)))
        assertEquals(2, api.sent.size)
        assertEquals(ReadwiseSend.NothingNew(5), service.send.value)
    }

    @Test
    fun keepsSentBatchesWhenALaterOneFails() = runTest {
        val api = FakeApi(mutableListOf(ReadwiseResult.Ok, ReadwiseResult.Unavailable))
        val store = FakeStore().apply { saveToken("tok") }
        val service = ReadwiseService(api, store, repository)
        service.sendNow(listOf(book(150)))
        assertEquals(ReadwiseSend.Failed(100, 150, ReadwiseSend.Reason.Unavailable), service.send.value)
        assertEquals(100, store.state.value.sent.size)
        // Retry sends only the 50 not yet sent.
        service.sendNow(listOf(book(150)))
        assertEquals(50, api.sent.last().size)
    }

    @Test
    fun waitsOutRateLimitAndGoesOn() = runTest {
        val api = FakeApi(mutableListOf(ReadwiseResult.RetryAfter(30), ReadwiseResult.Ok))
        val store = FakeStore().apply { saveToken("tok") }
        val service = ReadwiseService(api, store, repository)
        service.sendNow(listOf(book(2)))
        assertEquals(ReadwiseSend.Sent(2), service.send.value)
    }

    @Test
    fun unauthorizedOnSendMarksTokenExpiredAndStops() = runTest {
        val api = FakeApi(mutableListOf(ReadwiseResult.Unauthorized))
        val store = FakeStore().apply { saveToken("tok") }
        val service = ReadwiseService(api, store, repository)
        service.sendNow(listOf(book(2)))
        assertTrue(store.state.value.expired)
        assertEquals(ReadwiseSend.Failed(0, 2, ReadwiseSend.Reason.Expired), service.send.value)
        // Expired: nothing more goes until the reader connects again.
        service.sendNow(listOf(book(2)))
        assertEquals(1, api.tokens.size)
        assertEquals(ReadwiseResult.Ok, service.connect("  new  "))
        assertFalse(store.state.value.expired)
        assertEquals("new", store.savedToken)
    }

    @Test
    fun wrongTokenIsNotSaved() = runTest {
        val store = FakeStore()
        val service = ReadwiseService(FakeApi(mutableListOf(ReadwiseResult.Unauthorized)), store, repository)
        assertEquals(ReadwiseResult.Unauthorized, service.connect("bad"))
        assertNull(store.savedToken)
    }
}
