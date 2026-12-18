package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.PreparedChapterId
import com.retro99.translations.StringRes
import resources.translations.reader_tts_prepared_dropbox_chapter_different_version
import resources.translations.reader_tts_prepared_dropbox_chapter_full
import resources.translations.reader_tts_prepared_dropbox_chapter_getting
import resources.translations.reader_tts_prepared_dropbox_chapter_in_dropbox
import resources.translations.reader_tts_prepared_dropbox_chapter_rejected
import resources.translations.reader_tts_prepared_dropbox_chapter_sending
import resources.translations.reader_tts_prepared_dropbox_chapter_sent
import resources.translations.reader_tts_prepared_dropbox_chapter_waits_wifi
import kotlinx.coroutines.async
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Run 5: every state of the plan's section 1, as the screens decide it. */
class DropboxAudioUiTest {
    private fun offer(
        available: Boolean = true,
        access: DropboxAccess = DropboxAccess.CanWrite,
        on: Boolean = false,
        dismissed: Boolean = false,
        prepared: Boolean = true,
    ) = dropboxShareOffer(available, access, on, dismissed, prepared)

    private val heart = DropboxVoiceFacts("Heart", chapters = 12, totalBytes = 184_000_000, remainingBytes = 184_000_000, installed = 0)

    // ---- place A ----

    @Test fun `connected with write and sharing off offers to turn it on`() =
        assertEquals(DropboxShareAction.TurnOn, offer()?.action)

    @Test fun `not connected offers to turn it on and the button opens the sign-in`() =
        assertEquals(DropboxShareAction.TurnOn, offer(access = DropboxAccess.NotConnected)?.action)

    @Test fun `a read-only token offers the write permission step`() =
        assertEquals(DropboxShareAction.AllowWrite, offer(access = DropboxAccess.NeedsWrite)?.action)

    @Test fun `sharing already on offers nothing`() = assertNull(offer(on = true))

    @Test fun `not now hides the offer`() = assertNull(offer(dismissed = true))

    @Test fun `Turn on switches sharing on and sends nothing further when the token can save`() {
        val calls = mutableListOf<Boolean>()
        assertNull(dropboxTurnOn(DropboxAccessInfo(DropboxAccess.CanWrite, "dbx")) { calls += it })
        assertEquals(listOf(true), calls)
    }

    @Test fun `Turn on leaves sharing off and asks for sign in when not connected`() {
        val calls = mutableListOf<Boolean>()
        val info = DropboxAccessInfo(DropboxAccess.NotConnected, null)
        assertEquals(info, dropboxTurnOn(info) { calls += it })
        assertEquals(emptyList(), calls)
    }

    @Test fun `Turn on leaves sharing off and asks for the extra permission when the token is read only`() {
        val calls = mutableListOf<Boolean>()
        val info = DropboxAccessInfo(DropboxAccess.NeedsWrite, "dbx")
        assertEquals(info, dropboxTurnOn(info) { calls += it })
        assertEquals(emptyList(), calls)
    }

    @Test fun `the book page asks Dropbox once when no offer is kept`() = kotlinx.coroutines.test.runTest {
        val asked = BookPageAsks()
        var listings = 0
        suspend fun page(unmetered: Boolean = true, access: DropboxAccess = DropboxAccess.CanWrite) = dropboxOfferForBookPage(
            "b", asked, { DropboxAccessInfo(access) }, { unmetered }, { null }, { listings++; "offer" }, { true },
        )
        assertNull(page(access = DropboxAccess.NotConnected))
        assertNull(page(unmetered = false))
        assertEquals("offer", page())
        assertNull(page(), "the second open does not ask again")
        assertEquals(1, listings)
    }

    @Test fun `a second open while the first is listing waits for it and gets its offer`() = kotlinx.coroutines.test.runTest {
        val asks = BookPageAsks()
        var stored: String? = null
        var listings = 0
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        suspend fun page() = dropboxOfferForBookPage(
            "b", asks, { DropboxAccessInfo(DropboxAccess.CanWrite) }, { true }, { stored },
            { listings++; gate.await(); "offer".also { stored = it } }, { true },
        )
        val first = async { page() }
        testScheduler.runCurrent()
        val second = async { page() }
        testScheduler.runCurrent()
        gate.complete(Unit)
        assertEquals("offer", first.await())
        assertEquals("offer", second.await(), "the second open must not get null while the first lists")
        assertEquals(1, listings)
    }

    @Test fun `a slow listing for one book does not delay another book`() = kotlinx.coroutines.test.runTest {
        val asks = BookPageAsks()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        suspend fun page(book: String) = dropboxOfferForBookPage(
            book, asks, { DropboxAccessInfo(DropboxAccess.CanWrite) }, { true }, { null },
            { if (book == "a") gate.await(); "offer-$book" }, { true },
        )
        val a = async { page("a") }
        testScheduler.runCurrent()
        val b = async { page("b") }
        testScheduler.runCurrent()
        assertTrue(b.isCompleted, "book B must not wait for book A's listing")
        assertEquals("offer-b", b.await())
        gate.complete(Unit)
        assertEquals("offer-a", a.await())
    }

    @Test fun `a listing that never ends is given up and asked again at the next open`() = kotlinx.coroutines.test.runTest {
        val asks = BookPageAsks()
        var calls = 0
        suspend fun page() = dropboxOfferForBookPage(
            "b", asks, { DropboxAccessInfo(DropboxAccess.CanWrite) }, { true }, { null },
            { calls++; if (calls == 1) kotlinx.coroutines.awaitCancellation() else "offer" }, { true },
        )
        val first = async { page() }
        testScheduler.advanceTimeBy(20_000)
        testScheduler.runCurrent()
        assertTrue(first.isCompleted, "the listing is given up after a timeout")
        assertNull(first.await())
        assertEquals("offer", page(), "an unanswered listing is asked again")
    }

    @Test fun `a listing that did not answer or threw is asked again on the next open`() = kotlinx.coroutines.test.runTest {
        val asks = BookPageAsks()
        var calls = 0
        suspend fun page() = dropboxOfferForBookPage(
            "b", asks, { DropboxAccessInfo(DropboxAccess.CanWrite) }, { true }, { null },
            { calls++; if (calls == 1) "unavailable" else if (calls == 2) error("offline") else "offer" },
            answered = { it != "unavailable" },
        )
        page()
        assertNull(page(), "a thrown listing does not crash the page")
        assertEquals("offer", page())
        assertEquals(3, calls)
        assertNull(page(), "an answered listing is not repeated this run")
        assertEquals(3, calls)
    }

    @Test fun `an access check that throws counts as not connected`() = kotlinx.coroutines.test.runTest {
        assertNull(dropboxOfferForBookPage<String>("b", BookPageAsks(), { error("token expired") }, { true }, { "kept" }, { "offer" }, { true }))
    }

    @Test fun `the book page uses the kept offer without asking Dropbox`() = kotlinx.coroutines.test.runTest {
        assertEquals("kept", dropboxOfferForBookPage("b", BookPageAsks(), { DropboxAccessInfo(DropboxAccess.CanWrite) }, { true }, { "kept" }, { error("no listing") }, { true }))
    }

    @Test fun `no prepared chapter offers nothing`() = assertNull(offer(prepared = false))

    @Test fun `a device without Dropbox offers nothing`() = assertNull(offer(available = false))

    @Test fun `a read-only token with sharing already on still asks for the write permission`() =
        assertEquals(DropboxShareAction.AllowWrite, offer(access = DropboxAccess.NeedsWrite, on = true)?.action)

    // ---- place B ----

    @Test fun `nothing in Dropbox shows no card`() = assertNull(dropboxBookCard(null))

    @Test fun `audio available shows the count and Download`() {
        val card = assertNotNull(dropboxBookCard(DropboxBookAudioInputs(chosen = heart)))
        assertEquals(heart, card.body)
        assertTrue(card.canDownload)
        assertFalse(card.allDone)
        assertNull(card.partial)
        assertNull(card.noSpace)
        assertFalse(card.offline)
    }

    @Test fun `another voice only says which voice and offers no Download`() {
        val card = assertNotNull(dropboxBookCard(DropboxBookAudioInputs(chosen = null, others = listOf(heart))))
        assertNull(card.body)
        assertEquals(listOf(heart), card.otherVoices)
        assertFalse(card.canDownload)
    }

    @Test fun `the chosen voice and another voice show both`() {
        val card = assertNotNull(dropboxBookCard(DropboxBookAudioInputs(chosen = heart, others = listOf(heart.copy(voiceLabel = "Nova")))))
        assertEquals(heart, card.body)
        assertEquals(1, card.otherVoices.size)
        assertTrue(card.canDownload)
    }

    @Test fun `some chapters differing says how many match this copy`() {
        val card = assertNotNull(dropboxBookCard(DropboxBookAudioInputs(chosen = heart.copy(chapters = 8), mismatched = 4)))
        assertEquals(8 to 12, card.partial)
    }

    @Test fun `every chapter differing shows no card`() =
        assertNull(dropboxBookCard(DropboxBookAudioInputs(chosen = null, mismatched = 12)))

    @Test fun `not enough room says what is needed and disables Download`() {
        val card = assertNotNull(dropboxBookCard(DropboxBookAudioInputs(chosen = heart, freeBytes = 90_000_000)))
        assertEquals(184_000_000L to 90_000_000L, card.noSpace)
        assertFalse(card.canDownload)
    }

    @Test fun `room counts only what is not on the device yet`() {
        val half = heart.copy(remainingBytes = 80_000_000, installed = 6)
        val card = assertNotNull(dropboxBookCard(DropboxBookAudioInputs(chosen = half, freeBytes = 90_000_000)))
        assertNull(card.noSpace)
        assertTrue(card.canDownload)
    }

    @Test fun `offline disables Download and says audio already downloaded plays`() {
        val card = assertNotNull(dropboxBookCard(DropboxBookAudioInputs(chosen = heart, online = false, fromCache = true)))
        assertTrue(card.offline)
        assertTrue(card.notChecked)
        assertFalse(card.canDownload)
    }

    @Test fun `a cached answer while online says it was not checked just now`() {
        val card = assertNotNull(dropboxBookCard(DropboxBookAudioInputs(chosen = heart, fromCache = true)))
        assertTrue(card.notChecked)
        assertFalse(card.offline)
    }

    @Test fun `a running download shows its chapter of all and no Download`() {
        val card = assertNotNull(dropboxBookCard(DropboxBookAudioInputs(chosen = heart.copy(installed = 2), fetching = 3 to 12)))
        assertEquals(3 to 12, card.progress)
        assertFalse(card.canDownload)
    }

    @Test fun `the sender with every chapter already here gets no card`() =
        assertNull(dropboxBookCard(DropboxBookAudioInputs(chosen = heart.copy(installed = 12, remainingBytes = 0))))

    @Test fun `a receiver missing chapters still gets the card`() {
        assertNotNull(dropboxBookCard(DropboxBookAudioInputs(chosen = heart.copy(installed = 11, remainingBytes = 1))))
    }

    @Test fun `the last chapter arriving keeps the card while the download runs`() {
        val card = assertNotNull(dropboxBookCard(DropboxBookAudioInputs(chosen = heart.copy(installed = 12, remainingBytes = 0), fetching = 12 to 12)))
        assertEquals(12 to 12, card.progress)
    }

    // ---- chapter rows ----

    private fun line(inputs: DropboxChapterInputs, bookStorageEnabled: Boolean = false) =
        preparedChapterCloudUi(PreparedChapterCloudInputs(dropbox = inputs), bookStorageEnabled)

    @Test fun `a chapter in Dropbox and not here says so with its size and a Download button`() {
        val ui = assertNotNull(line(DropboxChapterInputs(receive = PreparedChapterDownloadState.AvailableInCloud, offeredBytes = 16_000_000)))
        assertEquals(StringRes.reader_tts_prepared_dropbox_chapter_in_dropbox, ui.status)
        assertEquals(PreparedChapterAction.DOWNLOAD, ui.action)
    }

    @Test fun `a chapter being fetched says getting it from Dropbox`() =
        assertEquals(StringRes.reader_tts_prepared_dropbox_chapter_getting, line(DropboxChapterInputs(receive = PreparedChapterDownloadState.Downloading))?.status)

    @Test fun `a chapter prepared with another version of Parrot says so`() =
        assertEquals(StringRes.reader_tts_prepared_dropbox_chapter_different_version, line(DropboxChapterInputs(receive = PreparedChapterDownloadState.FailedDifferentVersion))?.status)

    @Test fun `a refused archive says it does not match the copy`() =
        assertEquals(StringRes.reader_tts_prepared_dropbox_chapter_rejected, line(DropboxChapterInputs(receive = PreparedChapterDownloadState.FailedArchiveRejected))?.status)

    @Test fun `sender rows say sending then in your Dropbox`() {
        assertEquals(StringRes.reader_tts_prepared_dropbox_chapter_sending, line(DropboxChapterInputs(send = DropboxSendLine.Sending))?.status)
        assertEquals(StringRes.reader_tts_prepared_dropbox_chapter_sent, line(DropboxChapterInputs(send = DropboxSendLine.Sent))?.status)
    }

    @Test fun `a chapter waiting for an unmetered network says it waits for Wi-Fi`() =
        assertEquals(StringRes.reader_tts_prepared_dropbox_chapter_waits_wifi, line(DropboxChapterInputs(send = DropboxSendLine.WaitsForWifi))?.status)

    @Test fun `a full Dropbox is the user's problem and is in the error colour`() {
        val ui = assertNotNull(line(DropboxChapterInputs(send = DropboxSendLine.Full)))
        assertEquals(StringRes.reader_tts_prepared_dropbox_chapter_full, ui.status)
        assertTrue(ui.isError)
    }

    @Test fun `a downloaded chapter with nothing to send says nothing`() =
        assertNull(line(DropboxChapterInputs(receive = PreparedChapterDownloadState.Installed)))

    @Test fun `Dropbox lines show whatever Parrot Cloud holds audio or not`() {
        val inputs = DropboxChapterInputs(send = DropboxSendLine.Sent)
        assertEquals(StringRes.reader_tts_prepared_dropbox_chapter_sent, line(inputs, bookStorageEnabled = true)?.status)
        assertEquals(StringRes.reader_tts_prepared_dropbox_chapter_sent, line(inputs, bookStorageEnabled = false)?.status)
    }

    @Test fun `no Dropbox facts leaves the Parrot Cloud line alone`() =
        assertNull(preparedChapterCloudUi(PreparedChapterCloudInputs(), bookStorageEnabled = false))

    @Test fun `a cached offer gives no card while Dropbox is not connected`() {
        val cached = com.retro99.reader.ui.tts.DropboxBookOffer(com.retro99.reader.ui.tts.DropboxPreparedOffer.None, fromCache = true)
        assertNull(dropboxOfferWhenConnected(DropboxAccess.NotConnected, cached))
    }

    @Test fun `a cached offer is kept when Dropbox is connected or read only`() {
        val cached = com.retro99.reader.ui.tts.DropboxBookOffer(com.retro99.reader.ui.tts.DropboxPreparedOffer.None, fromCache = true)
        assertEquals(cached, dropboxOfferWhenConnected(DropboxAccess.CanWrite, cached))
        assertEquals(cached, dropboxOfferWhenConnected(DropboxAccess.NeedsWrite, cached))
    }

    @Test fun `the A offer still shows when not connected`() {
        assertEquals(DropboxShareAction.TurnOn, offer(access = DropboxAccess.NotConnected)?.action)
    }

    // ---- review round 4 ----

    @Test fun `the book page asks for the kept offer only while Dropbox is connected`() = kotlinx.coroutines.test.runTest {
        var loaded = false
        val load: suspend () -> String? = { loaded = true; "offer" }
        assertNull(dropboxCachedOfferIfConnected({ DropboxAccessInfo(DropboxAccess.NotConnected) }, load))
        assertFalse(loaded)
        assertEquals("offer", dropboxCachedOfferIfConnected({ DropboxAccessInfo(DropboxAccess.CanWrite) }, load))
    }

    @Test fun `a disconnected Dropbox shows no send line on a chapter row`() {
        val inputs = dropboxChapterInputsFor(DropboxAccess.NotConnected, DropboxSendLine.Sent, PreparedChapterDownloadState.Installed, 5L)
        assertNull(inputs.send)
        assertEquals(DropboxSendLine.Sending, dropboxChapterInputsFor(DropboxAccess.CanWrite, DropboxSendLine.Sending, PreparedChapterDownloadState.NotInCloud, 0L).send)
    }

    @Test fun `chapters received from Dropbox or Parrot Cloud do not count as prepared here`() {
        val mine = PreparedChapterId("book", null, "a.xhtml")
        val fromDropbox = PreparedChapterId("book", null, "b.xhtml")
        val fromCloud = PreparedChapterId("book", null, "c.xhtml")
        val other = PreparedChapterId("other", null, "a.xhtml")
        val received = setOf(fromDropbox, fromCloud)
        assertTrue(hasChapterPreparedHere(listOf(mine, fromDropbox), "book") { it in received })
        assertFalse(hasChapterPreparedHere(listOf(fromDropbox, fromCloud, other), "book") { it in received })
    }

    /** QA-BUG-0340: the per-book locks and the asked set stay bounded. */
    @Test
    fun `book page asks forget the oldest books beyond the limit`() {
        val asks = BookPageAsks(maxBooks = 3)
        for (i in 1..10) { asks.lockOf("b$i"); asks.markAsked("b$i") }
        assertEquals(3, asks.booksRemembered())
        assertFalse(asks.wasAsked("b1"))
        assertTrue(asks.wasAsked("b10"))
    }

    @Test
    fun `book page asks never forget a lock that is held`() = kotlinx.coroutines.test.runTest {
        val asks = BookPageAsks(maxBooks = 2)
        val held = asks.lockOf("b1")
        held.lock()
        for (i in 2..6) asks.lockOf("b$i")
        assertTrue(asks.lockOf("b1") === held)
        held.unlock()
    }

    /** QA-BUG-0361: between getting a book's lock and taking it, other books' releases must not forget it. */
    @Test
    fun `book page asks keep a lock that is pinned but not yet taken`() {
        val asks = BookPageAsks(maxBooks = 2)
        val pinned = asks.pin("b0")
        for (i in 1..6) { asks.lockOf("b$i"); asks.released() }
        assertTrue(asks.lockOf("b0") === pinned)
        asks.unpin("b0")
        for (i in 7..9) asks.lockOf("b$i")
        asks.released()
        assertTrue(asks.lockOf("b0") !== pinned)
    }

    @Test
    fun `book page asks return to the limit once their locks are released`() = kotlinx.coroutines.test.runTest {
        val asks = BookPageAsks(maxBooks = 2)
        val held = (1..5).map { asks.lockOf("b$it").also { lock -> lock.lock() } }
        assertEquals(5, asks.booksRemembered())
        held.forEach { it.unlock() }
        asks.released()
        assertEquals(2, asks.booksRemembered())
    }

    @Test
    fun `book page locks forget the least recently used book first`() {
        val asks = BookPageAsks(maxBooks = 2)
        asks.lockOf("b1"); val b2 = asks.lockOf("b2")
        asks.lockOf("b1") // b1 used again: b2 is now the oldest
        asks.lockOf("b3")
        assertTrue(asks.lockOf("b2") !== b2)
    }

    @Test
    fun `book page asked marks forget the least recently used book first`() {
        val asks = BookPageAsks(maxBooks = 2)
        asks.markAsked("b1"); asks.markAsked("b2")
        assertTrue(asks.wasAsked("b1")) // b1 used again: b2 is now the oldest
        asks.markAsked("b3")
        assertTrue(asks.wasAsked("b1"))
        assertFalse(asks.wasAsked("b2"))
    }
}
