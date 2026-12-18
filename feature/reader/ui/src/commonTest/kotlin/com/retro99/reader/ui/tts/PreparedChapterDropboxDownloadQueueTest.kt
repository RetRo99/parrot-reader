package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.reader.ui.reader.PreparedChapterDownloadState
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Run 4 of prepared audio through Dropbox: the receiver. The sender is the real [PreparedChapterDropboxQueue] on one
 * device's store; the receiver is another device's store (its own book id), both talking to one fake Dropbox.
 */
class PreparedChapterDropboxDownloadQueueTest {
    private val root = createTestDirectory("dropbox-receive")
    private val archive = TtsPreparedChapterArchive()
    private val settings = PreparedVoiceSettings("af_heart", "v1", 1f, 1f)
    private val sound = (root / "sound.m4a").apply { writeBytes(ByteArray(900) { 5 }) }
    private val bookKey = DropboxPreparedLayout.bookKey("ab".repeat(32))
    private val dropbox = FakeDropbox()

    // The sender device.
    private val senderStore = testPreparedStore((root / "sender").apply { mkdirs() })
    private val outbox = (root / "outbox").apply { mkdirs() }

    // The receiver device.
    private var receiverStore = testPreparedStore((root / "receiver").apply { mkdirs() })
    private val inbox = (root / "inbox").apply { mkdirs() }
    private val stateDir = (root / "state").apply { mkdirs() }
    private var free = Long.MAX_VALUE
    private var keySalt = ""
    private var receiverTexts: (String) -> List<String>? = { href -> listOf("Hello from $href.") }
    private var receiverTextHash: (String) -> String = { href -> chapterTextHash(listOf("Hello from $href.")) }
    private val results = mutableListOf<PreparedChapterDownloadState>()

    @AfterTest fun cleanup() { root.deleteRecursively() }

    private fun keyOf(text: String, @Suppress("UNUSED_PARAMETER") s: PreparedVoiceSettings) = (keySalt + text).encodeUtf8().sha256().hex()

    private class FakeDropbox : DropboxPreparedSink, DropboxPreparedSource {
        val files = mutableMapOf<String, ByteArray>()
        var listing: DropboxPreparedFolder? = null
        var fetchResult: ((String) -> DropboxFetchResult?) = { null }
        /** Bytes the fetch returns instead of the file. */
        var fetchedBytes: ((String, ByteArray) -> ByteArray) = { _, b -> b }
        /** The content hash the listing states, in place of the real one. */
        var listedHash: ((String, ByteArray) -> String?) = { _, b -> dropboxContentHash(b) }
        val fetches = mutableListOf<String>()

        override suspend fun list(folder: String): DropboxPreparedFolder {
            listing?.let { return it }
            val inside = files.filterKeys { it.startsWith("$folder/") }
            return if (inside.isEmpty()) DropboxPreparedFolder.Absent
            else DropboxPreparedFolder.Found(inside.map { DropboxListedFile(it.key, listedSize(it.key, it.value), listedHash(it.key, it.value)) })
        }

        override suspend fun readSidecar(path: String): DropboxSidecarRead =
            files[path]?.let(DropboxSidecarRead::Read) ?: DropboxSidecarRead.Absent

        override suspend fun put(path: String, bytes: ByteArray): DropboxPutResult { files[path] = bytes; return DropboxPutResult.Ok }
        override suspend fun delete(path: String): DropboxPutResult { files.remove(path); return DropboxPutResult.Ok }

        val limits = mutableListOf<Long>()
        /** The size the listing states, in place of the real one. */
        var listedSize: ((String, ByteArray) -> Long) = { _, b -> b.size.toLong() }

        override suspend fun fetch(path: String, destination: Path, maxBytes: Long): DropboxFetchResult {
            fetches += path.substringAfterLast('/')
            limits += maxBytes
            fetchResult(path)?.let { return it }
            val bytes = files[path] ?: return DropboxFetchResult.Gone
            val out = fetchedBytes(path, bytes)
            // Like the real fetch: nothing past the limit is written.
            if (out.size > maxBytes) return DropboxFetchResult.TooLarge
            destination.writeBytes(out)
            return DropboxFetchResult.Ok(out.size.toLong())
        }
    }

    private val senderSettings = object : PreparedChapterDropboxSettings {
        override val sendEnabled = true
        override val mobileDataAllowed = false
    }

    /** Prepares a chapter on the sender device whose one sentence is "Hello from <href>." and sends it. */
    private suspend fun sendFromPhone(vararg hrefs: String, voice: PreparedVoiceSettings = settings) {
        val queue = PreparedChapterDropboxQueue(
            senderStore, archive, outbox, dropbox,
            object : DropboxSendBooks {
                override suspend fun facts(id: PreparedChapterId) = DropboxSendBookFacts(
                    bookKey, { "Heart" }, { href -> chapterTextHash(listOf("Hello from $href.")) },
                )
            },
            object : PreparedBackupNetwork { override fun onUnmeteredNetwork() = true },
            senderSettings,
        )
        for (href in hrefs) {
            val id = PreparedChapterId("phone-book", LOCAL_SERVER_ID, href)
            val key = keyOf("Hello from $href.", voice)
            senderStore.begin(id, voice, listOf(key))
            senderStore.add(id, key, sound, sound.length())
            senderStore.markComplete(id)
            assertEquals(DropboxSendState.Sent, queue.send(id, voice))
        }
    }

    private val tabletBook = "tablet-book"
    private fun idOf(href: String) = PreparedChapterId(tabletBook, LOCAL_SERVER_ID, href)

    private fun receiverBooks(hrefs: List<String>) = object : DropboxReceiveBooks {
        override suspend fun receiveFacts(bookId: String) = DropboxReceiveBookFacts(
            bookKey = bookKey,
            chapters = hrefs.map { LocalChapterText(it, receiverTextHash(it)) },
            sentenceTexts = { href -> receiverTexts(href) },
        )
    }

    private var hrefs = listOf("a.xhtml", "b.xhtml", "c.xhtml")

    private fun receiver(clock: () -> Long = { 5_000L }) = PreparedChapterDropboxDownloadQueue(
        store = receiverStore, archive = archive, source = dropbox, books = receiverBooks(hrefs), inbox = inbox, stateDir = stateDir,
        freeBytes = { free }, keyOf = ::keyOf, now = clock, onResult = { results += it },
    )

    private fun inboxEmpty() = assertEquals(emptyList(), inbox.listFiles().orEmpty().map { it.name })

    private fun sidecarPathOf(href: String) = DropboxPreparedLayout.sidecarPath(bookKey, archive.chapterHash(href), archive.settingsHash(settings))
    private fun archivePathOf(href: String) = DropboxPreparedLayout.archivePath(bookKey, archive.chapterHash(href), archive.settingsHash(settings))

    @Test fun `a download is verified and installed with this device's own ids and times`() = runTest {
        sendFromPhone("a.xhtml")
        val queue = receiver()
        assertIs<DropboxPreparedOffer.Found>(queue.refresh(tabletBook).offer)

        assertEquals(PreparedChapterDownloadState.AvailableInCloud, queue.stateOf(idOf("a.xhtml"), settings))
        assertEquals(PreparedChapterDownloadState.Installed, queue.download(idOf("a.xhtml"), settings))

        assertIs<PreparedChapterState.Ready>(receiverStore.state(idOf("a.xhtml"), settings))
        val manifest = assertNotNull(receiverStore.playableChapter(idOf("a.xhtml")))
        assertEquals(tabletBook, manifest.bookId)
        assertEquals(LOCAL_SERVER_ID, manifest.serverId)
        assertEquals(5_000L, manifest.createdTimeMs)
        assertEquals(5_000L, manifest.lastUsedTimeMs)
        assertEquals(PreparedChapterDownloadState.Installed, queue.stateOf(idOf("a.xhtml"), settings))
        inboxEmpty()
    }

    @Test fun `after the install the sentence keys playback looks up are all there`() = runTest {
        sendFromPhone("a.xhtml")
        val queue = receiver().also { it.refresh(tabletBook) }
        queue.download(idOf("a.xhtml"), settings)

        val key = keyOf("Hello from a.xhtml.", settings)
        assertEquals(setOf(key), receiverStore.preparedKeys(idOf("a.xhtml")))
        assertNotNull(receiverStore.lookup(idOf("a.xhtml"), key), "the audio file for the sentence")
    }

    @Test fun `archive bytes whose sha256 is not the sidecar's are discarded`() = runTest {
        sendFromPhone("a.xhtml")
        val sidecar = assertNotNull(DropboxPreparedSidecar.decode(dropbox.files.getValue(sidecarPathOf("a.xhtml"))))
        dropbox.files[sidecarPathOf("a.xhtml")] = sidecar.copy(sha256 = "0".repeat(64)).encode()
        val queue = receiver().also { it.refresh(tabletBook) }

        assertEquals(PreparedChapterDownloadState.FailedArchiveRejected, queue.download(idOf("a.xhtml"), settings))

        assertEquals(PreparedChapterState.NotPrepared, receiverStore.state(idOf("a.xhtml"), settings))
        assertEquals(PreparedChapterDownloadState.FailedArchiveRejected, queue.stateOf(idOf("a.xhtml"), settings))
        inboxEmpty()
    }

    @Test fun `a fetched file of another size than the sidecar says is discarded`() = runTest {
        sendFromPhone("a.xhtml")
        dropbox.fetchedBytes = { _, b -> b + 7 }
        val queue = receiver().also { it.refresh(tabletBook) }

        assertEquals(PreparedChapterDownloadState.FailedArchiveRejected, queue.download(idOf("a.xhtml"), settings))
        assertEquals(PreparedChapterState.NotPrepared, receiverStore.state(idOf("a.xhtml"), settings))
        inboxEmpty()
    }

    @Test fun `an empty fetched file is discarded`() = runTest {
        sendFromPhone("a.xhtml")
        dropbox.fetchedBytes = { _, _ -> ByteArray(0) }
        val queue = receiver().also { it.refresh(tabletBook) }

        assertEquals(PreparedChapterDownloadState.FailedArchiveRejected, queue.download(idOf("a.xhtml"), settings))
        assertEquals(PreparedChapterState.NotPrepared, receiverStore.state(idOf("a.xhtml"), settings))
    }

    @Test fun `bytes that do not hash to the listing's content hash are discarded`() = runTest {
        sendFromPhone("a.xhtml")
        dropbox.listedHash = { path, b -> if (path.endsWith(".parrotaudio")) "1".repeat(64) else dropboxContentHash(b) }
        val queue = receiver().also { it.refresh(tabletBook) }

        assertEquals(PreparedChapterDownloadState.FailedArchiveRejected, queue.download(idOf("a.xhtml"), settings))
        assertEquals(PreparedChapterState.NotPrepared, receiverStore.state(idOf("a.xhtml"), settings))
    }

    @Test fun `a listing without a content hash is not trusted`() = runTest {
        sendFromPhone("a.xhtml")
        dropbox.listedHash = { _, _ -> null }
        val queue = receiver().also { it.refresh(tabletBook) }

        assertEquals(PreparedChapterDownloadState.FailedArchiveRejected, queue.download(idOf("a.xhtml"), settings))
    }

    @Test fun `a chapter whose text differs is not offered and not downloaded`() = runTest {
        sendFromPhone("a.xhtml", "b.xhtml")
        receiverTextHash = { href -> if (href == "b.xhtml") chapterTextHash(listOf("Another edition.")) else chapterTextHash(listOf("Hello from $href.")) }
        val queue = receiver()

        val offer = assertIs<DropboxPreparedOffer.Found>(queue.refresh(tabletBook).offer)
        assertEquals(1, offer.voices.single().chapters.size)
        assertEquals(1, offer.mismatched)
        assertEquals(PreparedChapterDownloadState.NotInCloud, queue.stateOf(idOf("b.xhtml"), settings))
        assertEquals(PreparedChapterDownloadState.NotInCloud, queue.download(idOf("b.xhtml"), settings))
        assertEquals(emptyList(), dropbox.fetches.filter { it == DropboxPreparedLayout.archiveName(archive.chapterHash("b.xhtml"), archive.settingsHash(settings)) })
    }

    @Test fun `a different edition of the whole book offers nothing`() = runTest {
        sendFromPhone("a.xhtml", "b.xhtml")
        receiverTextHash = { chapterTextHash(listOf("Not the same words.")) }

        assertEquals(DropboxPreparedOffer.None, receiver().refresh(tabletBook).offer)
    }

    @Test fun `keys that are not the ones this copy of the text gives are discarded`() = runTest {
        sendFromPhone("a.xhtml")
        keySalt = "other-engine-version"
        // A sidecar with no key hash (version 1) cannot be checked before the fetch: the unpacked manifest is.
        val path = sidecarPathOf("a.xhtml")
        dropbox.files[path] = assertNotNull(DropboxPreparedSidecar.decode(dropbox.files.getValue(path))).copy(formatVersion = 1, sentenceKeysHash = null).encode()
        val queue = receiver().also { it.refresh(tabletBook) }

        assertEquals(PreparedChapterDownloadState.FailedArchiveRejected, queue.download(idOf("a.xhtml"), settings))
        assertEquals(PreparedChapterState.NotPrepared, receiverStore.state(idOf("a.xhtml"), settings))
        inboxEmpty()
    }

    @Test fun `a chapter deleted from Dropbox since the listing is gone`() = runTest {
        sendFromPhone("a.xhtml")
        val queue = receiver().also { it.refresh(tabletBook) }
        dropbox.files.remove(archivePathOf("a.xhtml"))

        assertEquals(PreparedChapterDownloadState.FailedGoneFromCloud, queue.download(idOf("a.xhtml"), settings))
        assertEquals(PreparedChapterState.NotPrepared, receiverStore.state(idOf("a.xhtml"), settings))
    }

    @Test fun `offline during the fetch is a no network failure and installs nothing`() = runTest {
        sendFromPhone("a.xhtml")
        val queue = receiver().also { it.refresh(tabletBook) }
        dropbox.fetchResult = { DropboxFetchResult.Unavailable }

        assertEquals(PreparedChapterDownloadState.FailedNoNetwork, queue.download(idOf("a.xhtml"), settings))
        assertEquals(PreparedChapterState.NotPrepared, receiverStore.state(idOf("a.xhtml"), settings))
        // Pressing Download again is the right thing to do, and works once the network is back.
        dropbox.fetchResult = { null }
        assertEquals(PreparedChapterDownloadState.Installed, queue.download(idOf("a.xhtml"), settings))
    }

    @Test fun `offline the last listing is still offered also after a restart`() = runTest {
        sendFromPhone("a.xhtml", "b.xhtml")
        receiver().refresh(tabletBook)
        dropbox.listing = DropboxPreparedFolder.Unavailable

        val again = receiver().refresh(tabletBook)
        val found = assertIs<DropboxPreparedOffer.Found>(again.offer)
        assertTrue(again.fromCache)
        assertEquals(2, found.voices.single().chapters.size)

        // After a restart the book's key is learned by the first refresh (Dropbox still out of reach), as the screen does.
        val restarted = receiver().also { it.refresh(tabletBook) }
        assertEquals(PreparedChapterDownloadState.AvailableInCloud, restarted.stateOf(idOf("a.xhtml"), settings))
    }

    @Test fun `nothing cached and Dropbox unreachable is unavailable`() = runTest {
        sendFromPhone("a.xhtml")
        dropbox.listing = DropboxPreparedFolder.Unavailable

        assertEquals(DropboxPreparedOffer.Unavailable, receiver().refresh(tabletBook).offer)
    }

    @Test fun `a device without room for it does not even start the fetch`() = runTest {
        sendFromPhone("a.xhtml")
        val queue = receiver().also { it.refresh(tabletBook) }
        free = 100

        assertEquals(PreparedChapterDownloadState.FailedDeviceFull, queue.download(idOf("a.xhtml"), settings))
        assertEquals(emptyList(), dropbox.fetches)
        assertEquals(PreparedChapterDownloadState.FailedDeviceFull, queue.stateOf(idOf("a.xhtml"), settings))
    }

    @Test fun `a whole book is fetched with the current chapter first`() = runTest {
        sendFromPhone("a.xhtml", "b.xhtml", "c.xhtml")
        val queue = receiver().also { it.refresh(tabletBook) }

        queue.downloadBook(tabletBook, LOCAL_SERVER_ID, settings, currentHref = "b.xhtml")

        val names = listOf("b.xhtml", "a.xhtml", "c.xhtml").map { DropboxPreparedLayout.archiveName(archive.chapterHash(it), archive.settingsHash(settings)) }
        assertEquals(names, dropbox.fetches)
        assertEquals(List(3) { PreparedChapterDownloadState.Installed }, hrefs.map { queue.stateOf(idOf(it), settings) })
    }

    @Test fun `a restart continues the chapters that were left`() = runTest {
        sendFromPhone("a.xhtml", "b.xhtml", "c.xhtml")
        val first = receiver().also { it.refresh(tabletBook) }
        var calls = 0
        dropbox.fetchResult = { if (++calls > 1) DropboxFetchResult.Unavailable else null }

        first.downloadBook(tabletBook, LOCAL_SERVER_ID, settings, currentHref = "a.xhtml")

        assertIs<PreparedChapterState.Ready>(receiverStore.state(idOf("a.xhtml"), settings))
        assertEquals(PreparedChapterState.NotPrepared, receiverStore.state(idOf("b.xhtml"), settings))
        // The app restarted: a new queue over the same files, network back.
        dropbox.fetchResult = { null }
        dropbox.fetches.clear()
        val second = receiver()
        second.discardPartialFiles()
        second.resume()

        assertIs<PreparedChapterState.Ready>(receiverStore.state(idOf("b.xhtml"), settings))
        assertIs<PreparedChapterState.Ready>(receiverStore.state(idOf("c.xhtml"), settings))
        assertEquals(2, dropbox.fetches.size, "a.xhtml was not fetched again")
        // Nothing is left to resume.
        dropbox.fetches.clear()
        receiver().resume()
        assertEquals(emptyList(), dropbox.fetches)
    }

    @Test fun `a chapter deleted on this device is not fetched again by the book download`() = runTest {
        sendFromPhone("a.xhtml", "b.xhtml")
        val queue = receiver().also { it.refresh(tabletBook) }
        queue.hold(idOf("a.xhtml"))
        assertTrue(queue.isHeld(idOf("a.xhtml")))

        queue.downloadBook(tabletBook, LOCAL_SERVER_ID, settings, currentHref = "a.xhtml")

        assertEquals(PreparedChapterState.NotPrepared, receiverStore.state(idOf("a.xhtml"), settings))
        assertIs<PreparedChapterState.Ready>(receiverStore.state(idOf("b.xhtml"), settings))
        // The hold also survives a restart, and a resume does not break it.
        assertTrue(receiver().isHeld(idOf("a.xhtml")))
        // Asking for that chapter by hand clears it.
        assertEquals(PreparedChapterDownloadState.Installed, queue.download(idOf("a.xhtml"), settings))
        assertFalse(receiver().isHeld(idOf("a.xhtml")))
    }

    @Test fun `a book download the user asks for fetches held chapters and clears their holds`() = runTest {
        sendFromPhone("a.xhtml", "b.xhtml")
        val queue = receiver().also { it.refresh(tabletBook) }
        queue.hold(idOf("a.xhtml"))

        queue.downloadBook(tabletBook, LOCAL_SERVER_ID, settings, currentHref = "a.xhtml", includeHeld = true)

        assertIs<PreparedChapterState.Ready>(receiverStore.state(idOf("a.xhtml"), settings))
        assertIs<PreparedChapterState.Ready>(receiverStore.state(idOf("b.xhtml"), settings))
        assertFalse(queue.isHeld(idOf("a.xhtml")))
    }

    @Test fun `a book download that fails offline leaves the holds and a chapter that installs clears only its own`() = runTest {
        sendFromPhone("a.xhtml", "b.xhtml")
        val queue = receiver().also { it.refresh(tabletBook) }
        queue.hold(idOf("a.xhtml"))
        queue.hold(idOf("b.xhtml"))

        dropbox.fetchResult = { DropboxFetchResult.Unavailable }
        queue.downloadBook(tabletBook, LOCAL_SERVER_ID, settings, currentHref = "a.xhtml", includeHeld = true)
        assertTrue(queue.isHeld(idOf("a.xhtml")))
        assertTrue(queue.isHeld(idOf("b.xhtml")))

        var calls = 0
        dropbox.fetchResult = { if (++calls > 1) DropboxFetchResult.Unavailable else null }
        queue.downloadBook(tabletBook, LOCAL_SERVER_ID, settings, currentHref = "a.xhtml", includeHeld = true)
        assertIs<PreparedChapterState.Ready>(receiverStore.state(idOf("a.xhtml"), settings))
        assertFalse(queue.isHeld(idOf("a.xhtml")))
        assertTrue(queue.isHeld(idOf("b.xhtml")))
    }

    @Test fun `a single download that fails keeps the hold and one that installs clears it`() = runTest {
        sendFromPhone("a.xhtml")
        val queue = receiver().also { it.refresh(tabletBook) }
        queue.hold(idOf("a.xhtml"))

        dropbox.fetchResult = { DropboxFetchResult.Unavailable }
        assertEquals(PreparedChapterDownloadState.FailedNoNetwork, queue.download(idOf("a.xhtml"), settings))
        assertTrue(queue.isHeld(idOf("a.xhtml")))

        dropbox.fetchResult = { null }
        assertEquals(PreparedChapterDownloadState.Installed, queue.download(idOf("a.xhtml"), settings))
        assertFalse(queue.isHeld(idOf("a.xhtml")))
    }

    @Test fun `a chapter installed from Dropbox is another device's audio and not Parrot Cloud audio`() = runTest {
        sendFromPhone("a.xhtml")
        val queue = receiver().also { it.refresh(tabletBook) }

        assertEquals(PreparedChapterDownloadState.Installed, queue.download(idOf("a.xhtml"), settings))

        assertFalse(receiverStore.isFromCloud(idOf("a.xhtml")))
        assertTrue(receiverStore.isFromAnotherDevice(idOf("a.xhtml")))
    }

    @Test fun `a chapter already on the device is not fetched`() = runTest {
        sendFromPhone("a.xhtml")
        val queue = receiver().also { it.refresh(tabletBook) }
        queue.download(idOf("a.xhtml"), settings)
        dropbox.fetches.clear()

        assertEquals(PreparedChapterDownloadState.Installed, queue.download(idOf("a.xhtml"), settings))
        assertEquals(emptyList(), dropbox.fetches)
    }

    @Test fun `a book the device cannot identify has nothing offered`() = runTest {
        sendFromPhone("a.xhtml")
        val queue = PreparedChapterDropboxDownloadQueue(
            receiverStore, archive, dropbox, object : DropboxReceiveBooks { override suspend fun receiveFacts(bookId: String) = null },
            inbox, stateDir, { free }, ::keyOf,
        )
        assertEquals(DropboxPreparedOffer.None, queue.refresh(tabletBook).offer)
        assertNull(queue.cachedOffer(tabletBook))
    }

    @Test fun `other voices of the same chapter are separate offers`() = runTest {
        val other = settings.copy(voiceId = "bm_lewis")
        sendFromPhone("a.xhtml")
        sendFromPhone("a.xhtml", voice = other)
        val queue = receiver()

        val found = assertIs<DropboxPreparedOffer.Found>(queue.refresh(tabletBook).offer)

        assertEquals(2, found.voices.size)
        assertNotEquals(found.voices[0].settings, found.voices[1].settings)
    }

    // ---- review fixes ----------------------------------------------------------------------------------

    private suspend fun installedAndPending(): PreparedChapterDropboxDownloadQueue {
        sendFromPhone("a.xhtml", "b.xhtml", "c.xhtml")
        val queue = receiver().also { it.refresh(tabletBook) }
        var calls = 0
        dropbox.fetchResult = { if (++calls > 1) DropboxFetchResult.Unavailable else null }
        queue.downloadBook(tabletBook, LOCAL_SERVER_ID, settings, currentHref = "a.xhtml")
        dropbox.fetchResult = { null }
        dropbox.fetches.clear()
        assertIs<PreparedChapterState.Ready>(receiverStore.state(idOf("a.xhtml"), settings))
        assertTrue((stateDir / "pending.json").let { systemFileSystem.exists(it) }, "b and c wait")
        return queue
    }

    @Test fun `holding a chapter also drops it from the pending list`() = runTest {
        val queue = installedAndPending()
        queue.hold(idOf("b.xhtml"))

        receiver().resume()

        assertEquals(listOf(archivePathOf("c.xhtml").substringAfterLast('/')), dropbox.fetches)
    }

    @Test fun `a book deleted on this device is not brought back by resume or the book download`() = runTest {
        val queue = installedAndPending()
        queue.holdBook(tabletBook)
        receiverStore.deleteBook(tabletBook)

        receiver().resume()
        queue.downloadBook(tabletBook, LOCAL_SERVER_ID, settings, currentHref = "a.xhtml")

        assertEquals(emptyList(), dropbox.fetches)
        for (href in hrefs) assertTrue(queue.isHeld(idOf(href)), href)
        assertFalse(systemFileSystem.exists(stateDir / "pending.json"))
        // A chapter asked for by hand comes back.
        assertEquals(PreparedChapterDownloadState.Installed, queue.download(idOf("b.xhtml"), settings))
        assertFalse(queue.isHeld(idOf("b.xhtml")))
        assertTrue(queue.isHeld(idOf("a.xhtml")))
    }

    @Test fun `all prepared audio deleted on this device is not brought back`() = runTest {
        val queue = installedAndPending()
        queue.holdAll()
        receiverStore.deleteAll()

        receiver().resume()
        queue.downloadBook(tabletBook, LOCAL_SERVER_ID, settings)

        assertEquals(emptyList(), dropbox.fetches)
        for (href in hrefs) assertTrue(queue.isHeld(idOf(href)), href)
        assertFalse(systemFileSystem.exists(stateDir / "pending.json"))
    }

    @Test fun `a response longer than the sidecar says is stopped at that size and leaves nothing`() = runTest {
        sendFromPhone("a.xhtml")
        val queue = receiver().also { it.refresh(tabletBook) }
        val size = dropbox.files.getValue(archivePathOf("a.xhtml")).size.toLong()
        dropbox.fetchedBytes = { _, b -> b + ByteArray(5_000) }

        assertEquals(PreparedChapterDownloadState.FailedArchiveRejected, queue.download(idOf("a.xhtml"), settings))

        assertEquals(listOf(size), dropbox.limits)
        assertEquals(PreparedChapterState.NotPrepared, receiverStore.state(idOf("a.xhtml"), settings))
        inboxEmpty()
    }

    @Test fun `a sidecar with an absurd size is rejected before anything is fetched`() = runTest {
        sendFromPhone("a.xhtml")
        val path = sidecarPathOf("a.xhtml")
        val real = assertNotNull(DropboxPreparedSidecar.decode(dropbox.files.getValue(path)))
        val huge = Long.MAX_VALUE / 2
        dropbox.files[path] = real.copy(size = huge).encode()
        dropbox.listedSize = { p, b -> if (p == archivePathOf("a.xhtml")) huge else b.size.toLong() }
        val queue = receiver().also { it.refresh(tabletBook) }

        assertEquals(PreparedChapterDownloadState.FailedArchiveRejected, queue.download(idOf("a.xhtml"), settings))

        assertEquals(emptyList(), dropbox.fetches)
        inboxEmpty()
    }

    @Test fun `a chapter whose sentence keys differ from ours is not fetched and says so`() = runTest {
        sendFromPhone("a.xhtml")
        keySalt = "other-parrot-version"
        val queue = receiver().also { it.refresh(tabletBook) }

        assertEquals(PreparedChapterDownloadState.FailedDifferentVersion, queue.download(idOf("a.xhtml"), settings))

        assertEquals(emptyList(), dropbox.fetches)
        assertEquals(PreparedChapterDownloadState.FailedDifferentVersion, queue.stateOf(idOf("a.xhtml"), settings))
    }

    @Test fun `a sidecar without a key hash still installs when the keys match`() = runTest {
        sendFromPhone("a.xhtml")
        val path = sidecarPathOf("a.xhtml")
        dropbox.files[path] = assertNotNull(DropboxPreparedSidecar.decode(dropbox.files.getValue(path))).copy(formatVersion = 1, sentenceKeysHash = null).encode()
        val queue = receiver().also { it.refresh(tabletBook) }

        assertEquals(PreparedChapterDownloadState.Installed, queue.download(idOf("a.xhtml"), settings))
    }

    @Test fun `a chapter with no cached offer stays pending until a listing says it is gone`() = runTest {
        installedAndPending()
        // The restart lost the cached offer, and Dropbox cannot be asked.
        stateDir.listFiles().orEmpty().filter { it.name.startsWith("offer-") }.forEach { systemFileSystem.delete(it) }
        val restarted = receiver()
        restarted.resume()
        assertTrue(systemFileSystem.exists(stateDir / "pending.json"), "b and c are still waiting")
        assertEquals(emptyList(), dropbox.fetches)

        restarted.refresh(tabletBook)
        restarted.resume()

        assertIs<PreparedChapterState.Ready>(receiverStore.state(idOf("b.xhtml"), settings))
        assertIs<PreparedChapterState.Ready>(receiverStore.state(idOf("c.xhtml"), settings))
    }

    // ---- unpack rejections through the receiver ----------------------------------------------------------

    /** Puts [bytes] in Dropbox as the archive of [href] for [voice], with a sidecar that states it truthfully. */
    private fun plant(href: String, bytes: ByteArray, voice: PreparedVoiceSettings = settings) {
        val chapterHash = archive.chapterHash(href)
        val settingsHash = archive.settingsHash(voice)
        dropbox.files[DropboxPreparedLayout.archivePath(bookKey, chapterHash, settingsHash)] = bytes
        dropbox.files[DropboxPreparedLayout.sidecarPath(bookKey, chapterHash, settingsHash)] = DropboxPreparedSidecar(
            formatVersion = 2,
            chapterTextHash = receiverTextHash(href),
            settings = voice,
            voice = "Heart",
            size = bytes.size.toLong(),
            sha256 = bytes.toByteString().sha256().hex(),
            archiveContentHash = dropboxContentHash(bytes),
        ).encode()
    }

    @Test fun `an archive of another chapter under this chapter's name is rejected`() = runTest {
        sendFromPhone("a.xhtml")
        plant("b.xhtml", dropbox.files.getValue(archivePathOf("a.xhtml")))
        val queue = receiver().also { it.refresh(tabletBook) }

        assertEquals(PreparedChapterDownloadState.FailedArchiveRejected, queue.download(idOf("b.xhtml"), settings))

        assertEquals(PreparedChapterState.NotPrepared, receiverStore.state(idOf("b.xhtml"), settings))
        inboxEmpty()
    }

    @Test fun `an archive made with other settings than its sidecar states is rejected`() = runTest {
        val other = PreparedVoiceSettings("am_adam", "v1", 1f, 1f)
        sendFromPhone("a.xhtml", voice = other)
        val otherArchive = dropbox.files.getValue(DropboxPreparedLayout.archivePath(bookKey, archive.chapterHash("a.xhtml"), archive.settingsHash(other)))
        plant("a.xhtml", otherArchive, settings)
        val queue = receiver().also { it.refresh(tabletBook) }

        assertEquals(PreparedChapterDownloadState.FailedArchiveRejected, queue.download(idOf("a.xhtml"), settings))

        assertEquals(PreparedChapterState.NotPrepared, receiverStore.state(idOf("a.xhtml"), settings))
        inboxEmpty()
    }

    @Test fun `downloading a three chapter book reads the book's facts once`() = runTest {
        sendFromPhone("a.xhtml", "b.xhtml", "c.xhtml")
        var reads = 0
        val counting = object : DropboxReceiveBooks {
            override suspend fun receiveFacts(bookId: String) = receiverBooks(hrefs).receiveFacts(bookId).also { reads++ }
        }
        val queue = PreparedChapterDropboxDownloadQueue(
            receiverStore, archive, dropbox, counting, inbox, stateDir, { free }, ::keyOf, now = { 5_000L },
        )
        queue.refresh(tabletBook)
        reads = 0

        queue.downloadBook(tabletBook, LOCAL_SERVER_ID, settings)

        assertEquals(List(3) { PreparedChapterDownloadState.Installed }, hrefs.map { queue.stateOf(idOf(it), settings) })
        assertEquals(1, reads, "the book is parsed and hashed once per download pass, not once per chapter step")
    }

    @Test fun `an offer cached for another edition of the book is not offered offline`() = runTest {
        sendFromPhone("a.xhtml")
        receiver().refresh(tabletBook)
        dropbox.listing = DropboxPreparedFolder.Unavailable
        // The book file on this device was replaced by another edition (another folder key).
        val otherEdition = object : DropboxReceiveBooks {
            override suspend fun receiveFacts(bookId: String) = DropboxReceiveBookFacts(
                bookKey = DropboxPreparedLayout.bookKey("cd".repeat(32)),
                chapters = hrefs.map { LocalChapterText(it, receiverTextHash(it)) },
                sentenceTexts = { href -> receiverTexts(href) },
            )
        }
        val queue = PreparedChapterDropboxDownloadQueue(receiverStore, archive, dropbox, otherEdition, inbox, stateDir, { free }, ::keyOf)

        assertEquals(DropboxPreparedOffer.Unavailable, queue.refresh(tabletBook).offer)
        assertNull(queue.cachedOffer(tabletBook))
        assertEquals(PreparedChapterDownloadState.NotInCloud, queue.stateOf(idOf("a.xhtml"), settings))
    }

    @Test fun `holds made at the same time on other threads all survive`() = runTest {
        val queue = receiver()
        val ids = (0 until 8).map { t -> (0 until 40).map { idOf("t$t-$it.xhtml") } }

        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            ids.map { mine -> this.async { mine.forEach { queue.hold(it) } } }.forEach { it.await() }
        }

        val missing = ids.flatten().filterNot { queue.isHeld(it) }
        assertEquals(emptyList(), missing)
    }
}
