package com.retro99.home.ui.navigation

import com.retro99.books.domain.model.BookType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-0860, QA-BUG-0901: Home's Listen is one request with an id and four states; nothing in it runs on a clock. */
class ListenRequestsTest {
    private fun reader(book: String) = HomeDestination.Reader(serverId = "s", bookUuid = book, bookType = BookType.EBOOK, listenMode = true)

    @Test
    fun `a Listen starts loading with an id`() {
        val requests = ListenRequests()
        val first = requests.begin(reader("b1"))!!
        assertEquals(ListenPhase.Loading, first.phase)
        assertEquals(first, requests.current.value)
    }

    @Test
    fun `a second tap on the same book while it goes is no new request`() {
        val requests = ListenRequests()
        val first = requests.begin(reader("b1"))!!
        assertNull(requests.begin(reader("b1")))
        assertEquals(first, requests.current.value)
        requests.started(first.id)
        assertNull(requests.begin(reader("b1")))
    }

    @Test
    fun `a Listen on another book cancels the one before and the old one answers nothing`() {
        val requests = ListenRequests()
        val first = requests.begin(reader("b1"))!!
        val second = requests.begin(reader("b2"))!!
        assertNotEquals(first.id, second.id)
        assertEquals(second, requests.current.value)
        assertFalse(requests.started(first.id))
        assertNull(requests.failed(first.id))
        assertTrue(requests.started(second.id))
    }

    @Test
    fun `only the exact request owner covers another playback of the same book`() {
        val requests = ListenRequests()
        val request = requests.begin(reader("b1"))!!
        assertFalse(requests.claimPlayback("b2", owner = request.id))
        assertTrue(requests.claimPlayback("b1", owner = request.id))
        assertFalse(requests.claimPlayback("b1"))
    }

    @Test
    fun `no request covers nothing`() {
        assertFalse(ListenRequests().claimPlayback("b1"))
    }

    @Test
    fun `a cancelled request covers nothing`() {
        val requests = ListenRequests()
        val request = requests.begin(reader("b1"))!!
        assertEquals(request.id, requests.cancel()?.id)
        assertEquals(ListenPhase.Cancelled, requests.current.value?.phase)
        assertFalse(requests.claimPlayback("b1"))
        assertFalse(requests.started(request.id))
    }

    @Test
    fun `a failed request cancels nothing and owns no playback when its hidden reader never had a voice`() {
        val requests = ListenRequests()
        val request = requests.begin(reader("b1"))!!
        assertEquals(request.id, requests.failed(request.id)?.id)
        assertEquals(ListenPhase.Failed, requests.current.value?.phase)
        // round 6, item 1: the voice that the visible reader of the failed start plays is not the hidden reader's (that reader is
        // open already, so no second one opens for it), and a Play of the user is not either
        assertFalse(requests.claimPlayback("b1"))
        assertNull(requests.cancel())
    }

    @Test
    fun `once the voice is on its way a cancel does not take it back`() {
        val requests = ListenRequests()
        val request = requests.begin(reader("b1"))!!
        requests.started(request.id)
        assertNull(requests.cancel())
        assertEquals(ListenPhase.Started, requests.current.value?.phase)
        assertTrue(requests.claimPlayback("b1", owner = request.id))
    }

    @Test
    fun `a finished Listen of a book does not stop the next Listen of the same book`() {
        val requests = ListenRequests()
        val first = requests.begin(reader("b1"))!!
        requests.started(first.id)
        assertTrue(requests.claimPlayback("b1", owner = first.id))
        assertTrue(requests.done(first.id))
        val again = requests.begin(reader("b1"))!!
        assertNotEquals(first.id, again.id)
        assertTrue(requests.claimPlayback("b1", owner = again.id))
    }

    @Test
    fun `only a loading or started request shows the hidden reader`() {
        val requests = ListenRequests()
        val request = requests.begin(reader("b1"))!!
        assertTrue(requests.current.value!!.isActive)
        requests.started(request.id)
        assertTrue(requests.current.value!!.isActive)
        requests.done(request.id)
        assertFalse(requests.current.value!!.isActive)
    }

    @Test
    fun `a request that is only checking the book can be cancelled and has no hidden reader`() {
        val requests = ListenRequests()
        val first = requests.begin(reader("b1"), checking = true)!!
        assertEquals(ListenPhase.Checking, first.phase)
        assertTrue(first.isActive)
        assertTrue(first.isLoading)
        assertFalse(first.hasReader)
        assertFalse(requests.started(first.id))
        assertEquals(ListenPhase.Cancelled, requests.cancel()!!.phase)
        assertFalse(requests.checked(first.id))
    }

    @Test
    fun `a passed check makes the request load with a hidden reader`() {
        val requests = ListenRequests()
        val first = requests.begin(reader("b1"), checking = true)!!
        assertTrue(requests.checked(first.id))
        assertEquals(ListenPhase.Loading, requests.current.value!!.phase)
        assertTrue(requests.current.value!!.hasReader)
        assertFalse(requests.checked(first.id))
    }

    @Test
    fun `a failure after the mini-player showed the book is no trouble`() {
        val requests = ListenRequests()
        val first = requests.begin(reader("b1"))!!
        requests.started(first.id)
        requests.playbackShown(first.id)
        assertNull(requests.failed(first.id))
        assertEquals(ListenPhase.Started, requests.current.value!!.phase)
    }

    @Test
    fun `a failure of a started voice that the mini-player has not shown yet is trouble`() {
        val requests = ListenRequests()
        val first = requests.begin(reader("b1"))!!
        requests.started(first.id)
        assertEquals(ListenPhase.Failed, requests.failed(first.id)!!.phase)
    }

    @Test
    fun `a request that ended answers no failure`() {
        val requests = ListenRequests()
        val first = requests.begin(reader("b1"))!!
        requests.started(first.id)
        requests.done(first.id)
        assertNull(requests.failed(first.id))
    }

    @Test
    fun `a failure after the playback was seen while the request still loaded is no trouble`() {
        val requests = ListenRequests()
        val first = requests.begin(reader("b1"))!!
        assertTrue(requests.claimPlayback("b1", owner = first.id))
        assertNull(requests.failed(first.id))
        assertEquals(ListenPhase.Loading, requests.current.value!!.phase)
    }

    // Round 7: the claim of an ebook's device voice belongs to the voice the hidden reader asked for, told by its owner (the request id).
    private fun deviceVoiceReader(book: String) = reader(book).copy(listenWithDeviceVoice = true)

    @Test
    fun `a playback with another owner than the request is nobody's claim and its own voice is claimed again and again`() {
        val requests = ListenRequests()
        val request = requests.begin(deviceVoiceReader("b1"))!!
        requests.started(request.id)
        assertFalse(requests.claimPlayback("b1", owner = null))
        assertFalse(requests.claimPlayback("b1", owner = request.id + 1))
        assertTrue(requests.claimPlayback("b1", owner = request.id))
        assertTrue(requests.claimPlayback("b1", owner = request.id), "the voice restarted: still the request's")
    }

    @Test
    fun `a finished request claims only the voice it asked for`() {
        val requests = ListenRequests()
        val request = requests.begin(deviceVoiceReader("b1"))!!
        requests.started(request.id)
        requests.done(request.id)
        assertFalse(requests.claimPlayback("b1", owner = null))
        assertTrue(requests.claimPlayback("b1", owner = request.id))
    }

    @Test
    fun `a request that never had a voice claims nothing`() {
        val failed = ListenRequests()
        failed.failed(failed.begin(deviceVoiceReader("b1"))!!.id)
        assertFalse(failed.claimPlayback("b1", owner = null))
        val cancelled = ListenRequests()
        cancelled.begin(deviceVoiceReader("b1"))
        cancelled.cancel()
        assertFalse(cancelled.claimPlayback("b1", owner = null))
    }

    @Test
    fun `a playback of another book is nobody's claim whatever its owner`() {
        val requests = ListenRequests()
        val request = requests.begin(deviceVoiceReader("b1"))!!
        assertFalse(requests.claimPlayback("b2", owner = request.id))
    }

    @Test
    fun `a start signal after a cancel is told for the same request only`() {
        val requests = ListenRequests()
        val request = requests.begin(reader("b1"))!!
        requests.cancel()
        assertTrue(requests.startedAfterCancel(request.id))
        assertFalse(requests.startedAfterCancel(request.id + 1))
    }
}
