package com.retro99.reader.ui.tts

import okio.FileHandle
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-0558: a book that is renamed to its fingerprint id keeps the audio prepared under the old id. */
class TtsPreparedStoreRenameBookTest {
    private val root = Files.createTempDirectory("prepared-rename").toFile()
    private val source = File(root.parentFile, "${root.name}-audio.m4a").apply { writeBytes(ByteArray(128) { 3 }) }
    private var clock = 1_000_000L
    private val store = TtsPreparedStore(root, { clock })
    private val settings = PreparedVoiceSettings("system", null, 1f, 1f)
    private val key = TtsAudioCacheStore(root.toOkioPath()).key("system", null, 1f, 1f, "A sentence.")
    private val old = PreparedChapterId("profile-book", "server", "chapter.xhtml")
    private val new = PreparedChapterId("account-book", "server", "chapter.xhtml")

    @AfterTest fun cleanup() {
        root.deleteRecursively()
        source.delete()
    }

    @Test fun `a chapter prepared under the old id plays under the new id and is gone under the old`() {
        complete(old)

        store.renameBook("profile-book", "account-book")

        val moved = assertNotNull(store.playableChapter(new))
        assertEquals("account-book", moved.bookId)
        assertNotNull(store.lookup(new, key))
        assertNull(store.playableChapter(old))
        assertFalse(store.chapterFolder(old).exists())
        assertEquals(1, store.completeChapters().size)
    }

    @Test fun `the move survives a reopened store`() {
        complete(old)

        store.renameBook("profile-book", "account-book")

        assertNotNull(TtsPreparedStore(root, { clock }).playableChapter(new))
    }

    @Test fun `chapter notes and automatic provenance follow the chapter`() {
        complete(old)
        store.setReadLive(old, true)
        store.markPreparedAutomatically(old, 2)

        store.renameBook("profile-book", "account-book")

        assertTrue(store.readLive(new))
        assertTrue(store.isPreparedAutomatically(new))
        assertFalse(store.isPreparedAutomatically(old))
    }

    @Test fun `a chapter both ids have keeps the copy of the new id`() {
        complete(old)
        clock += 10
        complete(new)
        val survivor = assertNotNull(store.playableChapter(new)).createdTimeMs

        store.renameBook("profile-book", "account-book")

        assertEquals(survivor, assertNotNull(store.playableChapter(new)).createdTimeMs)
        assertFalse(store.chapterFolder(old).exists())
        assertEquals(1, store.completeChapters().size)
    }

    @Test fun `another book is left alone and an unknown id changes nothing`() {
        val other = PreparedChapterId("other-book", "server", "chapter.xhtml")
        complete(other)

        store.renameBook("profile-book", "account-book")

        assertNotNull(store.playableChapter(other))
        assertEquals(1, store.completeChapters().size)
    }

    // QA-BUG-0558 round 2: the app can die between any two steps of the rename. Whatever the step, the audio is
    // still there under the new id for a fresh store (the next launch), and a retried rename finishes the job.
    private val secondOld = PreparedChapterId("profile-book", "server", "chapter2.xhtml")
    private val secondNew = PreparedChapterId("account-book", "server", "chapter2.xhtml")

    private fun crashedAt(point: String, nth: Int = 1): TtsPreparedStore {
        complete(old)
        complete(secondOld)
        store.setReadLive(old, true)
        store.markPreparedAutomatically(old, 2)
        var seen = 0
        val dying = TtsPreparedStore(root.toOkioPath(), { root.usableSpace }, { clock }, renameFault = { step ->
            if (step == point && ++seen == nth) throw IllegalStateException("process died after $step")
        })
        assertFailsWith<IllegalStateException> { dying.renameBook("profile-book", "account-book") }
        return dying
    }

    private fun assertEverythingFollowed(reader: TtsPreparedStore) {
        assertNotNull(reader.playableChapter(new))
        assertNotNull(reader.playableChapter(secondNew))
        assertNotNull(reader.lookup(new, key))
        assertNull(reader.playableChapter(old))
        assertNull(reader.playableChapter(secondOld))
        assertEquals(2, reader.completeChapters().size)
        assertTrue(reader.readLive(new))
        assertTrue(reader.isPreparedAutomatically(new))
        assertFalse(reader.isPreparedAutomatically(old))
    }

    @Test fun `a crash after a folder moved and before its manifest is rewritten loses no audio`() {
        crashedAt("moved")
        assertEverythingFollowed(TtsPreparedStore(root, { clock }))
    }

    @Test fun `a crash after the first manifest is rewritten loses no audio`() {
        crashedAt("manifest")
        assertEverythingFollowed(TtsPreparedStore(root, { clock }))
    }

    @Test fun `a crash after the last manifest and before the provenance loses no audio`() {
        crashedAt("manifest", nth = 2)
        assertEverythingFollowed(TtsPreparedStore(root, { clock }))
    }

    @Test fun `a crash after the provenance is rewritten loses no audio`() {
        crashedAt("provenance")
        assertEverythingFollowed(TtsPreparedStore(root, { clock }))
    }

    @Test fun `a crash after the metadata is rewritten loses no audio`() {
        crashedAt("metadata")
        assertEverythingFollowed(TtsPreparedStore(root, { clock }))
    }

    @Test fun `reading the same store after a crash between a move and its manifest keeps the audio`() {
        crashedAt("moved")
        val reader = TtsPreparedStore(root, { clock })
        assertNotNull(reader.playableChapter(new))
        assertNotNull(reader.playableChapter(secondNew))
        reader.renameBook("profile-book", "account-book")
        assertEverythingFollowed(reader)
    }

    @Test fun `the store that failed mid rename still reads the moved chapter and a retry finishes`() {
        val failed = crashedAt("moved")
        assertEquals(2, failed.completeChapters().size)
        failed.renameBook("profile-book", "account-book")
        assertEverythingFollowed(failed)
    }

    @Test fun `a retried rename after a crash finishes the job`() {
        crashedAt("moved")
        val retry = TtsPreparedStore(root, { clock })
        retry.renameBook("profile-book", "account-book")
        assertEverythingFollowed(retry)
        assertEverythingFollowed(TtsPreparedStore(root, { clock }))
    }

    // QA-BUG-0899: a power loss must not leave moved folders with no journal, and a journal that cannot be read
    // must not make the next read delete the moved audio.
    @Test fun `the journal is flushed to storage before the first folder moves`() {
        complete(old)
        val events = mutableListOf<String>()
        val rename = TtsPreparedStore(root.toOkioPath(), { root.usableSpace }, { clock },
            renameFault = { step -> events += step },
            syncFile = { file -> events += "sync:" + file.toFile().readText().take(1) })
        rename.renameBook("profile-book", "account-book")
        assertEquals(listOf("sync:{", "journaled"), events.take(2))
        assertTrue(events.indexOf("sync:{") < events.indexOf("moved"))
    }

    @Test fun `an unreadable journal does not make a read delete the audio that already moved`() {
        crashedAt("moved")
        File(root, "rename-pending.json").writeText("")
        val reader = TtsPreparedStore(root, { clock })
        reader.playableChapter(new)
        reader.completeChapters()
        assertTrue(reader.chapterFolder(new).exists() || reader.chapterFolder(secondNew).exists())
        assertEquals(1, listOf(new, secondNew).count { reader.chapterFolder(it).exists() })
    }


    // Round 5 item 1: BrowserFileSystem.openReadWrite always throws, so a store on a file system with no file handles must still rename.
    private val noHandles = object : ForwardingFileSystem(FileSystem.SYSTEM) {
        override fun openReadWrite(file: Path, mustCreate: Boolean, mustExist: Boolean): FileHandle =
            throw UnsupportedOperationException("No file handles in the browser")
    }

    @Test fun `syncing a file on a file system without file handles does nothing`() {
        val file = File(root, "plain.txt").apply { writeText("x") }
        syncFileOn(noHandles, file.toOkioPath())
    }

    @Test fun `a rename completes on a file system without file handles`() {
        complete(old)
        val rename = TtsPreparedStore(root.toOkioPath(), { root.usableSpace }, { clock }, syncFile = { file -> syncFileOn(noHandles, file) })
        rename.renameBook("profile-book", "account-book")
        assertNotNull(rename.playableChapter(new))
        assertNull(rename.playableChapter(old))
    }

    // Round 5 item 2: the journal's entry, and each folder move, must survive a power loss too.
    @Test fun `the journal and the folder moves are made durable in order`() {
        complete(old)
        complete(secondOld)
        val events = mutableListOf<String>()
        val rename = TtsPreparedStore(root.toOkioPath(), { root.usableSpace }, { clock },
            renameFault = { step -> events += step },
            syncFile = { events += "flush-journal" },
            syncDirectory = { directory -> events += "sync-dir:" + if (directory == root.toOkioPath()) "root" else directory.name })
        rename.renameBook("profile-book", "account-book")
        assertEquals(listOf("flush-journal", "journaled", "sync-dir:root", "moved"), events.take(4))
        val lastMove = events.indexOfLast { it == "moved" }
        val synced = events.drop(lastMove).indexOfFirst { it.startsWith("sync-dir:") }
        assertTrue(synced > 0, "no directory sync after the last folder move: $events")
        assertTrue(events.drop(lastMove).indexOf("provenance") > synced, "the directories must be synced before the journal goes: $events")
        assertTrue(events.drop(lastMove).count { it.startsWith("sync-dir:") && it != "sync-dir:root" } >= 1, "the new book's folder is synced: $events")
    }

    // Round 5 item 3: an unreadable journal is kept through one start so the moved audio survives it, then set aside so broken folders are cleaned again.
    @Test fun `an unreadable journal is set aside at the next start and broken folders are cleaned up then`() {
        crashedAt("moved")
        File(root, "rename-pending.json").writeText("")
        val junk = File(root, "junk-book/junk-chapter").apply { mkdirs() }
        File(junk, "manifest.json").writeText("not json")

        val firstStart = TtsPreparedStore(root, { clock })
        firstStart.completeChapters()
        assertEquals(1, listOf(new, secondNew).count { firstStart.chapterFolder(it).exists() })
        assertTrue(junk.exists(), "the first start keeps every folder the journal might cover")
        assertFalse(File(root, "rename-pending.json").exists())

        val secondStart = TtsPreparedStore(root, { clock })
        secondStart.completeChapters()
        assertFalse(junk.exists(), "the second start cleans up broken folders again")
    }

    private fun complete(id: PreparedChapterId) {
        store.begin(id, settings, listOf(key))
        store.add(id, key, source, 500)
        store.markComplete(id)
    }
}
