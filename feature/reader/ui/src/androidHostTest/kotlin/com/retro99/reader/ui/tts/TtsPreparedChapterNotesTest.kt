package com.retro99.reader.ui.tts

import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TtsPreparedChapterNotesTest {
    private val root = Files.createTempDirectory("prepared-notes").toFile()
    private val source = File(root.parentFile, "${root.name}-audio.m4a").apply { writeBytes(ByteArray(128) { 3 }) }
    private var clock = 1_000_000L
    private val store = TtsPreparedStore(root, { clock })
    private val id = PreparedChapterId("book", "server", "chapter.xhtml")
    private val settings = PreparedVoiceSettings("system", null, 1f, 1f)
    private val key = TtsAudioCacheStore(root.toOkioPath()).key("system", null, 1f, 1f, "A sentence.")

    @AfterTest fun cleanup() {
        root.deleteRecursively()
        source.delete()
    }

    @Test fun `read live note survives reopen and store scans without entering chapter archive`() {
        complete(store, id, settings)
        store.setReadLive(id, true)

        val reopened = TtsPreparedStore(root, { clock })
        assertTrue(reopened.readLive(id))
        assertFalse(reopened.isFromCloud(id))
        reopened.totalSize()
        assertTrue(File(root, "chapter-notes.json").isFile)

        val zip = File(root.parentFile, "${root.name}-chapter.zip")
        try {
            val packed = assertIs<PreparedArchiveResult.Packed>(
                TtsPreparedChapterArchive().pack(reopened.chapterFolder(id).toOkioPath(), zip.toOkioPath()),
            )
            ZipFile(packed.file.toFile()).use { archive ->
                assertEquals(setOf("manifest.json", "$key.m4a"), archive.entries().asSequence().map { it.name }.toSet())
            }
        } finally {
            zip.delete()
        }
    }

    @Test fun `preparing again forgets the old chapter choice`() {
        complete(store, id, settings)
        store.setReadLive(id, true)
        clock++

        store.begin(id, settings.copy(voiceId = "other"), listOf(key))

        assertFalse(store.readLive(id))
    }

    @Test fun `installing a cloud chapter clears the saved voice choice and marks its origin`() {
        complete(store, id, settings)
        store.setReadLive(id, false)
        val installedAt = clock + 1
        val staged = Files.createTempDirectory(root.parentFile.toPath(), "prepared-notes-install-").toFile()
        try {
            File(staged, "$key.m4a").writeBytes(source.readBytes())
            val manifest = PreparedChapterManifest(
                bookId = id.bookId,
                serverId = id.serverId,
                chapterHref = id.chapterHref,
                voiceId = settings.voiceId,
                modelVersion = settings.modelVersion,
                rate = settings.rate,
                pitch = settings.pitch,
                createdTimeMs = installedAt,
                sentences = listOf(PreparedSentenceEntry(key, 500, source.length())),
                complete = true,
                totalBytes = source.length(),
            )
            File(staged, "manifest.json").writeText(Json { encodeDefaults = true }.encodeToString(manifest))

            store.installVerified(id, settings, listOf(key), manifest, staged.toOkioPath())

            assertTrue(store.readLive(id))
            assertTrue(store.isFromCloud(id))
        } finally {
            staged.deleteRecursively()
        }
    }

    @Test fun `delete forgets the chapter note`() = forgetAfter { store.delete(id) }

    @Test fun `book deletion forgets the chapter note`() = forgetAfter { store.deleteBook(id.bookId) }

    @Test fun `delete all forgets the chapter note`() = forgetAfter { store.deleteAll() }

    @Test fun `eviction forgets the chapter note`() = forgetAfter {
        store.markPreparedAutomatically(id)
        store.enforceLimit(active = id.copy(chapterHref = "other.xhtml"), maxBytes = 0)
    }

    private fun forgetAfter(remove: () -> Unit) {
        complete(store, id, settings)
        store.setReadLive(id, true)
        remove()
        store.begin(id, settings, listOf(key))
        assertFalse(store.readLive(id))
    }

    private fun complete(store: TtsPreparedStore, id: PreparedChapterId, settings: PreparedVoiceSettings) {
        store.begin(id, settings, listOf(key))
        store.add(id, key, source, 500)
        store.markComplete(id)
    }
}
