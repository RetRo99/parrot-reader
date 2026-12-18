package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookKind
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath

/** What an export leaves on disk and how a second export follows a cancelled one. */
class ChapterAudioExportFilesTest {

    private val directory: File = Files.createTempDirectory("chapter-export-files").toFile()
    private val encoder = TtsPreparedAudioEncoder { wav, output ->
        wav.toFile().copyTo(output.toFile())
        PreparedAudioEncoding.Success(output, 1_000)
    }

    // Host tests have no main looper: a late coroutine of an earlier test that dispatches to Dispatchers.Main would
    // throw into whichever runTest is active. Supplying a Main here makes such a dispatch harmless.
    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        directory.deleteRecursively()
    }

    private fun leftover(name: String): File = File(directory, "chapter-exports/$name").apply {
        mkdirs()
        File(this, "chapter.wav").writeBytes(byteArrayOf(1, 2, 3))
        File(this, "Old chapter.m4a").writeBytes(byteArrayOf(4))
    }

    @Test
    fun `an export starts by deleting what a killed export left, however recent`() = runTest {
        val killed = leftover("111")
        val another = leftover("222")

        val file = renderChapterAudioExport(directory.toOkioPath(), "Chapter", encoder) { it.toFile().writeBytes(byteArrayOf(9)) }

        assertFalse(killed.exists(), "a leftover from a killed export is gone")
        assertFalse(another.exists())
        assertTrue(file.toFile().exists(), "the export in progress is not touched")
        assertEquals(listOf(file.name), File(directory, "chapter-exports").walkTopDown().filter { it.isFile }.map { it.name }.toList())
    }

    @Test
    fun `closing the finished export deletes its file and folder`() = runTest {
        val file = renderChapterAudioExport(directory.toOkioPath(), "Chapter", encoder) { it.toFile().writeBytes(byteArrayOf(9)) }
        assertTrue(file.toFile().exists())

        discardChapterAudioExport(file)

        assertFalse(file.toFile().exists())
        assertFalse(file.parent!!.toFile().exists(), "its own folder goes too")
        assertTrue(File(directory, "chapter-exports").exists(), "the shared folder stays")
    }

    @Test
    fun `discarding never reaches a file outside the export folders`() {
        val other = File(directory, "keep/Notes.m4a").apply { parentFile.mkdirs(); writeBytes(byteArrayOf(1)) }

        discardChapterAudioExport(other.toOkioPath())

        assertTrue(other.exists())
    }

    @Test
    fun `an export started after a cancel waits for the old one to unwind and then runs`() = runTest {
        val jobs = ChapterAudioExportJobs(backgroundScope)
        val events = mutableListOf<String>()
        jobs.start {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    delay(100)
                    events += "old unwound"
                }
            }
        }
        runCurrent()

        jobs.cancel()
        jobs.start { events += "new started" }
        advanceTimeBy(200)
        runCurrent()

        assertEquals(listOf("old unwound", "new started"), events)
    }

    @OptIn(DelicateCoroutinesApi::class)
    @Test
    fun `a stray coroutine of another test reaching the main dispatcher does not fail these tests`() = runTest {
        // runTest reports an uncaught exception of ANY coroutine in the JVM that happens while it runs. Full run
        // c6b51c12a: a leftover coroutine dispatched to the unset Dispatchers.Main during "only the newest export...".
        GlobalScope.launch(Dispatchers.Default) { delay(50); withContext(Dispatchers.Main) {} }
        withContext(Dispatchers.Default) { delay(400) }
    }

    @Test
    fun `only the newest export may report progress`() = runTest {
        val jobs = ChapterAudioExportJobs(backgroundScope)
        var first = 0
        var second = 0
        jobs.start { first = it }
        runCurrent()
        jobs.cancel()
        jobs.start { second = it }
        runCurrent()

        assertFalse(jobs.isLatest(first), "the cancelled export no longer reports")
        assertTrue(jobs.isLatest(second))
    }

    @Test
    fun `export is allowed for an epub in read-aloud mode whether or not it is playing`() {
        // Device check 2026-11-17: Kokoro export beside live Kokoro read-aloud, no stall, so playing is no input.
        assertTrue(canExportChapterAudio(isTtsReadAloud = true, bookKind = BookKind.EPUB))
        assertFalse(canExportChapterAudio(isTtsReadAloud = false, bookKind = BookKind.EPUB))
        assertFalse(canExportChapterAudio(isTtsReadAloud = true, bookKind = BookKind.PDF))
    }
}
