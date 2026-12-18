package com.retro99.books.data

import android.content.ContextWrapper
import com.retro99.books.data.transfer.AndroidBookFileTransferFileStore
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A library audiobook is a folder of tracks on a real Android file store. */
class AndroidAudiobookFolderDiskTest {

    private val root: File = Files.createTempDirectory("android-audiobook").toFile()
    private val filesDir = File(root, "files").apply { mkdirs() }
    private val store = AndroidBookFileTransferFileStore(TestContext(File(root, "cache"), filesDir))

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `the audiobook folder sits beside the book's files`() {
        assertEquals(File(filesDir, "library/book-1_audiobook").absolutePath, store.libraryFolderPath("book-1", "audiobook"))
    }

    @Test
    fun `delete removes an audiobook folder with its tracks`() = runTest {
        // Given
        val folder = File(store.libraryFolderPath("book-1", "audiobook")).apply { mkdirs() }
        File(folder, "0001.mp3").writeBytes(byteArrayOf(1))
        File(folder, "0002.m4a").writeBytes(byteArrayOf(2))

        // When
        val deleted = store.delete(folder.absolutePath)

        // Then
        assertTrue(deleted)
        assertFalse(folder.exists())
    }

    private class TestContext(
        private val cache: File,
        private val files: File,
    ) : ContextWrapper(null) {
        override fun getCacheDir(): File = cache
        override fun getFilesDir(): File = files
    }
}
