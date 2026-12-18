package com.retro99.books.data.transfer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import platform.posix.usleep
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0247: a kept-download copy cut off mid-way leaves a `.part` in the library; the startup sweep removes it, as on Android. */
@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
class IosBookFileTransferFileStoreTest {
    private val fileManager = NSFileManager.defaultManager
    private val library = (NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String) + "/library"

    @Test
    fun theStartupSweepRemovesLeftoverPartCopiesAndKeepsBooks() = runTest {
        fileManager.createDirectoryAtPath(library, withIntermediateDirectories = true, attributes = null, error = null)
        val part = "$library/sweep-test_epub.epub.part"
        val partFolder = "$library/sweep-test_audio.m4b.part"
        val book = "$library/sweep-test_kept.epub"
        fileManager.createFileAtPath(part, contents = null, attributes = null)
        fileManager.createDirectoryAtPath(partFolder, withIntermediateDirectories = true, attributes = null, error = null)
        fileManager.createFileAtPath(book, contents = null, attributes = null)
        try {
            IosBookFileTransferFileStore().deleteStaleParts()

            assertFalse(fileManager.fileExistsAtPath(part), "A leftover .part copy is still in the library")
            assertFalse(fileManager.fileExistsAtPath(partFolder), "A leftover .part folder is still in the library")
            assertTrue(fileManager.fileExistsAtPath(book), "The sweep removed a book")
        } finally {
            listOf(part, partFolder, book).forEach { fileManager.removeItemAtPath(it, error = null) }
        }
    }

    @Test
    fun theStartupSweepLeavesThePartCopyOfAMoveThatIsRunning() = runTest {
        // QA-BUG-0323: a move that starts within moments of launch must not lose its temp copy to the sweep.
        fileManager.createDirectoryAtPath(library, withIntermediateDirectories = true, attributes = null, error = null)
        val running = "$library/sweep-test_running.epub.part"
        fileManager.createFileAtPath(running, contents = null, attributes = null)
        RunningPartCopies.add(running)
        try {
            IosBookFileTransferFileStore().deleteStaleParts()

            assertTrue(fileManager.fileExistsAtPath(running), "The sweep deleted the part copy of a running move")
        } finally {
            RunningPartCopies.remove(running)
            fileManager.removeItemAtPath(running, error = null)
        }
    }

    @Test
    fun aMoveThatRegistersWhileTheSweepIsBetweenItsCheckAndItsDeleteKeepsItsCopy() = runTest {
        // QA-BUG-0323 review: the sweep checked the registry, then deleted later; a move registering in between lost its copy.
        fileManager.createDirectoryAtPath(library, withIntermediateDirectories = true, attributes = null, error = null)
        val part = "$library/sweep-test_race.epub.part"
        fileManager.createFileAtPath(part, contents = null, attributes = null)
        val scope = CoroutineScope(Dispatchers.Default)
        var move: kotlinx.coroutines.Job? = null
        try {
            IosBookFileTransferFileStore().sweepStaleParts { path ->
                if (path != part) return@sweepStaleParts
                move = scope.launch {
                    RunningPartCopies.add(part)
                    fileManager.createFileAtPath(part, contents = null, attributes = null)
                }
                usleep(300_000u)
            }
            move?.join()

            assertTrue(fileManager.fileExistsAtPath(part), "The sweep deleted the part copy of a move that registered during it")
        } finally {
            RunningPartCopies.remove(part)
            fileManager.removeItemAtPath(part, error = null)
        }
    }

    @Test
    fun theSweepsDeleteDoesNotHoldTheLockAMoveRegistersUnder() = runTest {
        // QA-BUG-0338: a long delete used to run under the registry lock and block move registration for its whole length.
        fileManager.createDirectoryAtPath(library, withIntermediateDirectories = true, attributes = null, error = null)
        val part = "$library/sweep-test_lock.epub.part"
        val other = "$library/sweep-test_lock-other.epub.part"
        fileManager.createFileAtPath(part, contents = null, attributes = null)
        val scope = CoroutineScope(Dispatchers.Default)
        var registeredWhileDeleting = false
        try {
            IosBookFileTransferFileStore().sweepStaleParts { path ->
                if (path != part) return@sweepStaleParts
                val registered = scope.launch { RunningPartCopies.add(other); registeredWhileDeleting = true }
                usleep(300_000u)
                assertTrue(registeredWhileDeleting, "A move could not register while the sweep was deleting")
                registered.cancel()
            }
        } finally {
            RunningPartCopies.remove(other)
            fileManager.removeItemAtPath(part, error = null)
        }
    }

    @Test
    fun theSweepSparesARunningMoveWhoseRegisteredPathIsWrittenDifferently() = runTest {
        fileManager.createDirectoryAtPath(library, withIntermediateDirectories = true, attributes = null, error = null)
        val part = "$library/sweep-test_norm.epub.part"
        val written = "$library/./sweep-test_norm.epub.part"
        fileManager.createFileAtPath(part, contents = null, attributes = null)
        RunningPartCopies.add(written)
        try {
            IosBookFileTransferFileStore().deleteStaleParts()

            assertTrue(fileManager.fileExistsAtPath(part), "The sweep deleted a running part copy registered under another spelling of its path")
        } finally {
            RunningPartCopies.remove(written)
            fileManager.removeItemAtPath(part, error = null)
        }
    }
}
