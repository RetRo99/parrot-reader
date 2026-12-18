package com.retro99.reader.ui.tts

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath
import okio.Path.Companion.toPath

/** A long chapter export keeps the app alive in the background (QA-BUG-0887): the service starts, follows and stops with it. */
class ChapterExportKeepAliveTest {
    private class Recording : ChapterExportKeepAlive {
        val events = mutableListOf<String>()
        val cancels = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        override val cancelRequests = cancels
        override fun start() { events += "start" }
        override fun update(completed: Int, total: Int) { events += "update $completed/$total" }
        override fun stop() { events += "stop" }
    }

    private val keepAlive = Recording()

    @Test
    fun `an export starts the keep-alive once and stops it when it finishes`() = runTest {
        val jobs = ChapterAudioExportJobs(backgroundScope, keepAlive)

        jobs.start { run -> jobs.progress(run, 1, 4) }
        runCurrent()

        assertEquals(listOf("start", "update 1/4", "stop"), keepAlive.events)
    }

    @Test
    fun `a failed export stops the keep-alive`() = runTest {
        // The view model catches a failure itself; here it escapes, and only the keep-alive is under test.
        val jobs = ChapterAudioExportJobs(CoroutineScope(backgroundScope.coroutineContext + SupervisorJob() + CoroutineExceptionHandler { _, _ -> }), keepAlive)

        jobs.start { error("the encoder failed") }
        runCurrent()

        assertEquals(listOf("start", "stop"), keepAlive.events)
    }

    @Test
    fun `a cancelled export stops the keep-alive`() = runTest {
        val jobs = ChapterAudioExportJobs(backgroundScope, keepAlive)
        jobs.start { awaitCancellation() }
        runCurrent()

        jobs.cancel()
        runCurrent()

        assertEquals(listOf("start", "stop"), keepAlive.events)
    }

    @Test
    fun `an export started over a cancelled one keeps the keep-alive up until the new one ends`() = runTest {
        val jobs = ChapterAudioExportJobs(backgroundScope, keepAlive)
        jobs.start {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { delay(100) }
            }
        }
        runCurrent()

        jobs.cancel()
        jobs.start { run -> jobs.progress(run, 2, 4); delay(50) }
        advanceTimeBy(120)
        runCurrent()

        assertEquals(listOf("start", "update 2/4"), keepAlive.events, "the old export unwound; the new one still runs, so no stop yet")
        advanceTimeBy(100)
        runCurrent()
        assertEquals(listOf("start", "update 2/4", "stop"), keepAlive.events)
    }

    @Test
    fun `a cancelled export's progress is not reported`() = runTest {
        val jobs = ChapterAudioExportJobs(backgroundScope, keepAlive)
        var old = 0
        jobs.start { old = it; awaitCancellation() }
        runCurrent()
        jobs.cancel()
        jobs.start { awaitCancellation() }
        runCurrent()

        jobs.progress(old, 9, 9)

        assertFalse(keepAlive.events.any { it.startsWith("update") })
    }

    @Test
    fun `Cancel in the notification cancels the running export and nothing when none runs`() = runTest {
        var asked = 0
        val jobs = ChapterAudioExportJobs(backgroundScope, keepAlive) { asked++ }
        runCurrent()
        keepAlive.cancels.emit(Unit)
        runCurrent()
        assertEquals(0, asked, "no export runs, so a stale Cancel is ignored")

        jobs.start { awaitCancellation() }
        runCurrent()
        keepAlive.cancels.emit(Unit)
        runCurrent()
        assertEquals(1, asked)
    }

    private val directory: File = Files.createTempDirectory("chapter-export-purge").toFile()

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun `leftovers of a killed export are purged at app start without any export`() {
        File(directory, "chapter-exports/111").apply { mkdirs(); File(this, "chapter.wav").writeBytes(byteArrayOf(1)) }
        File(directory, "chapter-exports/222").apply { mkdirs(); File(this, "A.m4a").writeBytes(byteArrayOf(2)) }
        File(directory, "other/keep.txt").apply { parentFile.mkdirs(); writeBytes(byteArrayOf(3)) }
        File(directory, "chapter-exports").listFiles()!!.forEach { it.setLastModified(0) }

        purgeChapterExportLeftovers(directory.toOkioPath())

        assertEquals(emptyList(), File(directory, "chapter-exports").listFiles()!!.toList())
        assertTrue(File(directory, "other/keep.txt").exists(), "nothing outside the export folder")
    }

    @Test
    fun `purging with no export folder is fine`() {
        purgeChapterExportLeftovers(directory.toOkioPath())

        assertFalse(File(directory, "chapter-exports").exists())
    }

    private val file = "/cache/chapter-exports/1/A.m4a".toPath()

    @Test
    fun `Close while the system copies the file waits for the copy to end`() {
        val guard = ChapterExportSaveGuard()
        val id = guard.beginSave(file)!!

        assertFalse(guard.close(file), "the file is still being copied")
        assertEquals(file, guard.finishSave(id), "the copy ended after Close: the file can go")
        assertEquals(emptySet(), guard.savingFiles)
    }

    @Test
    fun `a copy that ends while the dialog is open keeps the file for Close`() {
        val guard = ChapterExportSaveGuard()
        val id = guard.beginSave(file)!!

        assertNull(guard.finishSave(id), "the dialog is still open: Close deletes it")
        assertEquals(emptySet(), guard.savingFiles)
        assertTrue(guard.close(file))
    }

    @Test
    fun `Close with no save running deletes the file at once`() {
        assertTrue(ChapterExportSaveGuard().close(file))
    }

    @Test
    fun `Close on another export's file deletes it while an earlier copy runs`() {
        val guard = ChapterExportSaveGuard()
        guard.beginSave(file)

        assertTrue(guard.close("/cache/chapter-exports/2/B.m4a".toPath()))
        assertEquals(setOf(file), guard.savingFiles)
    }

    @Test
    fun `the reader going away during a copy leaves the file to the next purge`() {
        val guard = ChapterExportSaveGuard()
        guard.beginSave(file)

        assertFalse(guard.mayDeleteWhenCleared(file))
        assertTrue(ChapterExportSaveGuard().mayDeleteWhenCleared(file))
    }

    @Test
    fun `a new export does not purge the folder a copy is still reading`() = runTest {
        val encoder = TtsPreparedAudioEncoder { wav, output ->
            wav.toFile().copyTo(output.toFile())
            PreparedAudioEncoding.Success(output, 1_000)
        }
        val copying = File(directory, "chapter-exports/111").apply { mkdirs(); File(this, "A.m4a").writeBytes(byteArrayOf(4)) }
        val killed = File(directory, "chapter-exports/222").apply { mkdirs(); File(this, "B.m4a").writeBytes(byteArrayOf(5)) }

        renderChapterAudioExport(directory.toOkioPath(), "Chapter", encoder, keep = setOf(File(copying, "A.m4a").toOkioPath())) { it.toFile().writeBytes(byteArrayOf(9)) }

        assertTrue(copying.exists(), "the copy still has its file")
        assertFalse(killed.exists())
    }

    @Test
    fun `a stale save callback does not clear a newer save`() {
        val guard = ChapterExportSaveGuard()
        val first = guard.beginSave(file)!!
        val older = guard.finishSave(first)
        val second = guard.beginSave(file)!!

        assertNull(older)
        assertFalse(guard.isActive(first), "the first save is over")
        assertTrue(guard.isActive(second))
        assertNull(guard.finishSave(first), "a late callback of the first save changes nothing")
        assertEquals(setOf(file), guard.savingFiles, "the second save still holds its file")
    }

    @Test
    fun `a second Save of the same file is refused while the first runs`() {
        val guard = ChapterExportSaveGuard()
        val first = guard.beginSave(file)!!
        val second = guard.beginSave(file)

        assertNull(second, "one picker at a time per file")
        assertEquals(setOf(file), guard.savingFiles)
        guard.finishSave(first)
        assertNotNull(guard.beginSave(file), "after the first ended Save works again")
    }

    @Test
    fun `an older save finishing after a newer one began still deletes its own file after Close`() {
        val other = "/cache/chapter-exports/2/B.m4a".toPath()
        val guard = ChapterExportSaveGuard()
        val first = guard.beginSave(file)!!
        assertFalse(guard.close(file))
        val second = guard.beginSave(other)!!

        assertEquals(file, guard.finishSave(first), "Close on the first file was waiting for its own copy")
        assertTrue(guard.isActive(second))
        assertEquals(setOf(other), guard.savingFiles)
    }

    @Test
    fun `a new export spares every folder a copy is reading`() = runTest {
        val encoder = TtsPreparedAudioEncoder { wav, output ->
            wav.toFile().copyTo(output.toFile())
            PreparedAudioEncoding.Success(output, 1_000)
        }
        val one = File(directory, "chapter-exports/111").apply { mkdirs(); File(this, "A.m4a").writeBytes(byteArrayOf(4)) }
        val two = File(directory, "chapter-exports/222").apply { mkdirs(); File(this, "B.m4a").writeBytes(byteArrayOf(5)) }

        renderChapterAudioExport(
            directory.toOkioPath(), "Chapter", encoder,
            keep = setOf(File(one, "A.m4a").toOkioPath(), File(two, "B.m4a").toOkioPath()),
        ) { it.toFile().writeBytes(byteArrayOf(9)) }

        assertTrue(one.exists() && two.exists())
    }

    @Test
    fun `a refused foreground service does not stop the export or leave the count wrong`() = runTest {
        val refusing = object : ChapterExportKeepAlive {
            val events = mutableListOf<String>()
            var refuse = true
            override val cancelRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
            override fun start() { events += "start"; if (refuse) throw IllegalStateException("ForegroundServiceStartNotAllowedException") }
            override fun update(completed: Int, total: Int) { events += "update $completed/$total" }
            override fun stop() { events += "stop" }
        }
        val jobs = ChapterAudioExportJobs(backgroundScope, refusing)
        var ran = false

        jobs.start { ran = true }
        runCurrent()

        assertTrue(ran, "the export runs without the service")
        refusing.refuse = false
        jobs.start { run -> jobs.progress(run, 1, 2) }
        runCurrent()
        assertEquals(listOf("start", "stop", "start", "update 1/2", "stop"), refusing.events, "the count went back to zero, so the second export asks again")
    }

    @Test
    fun `the app start purge spares a folder younger than the limit and removes an older one`() {
        val now = 10_000_000L
        val limit = 60 * 60 * 1000L
        val young = File(directory, "chapter-exports/111").apply { mkdirs(); File(this, "A.m4a").writeBytes(byteArrayOf(1)); setLastModified(now - limit / 2) }
        val old = File(directory, "chapter-exports/222").apply { mkdirs(); File(this, "B.m4a").writeBytes(byteArrayOf(2)); setLastModified(now - limit * 2) }

        purgeChapterExportLeftovers(directory.toOkioPath(), nowMillis = now, spareYoungerThanMillis = limit)

        assertTrue(young.exists(), "a file a Save or share may still be using stays")
        assertFalse(old.exists(), "a real leftover goes")
    }

    @Test
    fun `the default limit spares a folder made a minute ago and not one from yesterday`() {
        val minuteAgo = File(directory, "chapter-exports/111").apply { mkdirs(); File(this, "A.m4a").writeBytes(byteArrayOf(1)); setLastModified(System.currentTimeMillis() - 60_000) }
        val yesterday = File(directory, "chapter-exports/222").apply { mkdirs(); File(this, "B.m4a").writeBytes(byteArrayOf(2)); setLastModified(System.currentTimeMillis() - 24 * 3_600_000L) }

        purgeChapterExportLeftovers(directory.toOkioPath())

        assertTrue(minuteAgo.exists())
        assertFalse(yesterday.exists())
    }
}
