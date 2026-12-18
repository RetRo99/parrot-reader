package com.retro99.reader.ui.tts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** Deleting prepared audio on Android must tell the Dropbox receiver first, while the chapters are still there to be held. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidPreparedAudioStorageDropboxHoldTest {
    private val prepared = TtsPreparedAudioStore(ApplicationProvider.getApplicationContext<Context>())
    private val settings = PreparedVoiceSettings("af_heart", "v1", 1f, 1f)
    private val calls = mutableListOf<String>()

    private val holds = object : DropboxDeleteHolds {
        override fun holdDropboxBook(bookId: String) { calls += "book:$bookId:${chaptersOnDevice()}" }
        override fun holdDropboxAll() { calls += "all:${chaptersOnDevice()}" }
    }

    private val storage = object : AndroidPreparedAudioStorage(prepared, TtsPreparedChapterWriteCoordinator()) {
        override fun backup(): DropboxDeleteHolds = holds
        override fun queue(): TtsChapterAudioQueue? = null
    }

    private fun chaptersOnDevice() = prepared.store.completeChapters().size

    private fun prepareChapter(bookId: String) {
        val store = prepared.store
        val id = PreparedChapterId(bookId, "local", "a.xhtml")
        val sound = FileSystem.SYSTEM.let { fs ->
            val dir = (System.getProperty("java.io.tmpdir") ?: ".").toPath()
            (dir / "hold-test-$bookId.m4a").also { fs.write(it) { write(ByteArray(900) { 5 }) } }
        }
        val key = "ab".repeat(32)
        store.begin(id, settings, listOf(key))
        store.add(id, key, sound, 900L)
        store.markComplete(id)
    }

    @Test fun `deleting a book holds it for Dropbox before its audio is removed`() = runTest {
        prepareChapter("book-1")

        storage.deleteBook("book-1")

        assertEquals(listOf("book:book-1:1"), calls)
        assertEquals(0, chaptersOnDevice())
    }

    @Test fun `deleting all prepared audio holds everything for Dropbox before it is removed`() = runTest {
        prepareChapter("book-1")
        prepareChapter("book-2")

        storage.deleteAll()

        assertEquals(listOf("all:2"), calls)
        assertEquals(0, chaptersOnDevice())
    }
}
