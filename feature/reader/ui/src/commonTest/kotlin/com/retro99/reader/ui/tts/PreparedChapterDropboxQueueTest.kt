package com.retro99.reader.ui.tts

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.reader.ui.reader.DropboxSendLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Run 3 of prepared audio through Dropbox: the sender. The Dropbox side is a recording fake; the store and the archive are real. */
class PreparedChapterDropboxQueueTest {
    private val root = createTestDirectory("dropbox-send")
    private val outbox = (root / "outbox").apply { mkdirs() }
    private var clock = 1_000L
    private val store = testPreparedStore((root / "store").apply { mkdirs() }, now = { clock++ })
    private val archive = TtsPreparedChapterArchive()
    private val settings = PreparedVoiceSettings("af_heart", "v1", 1f, 1f)
    private val sound = (root / "sound.m4a").apply { writeBytes(ByteArray(900) { 5 }) }
    private val dropbox = FakeDropbox()
    private val prefs = FakeSettings()
    private val net = FakeNetwork()
    private val bookKey = DropboxPreparedLayout.bookKey("ab".repeat(32))
    private val textHash = "c".repeat(64)

    @AfterTest fun cleanup() { root.deleteRecursively() }

    private class FakeSettings(override var sendEnabled: Boolean = true, override var mobileDataAllowed: Boolean = false) : PreparedChapterDropboxSettings

    private class FakeNetwork(var unmetered: Boolean = true) : PreparedBackupNetwork {
        override fun onUnmeteredNetwork() = unmetered
    }

    private class FakeDropbox : DropboxPreparedSink {
        val files = mutableMapOf<String, ByteArray>()
        val ops = mutableListOf<String>()
        var lists = 0
        var listing: DropboxPreparedFolder? = null
        /** Decides a put before it happens; null means succeed. */
        var failPut: (String) -> DropboxPutResult? = { null }
        var cancelPutOn: (String) -> Boolean = { false }

        override suspend fun list(folder: String): DropboxPreparedFolder {
            lists++
            ops += "list"
            listing?.let { return it }
            val inside = files.filterKeys { it.startsWith("$folder/") }
            return if (inside.isEmpty()) DropboxPreparedFolder.Absent
            else DropboxPreparedFolder.Found(inside.map { DropboxListedFile(it.key, it.value.size.toLong(), dropboxContentHash(it.value)) })
        }

        override suspend fun readSidecar(path: String): DropboxSidecarRead =
            files[path]?.let(DropboxSidecarRead::Read) ?: DropboxSidecarRead.Absent

        override suspend fun put(path: String, bytes: ByteArray): DropboxPutResult {
            ops += "put:" + path.substringAfterLast('/')
            if (cancelPutOn(path)) throw CancellationException("interrupted")
            failPut(path)?.let { return it }
            files[path] = bytes
            return DropboxPutResult.Ok
        }

        var failDelete: (String) -> DropboxPutResult? = { null }

        override suspend fun delete(path: String): DropboxPutResult {
            ops += "delete:" + path.substringAfterLast('/')
            failDelete(path)?.let { return it }
            files.remove(path)
            return DropboxPutResult.Ok
        }

        fun puts() = ops.filter { it.startsWith("put:") }
        fun fileNames() = files.keys.map { it.substringAfterLast('/') }
    }

    private fun books(known: Boolean = true) = object : DropboxSendBooks {
        override suspend fun facts(id: PreparedChapterId) = if (!known) null else DropboxSendBookFacts(
            bookKey = bookKey,
            voiceName = { "Heart" },
            chapterTextHash = { textHash },
        )
    }

    private val errors = mutableListOf<String>()

    private fun queue(known: Boolean = true, sentFile: Path? = null, account: String? = "acct-1", accountNow: suspend () -> String? = { account }) =
        PreparedChapterDropboxQueue(store, archive, outbox, dropbox, books(known), net, prefs, onError = { errors += it }, sentFile = sentFile, accountNow = accountNow)

    private fun idOf(href: String) = PreparedChapterId("book-1", LOCAL_SERVER_ID, href)

    private fun prepare(href: String, voice: PreparedVoiceSettings = settings, sentence: Path = sound) {
        val id = idOf(href)
        val key = "a".repeat(63) + href.length.toString(16).take(1)
        store.begin(id, voice, listOf(key))
        store.add(id, key, sentence, sentence.length())
        store.markComplete(id)
    }

    private fun archiveName(href: String, voice: PreparedVoiceSettings = settings) =
        DropboxPreparedLayout.archiveName(archive.chapterHash(href), archive.settingsHash(voice))

    private fun sidecarName(href: String, voice: PreparedVoiceSettings = settings) =
        DropboxPreparedLayout.sidecarName(archive.chapterHash(href), archive.settingsHash(voice))

    @Test fun `chapters are sent in the order they were prepared one after the other`() = runTest {
        prepare("c.xhtml"); prepare("a.xhtml"); prepare("b.xhtml")

        queue().sendEverythingPrepared()

        val expected = listOf("c.xhtml", "a.xhtml", "b.xhtml").flatMap { listOf("put:" + archiveName(it), "put:" + sidecarName(it)) }
        assertEquals(expected, dropbox.puts().filter { it != "put:book.json" })
    }

    @Test fun `the archive is uploaded before its sidecar`() = runTest {
        prepare("a.xhtml")

        assertEquals(DropboxSendState.Sent, queue().send(idOf("a.xhtml"), settings))

        val puts = dropbox.puts()
        assertTrue(puts.indexOf("put:" + archiveName("a.xhtml")) in 0 until puts.indexOf("put:" + sidecarName("a.xhtml")), "$puts")
    }

    @Test fun `the sidecar describes the archive that was uploaded`() = runTest {
        prepare("a.xhtml")
        queue().send(idOf("a.xhtml"), settings)

        val archiveBytes = dropbox.files.getValue(DropboxPreparedLayout.archivePath(bookKey, archive.chapterHash("a.xhtml"), archive.settingsHash(settings)))
        val sidecar = assertNotNull(
            DropboxPreparedSidecar.decode(dropbox.files.getValue(DropboxPreparedLayout.sidecarPath(bookKey, archive.chapterHash("a.xhtml"), archive.settingsHash(settings)))),
        )
        assertEquals(archiveBytes.size.toLong(), sidecar.size)
        assertEquals(archiveBytes.toByteString().sha256().hex(), sidecar.sha256)
        assertEquals(textHash, sidecar.chapterTextHash)
        assertEquals(settings, sidecar.settings)
        assertEquals("Heart", sidecar.voice)
        assertTrue(dropbox.files.keys.all(DropboxPreparedLayout::isFilePath), "${dropbox.files.keys}")
    }

    @Test fun `what is sent is found again by the receiver's discovery`() = runTest {
        prepare("a.xhtml")
        queue().send(idOf("a.xhtml"), settings)

        val offer = DropboxPreparedDiscovery(dropbox, archive).discover(bookKey, listOf(LocalChapterText("a.xhtml", textHash)))

        val found = assertIs<DropboxPreparedOffer.Found>(offer)
        assertEquals(1, found.voices.single().chapters.size)
    }

    @Test fun `an interrupted archive upload leaves no sidecar`() = runTest {
        prepare("a.xhtml")
        dropbox.failPut = { if (it.endsWith(".parrotaudio")) DropboxPutResult.Unavailable else null }

        assertEquals(DropboxSendState.Retry, queue().send(idOf("a.xhtml"), settings))

        assertFalse(dropbox.puts().contains("put:" + sidecarName("a.xhtml")), "${dropbox.ops}")
        assertTrue(dropbox.fileNames().none { it.endsWith(".json") && it != "book.json" })
    }

    @Test fun `a cancelled archive upload leaves no sidecar and no outbox file`() = runTest {
        prepare("a.xhtml")
        dropbox.cancelPutOn = { it.endsWith(".parrotaudio") }

        runCatching { queue().send(idOf("a.xhtml"), settings) }

        assertFalse(dropbox.puts().contains("put:" + sidecarName("a.xhtml")))
        assertEquals(emptyList(), outbox.listFiles().orEmpty().map { it.name })
    }

    @Test fun `sharing turned off after the archive stops before the sidecar`() = runTest {
        prepare("a.xhtml")
        dropbox.failPut = { if (it.endsWith(".parrotaudio")) prefs.sendEnabled = false; null }

        assertEquals(DropboxSendState.SwitchOff, queue().send(idOf("a.xhtml"), settings))

        assertFalse(dropbox.puts().contains("put:" + sidecarName("a.xhtml")), "${dropbox.ops}")
        assertEquals(emptyList(), outbox.listFiles().orEmpty().map { it.name })
    }

    @Test fun `an archive without its sidecar is sent again`() = runTest {
        prepare("a.xhtml")
        val q = queue()
        q.send(idOf("a.xhtml"), settings)
        dropbox.files.remove(DropboxPreparedLayout.sidecarPath(bookKey, archive.chapterHash("a.xhtml"), archive.settingsHash(settings)))
        dropbox.ops.clear()

        assertEquals(DropboxSendState.Sent, q.send(idOf("a.xhtml"), settings))
        assertTrue(dropbox.puts().contains("put:" + sidecarName("a.xhtml")))
    }

    @Test fun `a chapter Dropbox already holds is skipped`() = runTest {
        prepare("a.xhtml")
        val q = queue()
        q.send(idOf("a.xhtml"), settings)
        dropbox.ops.clear()

        assertEquals(DropboxSendState.AlreadyInDropbox, q.send(idOf("a.xhtml"), settings))
        assertEquals(emptyList(), dropbox.puts())
    }

    private fun archivePathOf(href: String) = DropboxPreparedLayout.archivePath(bookKey, archive.chapterHash(href), archive.settingsHash(settings))

    private fun damageInDropbox(href: String) {
        val path = archivePathOf(href)
        dropbox.files[path] = dropbox.files.getValue(path).copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
    }

    @Test fun `an intact copy another device made for the same text and settings is not overwritten`() = runTest {
        prepare("a.xhtml")
        val q = queue()
        q.send(idOf("a.xhtml"), settings)
        val before = dropbox.files.mapValues { it.value.copyOf() }
        // Another device's audio for the same text: other bytes, its own sidecar recording its own hash.
        store.delete(idOf("a.xhtml"))
        prepare("a.xhtml", sentence = (root / "other.m4a").apply { writeBytes(ByteArray(1_300) { 9 }) })
        dropbox.ops.clear()

        assertEquals(DropboxSendState.AlreadyInDropbox, q.send(idOf("a.xhtml"), settings))
        assertEquals(emptyList(), dropbox.puts())
        assertEquals(before.keys, dropbox.files.keys)
        before.forEach { (path, bytes) -> assertTrue(bytes.contentEquals(dropbox.files.getValue(path)), "changed $path") }
    }

    @Test fun `a damaged copy is replaced`() = runTest {
        prepare("a.xhtml")
        val q = queue()
        q.send(idOf("a.xhtml"), settings)
        damageInDropbox("a.xhtml")
        dropbox.ops.clear()

        assertEquals(DropboxSendState.Sent, q.send(idOf("a.xhtml"), settings))
        assertTrue(dropbox.puts().contains("put:" + archiveName("a.xhtml")))
    }

    @Test fun `the sidecar records the content hash of the archive as uploaded`() = runTest {
        prepare("a.xhtml")
        queue().send(idOf("a.xhtml"), settings)

        val sidecar = assertNotNull(DropboxPreparedSidecar.decode(dropbox.files.getValue(DropboxPreparedLayout.sidecarPath(bookKey, archive.chapterHash("a.xhtml"), archive.settingsHash(settings)))))
        assertEquals(2, sidecar.formatVersion)
        assertEquals(dropboxContentHash(dropbox.files.getValue(archivePathOf("a.xhtml"))), sidecar.archiveContentHash)
    }

    @Test fun `a version 1 sidecar is still read but has no key hash so the copy is replaced`() = runTest {
        prepare("a.xhtml")
        val q = queue()
        q.send(idOf("a.xhtml"), settings)
        val sidecarPath = DropboxPreparedLayout.sidecarPath(bookKey, archive.chapterHash("a.xhtml"), archive.settingsHash(settings))
        val v2 = assertNotNull(DropboxPreparedSidecar.decode(dropbox.files.getValue(sidecarPath)))
        dropbox.files[sidecarPath] = v2.copy(formatVersion = 1, archiveContentHash = null, sentenceKeysHash = null).encode()
        dropbox.ops.clear()

        assertEquals(DropboxSendState.Sent, q.send(idOf("a.xhtml"), settings))
    }

    @Test fun `the sidecar records the hash of the sentence keys`() = runTest {
        prepare("a.xhtml")
        queue().send(idOf("a.xhtml"), settings)
        val sidecar = assertNotNull(DropboxPreparedSidecar.decode(dropbox.files.getValue(DropboxPreparedLayout.sidecarPath(bookKey, archive.chapterHash("a.xhtml"), archive.settingsHash(settings)))))
        val keys = assertNotNull(store.playableChapter(idOf("a.xhtml"))).sentences.map { it.key }
        assertEquals(sentenceKeysHash(keys), sidecar.sentenceKeysHash)
    }

    @Test fun `a copy for the same text and settings but other sentence keys is replaced`() = runTest {
        prepare("a.xhtml")
        val q = queue()
        q.send(idOf("a.xhtml"), settings)
        val sidecarPath = DropboxPreparedLayout.sidecarPath(bookKey, archive.chapterHash("a.xhtml"), archive.settingsHash(settings))
        val theirs = assertNotNull(DropboxPreparedSidecar.decode(dropbox.files.getValue(sidecarPath)))
        dropbox.files[sidecarPath] = theirs.copy(sentenceKeysHash = "f".repeat(64)).encode()
        dropbox.ops.clear()

        assertEquals(DropboxSendState.Sent, q.send(idOf("a.xhtml"), settings))
        val now = assertNotNull(DropboxPreparedSidecar.decode(dropbox.files.getValue(sidecarPath)))
        assertEquals(theirs.sentenceKeysHash, now.sentenceKeysHash)
    }

    @Test fun `the network is checked again before the sidecar goes up`() = runTest {
        prepare("a.xhtml")
        dropbox.failPut = { if (it.endsWith(".parrotaudio")) net.unmetered = false; null }

        assertEquals(DropboxSendState.WaitingForWifi, queue().send(idOf("a.xhtml"), settings))

        assertFalse(dropbox.puts().contains("put:" + sidecarName("a.xhtml")), "${dropbox.ops}")
    }

    @Test fun `with mobile data allowed the network recheck lets the sidecar go up`() = runTest {
        prepare("a.xhtml")
        prefs.mobileDataAllowed = true
        dropbox.failPut = { if (it.endsWith(".parrotaudio")) net.unmetered = false; null }

        assertEquals(DropboxSendState.Sent, queue().send(idOf("a.xhtml"), settings))
    }

    @Test fun `other settings are a new file and never an overwrite`() = runTest {
        val fast = settings.copy(rate = 1.5f)
        prepare("a.xhtml")
        val q = queue()
        q.send(idOf("a.xhtml"), settings)
        // The store keeps one variant of a chapter: preparing at another speed replaces it.
        prepare("a.xhtml", fast)
        q.send(idOf("a.xhtml"), fast)

        assertEquals(2, dropbox.fileNames().count { it.endsWith(".parrotaudio") })
    }

    @Test fun `a full Dropbox stops the queue and keeps the rest`() = runTest {
        prepare("a.xhtml"); prepare("b.xhtml"); prepare("c.xhtml")
        dropbox.failPut = { if (it.contains(archive.chapterHash("b.xhtml"))) DropboxPutResult.Full else null }
        val q = queue()

        q.sendEverythingPrepared()

        assertEquals(DropboxSendState.PausedFull, q.send(idOf("c.xhtml"), settings))
        assertTrue(dropbox.puts().none { it.contains(archive.chapterHash("c.xhtml")) }, "c is never tried: ${dropbox.puts()}")
        assertFalse(dropbox.puts().contains("put:" + sidecarName("b.xhtml")))
        // Room again: the user resumes, and the sweep sends what was kept, skipping what is there.
        dropbox.failPut = { null }
        q.resume()
        q.sendEverythingPrepared()
        assertTrue(dropbox.fileNames().containsAll(listOf("b.xhtml", "c.xhtml").flatMap { listOf(archiveName(it), sidecarName(it)) }))
    }

    @Test fun `an unmetered network is needed unless mobile data is allowed`() = runTest {
        prepare("a.xhtml")
        net.unmetered = false

        assertEquals(DropboxSendState.WaitingForWifi, queue().send(idOf("a.xhtml"), settings))
        assertEquals(emptyList(), dropbox.ops)
    }

    @Test fun `with the mobile data switch on a metered network sends`() = runTest {
        prepare("a.xhtml")
        net.unmetered = false
        prefs.mobileDataAllowed = true

        assertEquals(DropboxSendState.Sent, queue().send(idOf("a.xhtml"), settings))
    }

    @Test fun `with sharing off nothing is sent and Dropbox is not even asked`() = runTest {
        prepare("a.xhtml")
        prefs.sendEnabled = false
        val q = queue()

        assertEquals(DropboxSendState.SwitchOff, q.send(idOf("a.xhtml"), settings))
        q.sendEverythingPrepared()
        assertEquals(emptyList(), dropbox.ops)
        assertEquals(emptyList(), outbox.listFiles().orEmpty().map { it.name })
    }

    @Test fun `deleting a chapter on the device leaves Dropbox as it is`() = runTest {
        prepare("a.xhtml")
        val q = queue()
        q.send(idOf("a.xhtml"), settings)
        val before = dropbox.files.toMap()
        assertTrue(before.isNotEmpty())

        store.delete(idOf("a.xhtml"))
        q.forgetChapter(idOf("a.xhtml"))
        q.sendEverythingPrepared()

        assertEquals(before.keys, dropbox.files.keys)
        assertTrue(before.all { (path, bytes) -> dropbox.files.getValue(path).contentEquals(bytes) })
    }

    @Test fun `only a complete chapter is sent`() = runTest {
        val partial = idOf("p.xhtml")
        store.begin(partial, settings, listOf("a".repeat(64), "b".repeat(64)))
        store.add(partial, "a".repeat(64), sound, sound.length())
        prepare("done.xhtml")
        val q = queue()

        assertEquals(DropboxSendState.NotComplete, q.send(partial, settings))
        q.sendEverythingPrepared()

        assertEquals(setOf(archiveName("done.xhtml"), sidecarName("done.xhtml")), dropbox.fileNames().toSet())
    }

    @Test fun `the startup sweep sends what was waiting`() = runTest {
        prepare("a.xhtml"); prepare("b.xhtml")
        net.unmetered = false
        val q = queue()
        q.sendEverythingPrepared()
        assertEquals(emptyList(), dropbox.ops, "nothing goes on mobile data")

        net.unmetered = true
        queue().sendEverythingPrepared()

        assertTrue(dropbox.fileNames().containsAll(listOf("a.xhtml", "b.xhtml").flatMap { listOf(archiveName(it), sidecarName(it)) }))
    }

    @Test fun `a missing write permission pauses sending as needs write`() = runTest {
        prepare("a.xhtml"); prepare("b.xhtml")
        dropbox.failPut = { DropboxPutResult.NeedsWrite }
        val q = queue()

        assertEquals(DropboxSendState.PausedNeedsWrite, q.send(idOf("a.xhtml"), settings))
        val tried = dropbox.ops.size
        assertEquals(DropboxSendState.PausedNeedsWrite, q.send(idOf("b.xhtml"), settings))
        q.sendEverythingPrepared()

        assertEquals(tried, dropbox.ops.size, "paused: Dropbox is not asked again")
        dropbox.failPut = { null }
        q.resume()
        assertEquals(DropboxSendState.Sent, q.send(idOf("b.xhtml"), settings))
    }

    @Test fun `a listing that cannot be trusted sends nothing`() = runTest {
        prepare("a.xhtml")
        dropbox.listing = DropboxPreparedFolder.Unavailable

        assertEquals(DropboxSendState.Retry, queue().send(idOf("a.xhtml"), settings))
        assertEquals(emptyList(), dropbox.puts())
    }

    @Test fun `a book the device cannot identify is left alone`() = runTest {
        prepare("a.xhtml")

        assertEquals(DropboxSendState.NotApplicable, queue(known = false).send(idOf("a.xhtml"), settings))
        assertEquals(emptyList(), dropbox.ops)
    }

    @Test fun `an archive too large for one upload is a failure and not a retry`() = runTest {
        prepare("a.xhtml")
        dropbox.failPut = { if (it.endsWith(".parrotaudio")) DropboxPutResult.TooLarge else null }

        assertEquals(DropboxSendState.Failed, queue().send(idOf("a.xhtml"), settings))
    }

    @Test fun `the outbox is empty after a send`() = runTest {
        prepare("a.xhtml")
        queue().send(idOf("a.xhtml"), settings)
        assertEquals(emptyList(), outbox.listFiles().orEmpty().map { it.name })
    }

    @Test fun `nothing written to Dropbox carries the book title`() = runTest {
        prepare("a.xhtml")
        queue().send(idOf("a.xhtml"), settings)

        assertTrue(dropbox.files.isNotEmpty())
        for ((path, bytes) in dropbox.files) {
            assertFalse(path.contains("A Book", ignoreCase = true), path)
            assertFalse(bytes.decodeToString().contains("A Book"), "title inside $path")
        }
    }

    @Test fun `a changed chapter never leaves the old sidecar beside the new archive`() = runTest {
        prepare("a.xhtml")
        val q = queue()
        q.send(idOf("a.xhtml"), settings)
        damageInDropbox("a.xhtml")
        dropbox.ops.clear()
        dropbox.failPut = { if (it.endsWith(".json")) DropboxPutResult.Unavailable else null }

        assertEquals(DropboxSendState.Retry, q.send(idOf("a.xhtml"), settings))

        val sidecarPath = DropboxPreparedLayout.sidecarPath(bookKey, archive.chapterHash("a.xhtml"), archive.settingsHash(settings))
        assertFalse(sidecarPath in dropbox.files, "the old sidecar describes the old archive: ${dropbox.ops}")
        val ops = dropbox.ops.filter { it != "list" }
        assertEquals(listOf("delete:" + sidecarName("a.xhtml"), "put:" + archiveName("a.xhtml"), "put:" + sidecarName("a.xhtml")), ops)
    }

    @Test fun `an archive of the same size but other bytes is sent again`() = runTest {
        prepare("a.xhtml")
        val q = queue()
        q.send(idOf("a.xhtml"), settings)
        val path = DropboxPreparedLayout.archivePath(bookKey, archive.chapterHash("a.xhtml"), archive.settingsHash(settings))
        val bytes = dropbox.files.getValue(path).copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        dropbox.files[path] = bytes
        dropbox.ops.clear()

        assertEquals(DropboxSendState.Sent, q.send(idOf("a.xhtml"), settings))
        assertTrue(dropbox.puts().contains("put:" + archiveName("a.xhtml")))
    }

    @Test fun `a listing without a content hash is not trusted as equal`() = runTest {
        prepare("a.xhtml")
        val q = queue()
        q.send(idOf("a.xhtml"), settings)
        dropbox.listing = DropboxPreparedFolder.Found(dropbox.files.map { DropboxListedFile(it.key, it.value.size.toLong()) })

        assertEquals(DropboxSendState.Sent, q.send(idOf("a.xhtml"), settings))
    }

    @Test fun `no Dropbox server stops the sweep at the first listing`() = runTest {
        prepare("a.xhtml"); prepare("b.xhtml")
        dropbox.listing = DropboxPreparedFolder.NotConnected

        assertEquals(DropboxSendState.NotConnected, queue().send(idOf("a.xhtml"), settings))
        queue().sendEverythingPrepared()
        assertEquals(2, dropbox.lists, "one for send, one for the sweep, which stops after the first chapter")
    }

    // ---- Run 5: the sender's row line ----

    @Test fun `a chapter that was sent reads as sent`() = runTest {
        prepare("a.xhtml")
        val q = queue()
        assertNull(q.lineOf(idOf("a.xhtml"), settings, "acct-1"))
        q.send(idOf("a.xhtml"), settings)
        assertEquals(DropboxSendLine.Sent, q.lineOf(idOf("a.xhtml"), settings, "acct-1"))
    }

    @Test fun `a chapter Dropbox already holds reads as sent`() = runTest {
        prepare("a.xhtml")
        queue().send(idOf("a.xhtml"), settings)
        val again = queue()
        assertEquals(DropboxSendState.AlreadyInDropbox, again.send(idOf("a.xhtml"), settings))
        assertEquals(DropboxSendLine.Sent, again.lineOf(idOf("a.xhtml"), settings, "acct-1"))
    }

    @Test fun `a chapter waiting for an unmetered network reads as waiting for Wi-Fi`() = runTest {
        prepare("a.xhtml")
        net.unmetered = false
        val q = queue()
        assertEquals(DropboxSendState.WaitingForWifi, q.send(idOf("a.xhtml"), settings))
        assertEquals(DropboxSendLine.WaitsForWifi, q.lineOf(idOf("a.xhtml"), settings, "acct-1"))
    }

    @Test fun `a full Dropbox reads as full for the chapter that met it`() = runTest {
        prepare("a.xhtml")
        dropbox.failPut = { DropboxPutResult.Full }
        val q = queue()
        assertEquals(DropboxSendState.PausedFull, q.send(idOf("a.xhtml"), settings))
        assertEquals(DropboxSendLine.Full, q.lineOf(idOf("a.xhtml"), settings, "acct-1"))
    }

    @Test fun `sending turned off leaves no line`() = runTest {
        prepare("a.xhtml")
        val q = queue()
        q.send(idOf("a.xhtml"), settings)
        prefs.sendEnabled = false
        assertNull(q.lineOf(idOf("a.xhtml"), settings, "acct-1"))
    }

    @Test fun `a sent chapter still reads as sent after a restart and not after it is forgotten`() = runTest {
        prepare("a.xhtml")
        val file = outbox / "sent.txt"
        queue(sentFile = file).send(idOf("a.xhtml"), settings)
        val restarted = queue(sentFile = file)
        assertEquals(DropboxSendLine.Sent, restarted.lineOf(idOf("a.xhtml"), settings, "acct-1"))
        restarted.forgetChapter(idOf("a.xhtml"))
        assertNull(queue(sentFile = file).lineOf(idOf("a.xhtml"), settings, "acct-1"))
    }

    @Test fun `a sent entry belongs to its Dropbox account and another account sees none`() = runTest {
        prepare("a.xhtml")
        val file = outbox / "sent.txt"
        queue(sentFile = file, account = "acct-1").send(idOf("a.xhtml"), settings)
        assertEquals(DropboxSendLine.Sent, queue(sentFile = file).lineOf(idOf("a.xhtml"), settings, "acct-1"))
        assertNull(queue(sentFile = file).lineOf(idOf("a.xhtml"), settings, "acct-2"))
        assertNull(queue(sentFile = file).lineOf(idOf("a.xhtml"), settings, null))
    }

    @Test fun `an older entry without an account is ignored`() = runTest {
        prepare("a.xhtml")
        val file = outbox / "sent.txt"
        val probe = queue(sentFile = null)
        probe.send(idOf("a.xhtml"), settings)
        // The old file held the bare outbox name of the chapter.
        file.writeBytes(("dropbox_book-1_" + archive.relativePath("a.xhtml", settings).replace('/', '_')).encodeToByteArray())
        assertNull(queue(sentFile = file).lineOf(idOf("a.xhtml"), settings, "acct-1"))
    }

    @Test fun `the sent file is replaced whole and a failed write leaves the old one and logs`() = runTest {
        prepare("a.xhtml"); prepare("b.xhtml")
        val file = outbox / "sent.txt"
        queue(sentFile = file).send(idOf("a.xhtml"), settings)
        val before = file.readBytes().decodeToString()
        // The temp file cannot be written (a directory sits on its name): a direct overwrite would not notice.
        (outbox / "sent.txt.tmp").mkdirs()
        val q = queue(sentFile = file)
        q.send(idOf("b.xhtml"), settings)
        assertEquals(before, file.readBytes().decodeToString(), "the old file is untouched")
        assertTrue(errors.isNotEmpty(), "the failure is logged")
        // Memory agrees with the disk: after the failed write b is not remembered as sent.
        assertNull(queue(sentFile = file).lineOf(idOf("b.xhtml"), settings, "acct-1"))
        assertEquals(DropboxSendLine.Sent, queue(sentFile = file).lineOf(idOf("a.xhtml"), settings, "acct-1"))
    }

    @Test fun `deleting a chapter forgets that it was sent so a re-prepared one is not shown as sent`() = runTest {
        prepare("a.xhtml"); prepare("b.xhtml")
        val file = outbox / "sent.txt"
        val q = queue(sentFile = file)
        q.send(idOf("a.xhtml"), settings); q.send(idOf("b.xhtml"), settings)
        q.forgetChapter(idOf("a.xhtml"))
        assertNull(q.lineOf(idOf("a.xhtml"), settings, "acct-1"))
        assertEquals(DropboxSendLine.Sent, q.lineOf(idOf("b.xhtml"), settings, "acct-1"))
        assertNull(queue(sentFile = file).lineOf(idOf("a.xhtml"), settings, "acct-1"))
    }

    @Test fun `deleting a book or everything forgets what was sent`() = runTest {
        prepare("a.xhtml"); prepare("b.xhtml")
        val other = PreparedChapterId("book-2", LOCAL_SERVER_ID, "a.xhtml")
        store.begin(other, settings, listOf("d".repeat(64)))
        store.add(other, "d".repeat(64), sound, sound.length())
        store.markComplete(other)
        val file = outbox / "sent.txt"
        val q = queue(sentFile = file)
        q.send(idOf("a.xhtml"), settings); q.send(idOf("b.xhtml"), settings); q.send(other, settings)
        q.forgetBook("book-1")
        assertNull(q.lineOf(idOf("a.xhtml"), settings, "acct-1"))
        assertNull(q.lineOf(idOf("b.xhtml"), settings, "acct-1"))
        assertEquals(DropboxSendLine.Sent, queue(sentFile = file).lineOf(other, settings, "acct-1"))
        q.forgetAll()
        assertNull(queue(sentFile = file).lineOf(other, settings, "acct-1"))
    }

    @Test fun `deleting a book does not forget another book whose id starts with it`() = runTest {
        prepare("a.xhtml")
        val longer = PreparedChapterId("book-1_2", LOCAL_SERVER_ID, "a.xhtml")
        store.begin(longer, settings, listOf("e".repeat(64)))
        store.add(longer, "e".repeat(64), sound, sound.length())
        store.markComplete(longer)
        val file = outbox / "sent.txt"
        val q = queue(sentFile = file)
        q.send(idOf("a.xhtml"), settings); q.send(longer, settings)
        q.forgetBook("book-1")
        assertNull(q.lineOf(idOf("a.xhtml"), settings, "acct-1"))
        assertEquals(DropboxSendLine.Sent, q.lineOf(longer, settings, "acct-1"))
        assertEquals(DropboxSendLine.Sent, queue(sentFile = file).lineOf(longer, settings, "acct-1"))
    }

    @Test fun `each send is recorded under the account it started with`() = runTest {
        prepare("a.xhtml"); prepare("b.xhtml")
        val file = outbox / "sent.txt"
        var who: String? = "acct-1"
        val q = queue(sentFile = file, accountNow = { who })
        q.send(idOf("a.xhtml"), settings)
        who = "acct-2"
        q.send(idOf("b.xhtml"), settings)
        val fresh = queue(sentFile = file)
        assertEquals(DropboxSendLine.Sent, fresh.lineOf(idOf("a.xhtml"), settings, "acct-1"))
        assertNull(fresh.lineOf(idOf("a.xhtml"), settings, "acct-2"))
        assertEquals(DropboxSendLine.Sent, fresh.lineOf(idOf("b.xhtml"), settings, "acct-2"))
        assertNull(fresh.lineOf(idOf("b.xhtml"), settings, "acct-1"))
    }

    @Test fun `an account switch during a send records nothing under either account`() = runTest {
        prepare("a.xhtml")
        val file = outbox / "sent.txt"
        var who: String? = "acct-1"
        dropbox.failPut = { who = "acct-2"; null }
        assertEquals(DropboxSendState.Sent, queue(sentFile = file, accountNow = { who }).send(idOf("a.xhtml"), settings))
        val fresh = queue(sentFile = file)
        assertNull(fresh.lineOf(idOf("a.xhtml"), settings, "acct-1"))
        assertNull(fresh.lineOf(idOf("a.xhtml"), settings, "acct-2"))
        assertTrue(errors.any { "account" in it }, "the skipped record is logged: $errors")
    }

    @Test fun `a send that finishes with no account is logged and not recorded`() = runTest {
        prepare("a.xhtml")
        val file = outbox / "sent.txt"
        assertEquals(DropboxSendState.Sent, queue(sentFile = file, account = null).send(idOf("a.xhtml"), settings))
        assertTrue(errors.any { "account" in it }, "$errors")
        assertNull(queue(sentFile = file).lineOf(idOf("a.xhtml"), settings, "acct-1"))
    }

    @Test fun `a chapter sent before a restart shows as sent once the account is known`() = runTest {
        prepare("a.xhtml")
        val file = outbox / "sent.txt"
        queue(sentFile = file).send(idOf("a.xhtml"), settings)
        val restarted = queue(sentFile = file)
        assertNull(restarted.lineOf(idOf("a.xhtml"), settings, null), "no account yet")
        assertEquals(DropboxSendLine.Sent, restarted.lineOf(idOf("a.xhtml"), settings, "acct-1"))
    }
}
