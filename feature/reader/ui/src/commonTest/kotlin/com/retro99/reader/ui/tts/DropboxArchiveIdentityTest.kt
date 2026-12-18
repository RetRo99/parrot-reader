package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.assertIs

/** The Dropbox identity mode: book key + chapter href, because a local-import book id differs per device. */
class DropboxArchiveIdentityTest {
    private val root = createTestDirectory("dropbox-identity")
    private val archive = TtsPreparedChapterArchive()
    private val sender = PreparedChapterId("phone-book-id", "local", "chapter-1.xhtml")
    private val key = "1".repeat(64)

    @AfterTest fun cleanup() { root.deleteTestTree() }

    private fun packed(): Path {
        val folder = root / "store"
        systemFileSystem.createDirectories(folder)
        (folder / "manifest.json").writeBytes(
            Json.encodeToString(
                PreparedChapterManifest(
                    bookId = sender.bookId, serverId = sender.serverId, chapterHref = sender.chapterHref,
                    voiceId = "system", modelVersion = null, rate = 1f, pitch = 1f, createdTimeMs = 1,
                    sentences = listOf(PreparedSentenceEntry(key, durationMs = 1_000, bytes = 100)),
                    complete = true, totalBytes = 100,
                ),
            ).encodeToByteArray(),
        )
        (folder / "$key.m4a").writeBytes(ByteArray(100) { 7 })
        return assertIs<PreparedArchiveResult.Packed>(archive.pack(folder, root / "c.zip")).file
    }

    @Test fun `a different device book id is accepted in book key mode`() {
        val tablet = PreparedChapterId("tablet-book-id", null, sender.chapterHref)
        val result = archive.unpack(packed(), tablet, root / "in", PreparedArchiveIdentity.BOOK_KEY_AND_HREF)
        assertIs<PreparedArchiveResult.Installed>(result)
    }

    @Test fun `a different href is rejected in book key mode`() {
        val tablet = PreparedChapterId("tablet-book-id", null, "chapter-2.xhtml")
        assertEquals(
            PreparedArchiveResult.Rejected(PreparedArchiveRejection.IDENTITY_MISMATCH),
            archive.unpack(packed(), tablet, root / "in", PreparedArchiveIdentity.BOOK_KEY_AND_HREF),
        )
    }

    @Test fun `the Parrot Cloud mode still rejects a different book id`() {
        val tablet = PreparedChapterId("tablet-book-id", null, sender.chapterHref)
        assertEquals(
            PreparedArchiveResult.Rejected(PreparedArchiveRejection.IDENTITY_MISMATCH),
            archive.unpack(packed(), tablet, root / "in"),
        )
    }

    private fun manifestFor(bookId: String, serverId: String?, created: Long, lastUsed: Long?) = PreparedChapterManifest(
        bookId = bookId, serverId = serverId, chapterHref = sender.chapterHref,
        voiceId = "system", modelVersion = null, rate = 1f, pitch = 1f, createdTimeMs = created,
        sentences = listOf(PreparedSentenceEntry(key, durationMs = 1_000, bytes = 100)),
        complete = true, totalBytes = 100, lastUsedTimeMs = lastUsed,
    )

    private fun packedFor(name: String, manifest: PreparedChapterManifest, forDropbox: Boolean): ByteArray {
        val folder = root / name
        systemFileSystem.createDirectories(folder)
        (folder / "manifest.json").writeBytes(Json.encodeToString(manifest).encodeToByteArray())
        (folder / "$key.m4a").writeBytes(ByteArray(100) { 7 })
        val file = assertIs<PreparedArchiveResult.Packed>(archive.pack(folder, root / "$name.zip", forDropbox)).file
        return systemFileSystem.read(file) { readByteArray() }
    }

    @Test fun `listening to a chapter does not change its Dropbox archive`() {
        val before = packedFor("a", manifestFor("book-1", "srv", created = 5, lastUsed = null), forDropbox = true)
        val after = packedFor("b", manifestFor("book-1", "srv", created = 5, lastUsed = 99_999), forDropbox = true)
        assertContentEquals(before, after)
        assertEquals(dropboxContentHash(before), dropboxContentHash(after))
    }

    @Test fun `two devices with different book ids pack the same Dropbox archive`() {
        val phone = packedFor("a", manifestFor("phone-id", "srv-1", created = 5, lastUsed = 7), forDropbox = true)
        val tablet = packedFor("b", manifestFor("tablet-id", null, created = 123, lastUsed = null), forDropbox = true)
        assertContentEquals(phone, tablet)
    }

    @Test fun `the Dropbox archive's normalised manifest unpacks in book key mode`() {
        val bytes = packedFor("a", manifestFor("phone-id", "srv-1", created = 5, lastUsed = 7), forDropbox = true)
        val file = root / "n.zip"
        file.writeBytes(bytes)
        val tablet = PreparedChapterId("tablet-book-id", null, sender.chapterHref)
        assertIs<PreparedArchiveResult.Installed>(archive.unpack(file, tablet, root / "in2", PreparedArchiveIdentity.BOOK_KEY_AND_HREF))
    }

    @Test fun `Parrot Cloud packing keeps the device identity and times`() {
        val bytes = packedFor("a", manifestFor("phone-id", "srv-1", created = 5, lastUsed = 7), forDropbox = false)
        val text = bytes.decodeToString()
        assertTrue("phone-id" in text && "srv-1" in text)
        val other = packedFor("b", manifestFor("tablet-id", null, created = 6, lastUsed = null), forDropbox = false)
        assertNotEquals(bytes.toList(), other.toList())
    }
}
