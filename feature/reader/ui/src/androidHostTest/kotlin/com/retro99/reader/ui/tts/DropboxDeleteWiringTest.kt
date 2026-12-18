package com.retro99.reader.ui.tts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.retro99.preferences.testing.InMemoryPreferences
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Deleting prepared audio must make the core tell both Dropbox queues: the receiver holds the chapter (so Dropbox does not
 * hand it back) and the sender forgets that it was sent. The core has many collaborators this path never touches; they are
 * allocated without a constructor, so a call on one that is used fails loudly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DropboxDeleteWiringTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val directory = TtsModelDirectory(context)
    private val prepared = TtsPreparedAudioStore(context)
    private val settings = PreparedVoiceSettings("af_heart", "v1", 1f, 1f)
    private val fs = FileSystem.SYSTEM
    private val sentFile = directory.path / "dropbox_sent.txt"

    private val sink = object : DropboxPreparedSink {
        override suspend fun list(folder: String) = DropboxPreparedFolder.Absent
        override suspend fun readSidecar(path: String) = DropboxSidecarRead.Absent
        override suspend fun put(path: String, bytes: ByteArray) = DropboxPutResult.Ok
        override suspend fun delete(path: String) = DropboxPutResult.Ok
    }
    private val source = object : DropboxPreparedSource {
        override suspend fun list(folder: String) = DropboxPreparedFolder.Absent
        override suspend fun readSidecar(path: String) = DropboxSidecarRead.Absent
        override suspend fun fetch(path: String, destination: Path, maxBytes: Long) = DropboxFetchResult.Unavailable
    }
    private val books = object : DropboxSendBooks, DropboxReceiveBooks {
        override suspend fun facts(id: PreparedChapterId): DropboxSendBookFacts? = null
        override suspend fun receiveFacts(bookId: String): DropboxReceiveBookFacts? = null
    }

    private inline fun <reified T : Any> unused(): T {
        val type = T::class.java
        if (type.isInterface) {
            return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ -> error("unexpected call ${method.name}") } as T
        }
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, type) as T
    }

    private val core = TtsPreparedChapterBackupCore(
        directory = directory,
        preparedStore = { prepared.store },
        audioCache = unused(),
        audioGenerator = unused(),
        writes = TtsPreparedChapterWriteCoordinator(),
        readAloudEngine = unused(),
        getReaderSettingsUseCase = unused(),
        transfers = unused(),
        account = unused(),
        network = unused(),
        analytics = unused(),
        dropbox = DropboxPreparedSendWiring(sink, books, PreferencesDropboxSendSettings(InMemoryPreferences()), source, books),
    )

    private fun id(book: String) = PreparedChapterId(book, "local", "a.xhtml")

    private fun sentName(book: String) = "dropbox_${book}_${TtsPreparedChapterArchive().relativePath("a.xhtml", settings)}".replace('/', '_')

    /** A complete prepared chapter on the device and its entry in the sent file. */
    private fun prepareSent(book: String) {
        val sound = (System.getProperty("java.io.tmpdir") ?: ".").toPath() / "wiring-$book.m4a"
        fs.write(sound) { write(ByteArray(900) { 5 }) }
        val key = "ab".repeat(32)
        val chapter = id(book)
        prepared.store.begin(chapter, settings, listOf(key))
        prepared.store.add(chapter, key, sound, 900L)
        prepared.store.markComplete(chapter)
        val old = if (fs.exists(sentFile)) fs.read(sentFile) { readUtf8() } + "\n" else ""
        fs.write(sentFile) { writeUtf8(old + "acct|" + sentName(book)) }
    }

    private fun sent() = fs.read(sentFile) { readUtf8() }

    private fun held(): String {
        val dir = directory.path / "tts-prepared-dropbox-state"
        return if (!fs.exists(dir)) "" else fs.list(dir).joinToString("\n") { runCatching { fs.read(it) { readUtf8() } }.getOrDefault("") }
    }

    @Test fun `deleting one chapter holds it for the receiver and forgets that it was sent`() {
        prepareSent("book-1"); prepareSent("book-2")
        core.deleteLocal(id("book-1"))
        assertTrue("book-1" in held(), held())
        assertFalse(sentName("book-1") in sent(), sent())
        assertTrue(sentName("book-2") in sent(), "another book's entry stays")
    }

    @Test fun `deleting all local audio holds everything and forgets everything sent`() {
        prepareSent("book-1"); prepareSent("book-2")
        core.deleteAllLocal()
        assertTrue("book-1" in held() && "book-2" in held(), held())
        assertEquals("", sent().trim())
    }

    @Test fun `deleting a book holds it for the receiver and forgets only its sent entries`() {
        prepareSent("book-1"); prepareSent("book-2")
        core.holdDropboxBook("book-1")
        assertTrue("book-1" in held(), held())
        assertFalse("book-2" in held(), held())
        assertFalse(sentName("book-1") in sent(), sent())
        assertTrue(sentName("book-2") in sent(), sent())
    }

    @Test fun `deleting all audio from Settings holds everything and forgets everything sent`() {
        prepareSent("book-1"); prepareSent("book-2")
        core.holdDropboxAll()
        assertTrue("book-1" in held() && "book-2" in held(), held())
        assertEquals("", sent().trim())
    }
}
