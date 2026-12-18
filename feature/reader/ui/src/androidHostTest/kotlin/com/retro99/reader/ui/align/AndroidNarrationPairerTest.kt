package com.retro99.reader.ui.align

import com.retro99.books.domain.pairing.NarratedEdition
import com.retro99.books.domain.pairing.PairFailure
import com.retro99.books.domain.pairing.PairPlan
import com.retro99.books.domain.pairing.PairRequest
import com.retro99.books.domain.pairing.PairStage
import com.retro99.books.domain.pairing.PairState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidNarrationPairerTest {
    private val root = Files.createTempDirectory("pairer").toFile().also { it.deleteOnExit() }
    private val hub = AlignProgressHub()

    private class FakeLibrary : PairLibrary {
        val ebooks = mutableMapOf("e" to PairEbook("/books/e.epub", "Pocahontas", true, 400_000))
        val audios = mutableMapOf("a" to PairAudio("Pocahontas (audio)", listOf(PairAudioTrack("/audio/1.mp3", "1.mp3", "audio/mpeg", 3_600_000, 50_000_000))))
        val shelf = mutableSetOf("e", "a")
        val imported = mutableListOf<File>()
        val deleted = mutableListOf<String>()
        /** Books in the trash: not on the shelf but not gone either. */
        val trashed = mutableSetOf<String>()
        var importGate: CompletableDeferred<Unit>? = null
        var importResult: String? = "n1"
        override suspend fun ebook(libraryBookId: String) = ebooks[libraryBookId]
        override suspend fun audio(libraryBookId: String) = audios[libraryBookId]
        override suspend fun importEdition(file: File): String? { imported += file; importGate?.await(); return importResult?.also { shelf += it } }
        override suspend fun delete(libraryBookId: String) { deleted += libraryBookId; shelf -= libraryBookId }
        override suspend fun exists(libraryBookId: String) = libraryBookId in shelf
        override suspend fun gone(libraryBookId: String) = libraryBookId !in shelf && libraryBookId !in trashed
    }

    private class FakePlatform(var allowed: Boolean = true) : PairPlatform {
        var served = 0
        override suspend fun askNotifications() = allowed
        override fun startService() { served++ }
    }

    /** Writes asr.jsonl and narrated.epub like the real job, reports progress, then does [after]. */
    private inner class FakeJob(var behaviour: suspend (PairSpec, File) -> Unit = { _, _ -> }, var model: Long = 0L, var free: Long = 10_000_000_000L) : AlignJob {
        var specs = mutableListOf<PairSpec>()
        var sawCheckpoint: Boolean? = null
        override fun pairDir(pairId: String) = File(root, "align/$pairId")
        override fun pairIds() = File(root, "align").listFiles().orEmpty().filter { it.isDirectory }.map { it.name }
        override fun modelBytesMissing() = model
        override fun freeBytes() = free
        override suspend fun run(spec: PairSpec): File {
            specs += spec
            val dir = pairDir(spec.pairId).also { it.mkdirs() }
            sawCheckpoint = File(dir, "asr.jsonl").exists()
            File(dir, "asr.jsonl").writeText("{}")
            hub.set(spec.pairId, AlignStatus(AlignStage.MODEL, 0.5f))
            hub.set(spec.pairId, AlignStatus(AlignStage.SPEECH, 0.25f))
            val out = File(dir, "narrated.epub").also { it.writeText("epub") }
            File(dir, "audio").mkdirs()
            behaviour(spec, dir)
            return out
        }
    }

    private fun pairer(job: FakeJob, library: FakeLibrary, platform: FakePlatform = FakePlatform()) =
        AndroidNarrationPairer(job, library, platform, hub).also { it.scope = CoroutineScope(SupervisorJob() + Dispatchers.Default) }

    private fun wait(block: suspend () -> Unit) = runBlocking { withTimeout(15_000) { block() } }

    private val request = PairRequest("e", "a", "Pocahontas")

    @Test
    fun `a pairing goes through the stages and ends done with the narrated edition imported and its work files removed`() = wait {
        val library = FakeLibrary()
        val job = FakeJob()
        val pairer = pairer(job, library)
        val seen = mutableListOf<PairState>()
        pairer.start(request)
        assertTrue(pairer.state.value is PairState.Working, "Working at once")
        val done = pairer.state.first { it is PairState.Done } as PairState.Done
        assertEquals("n1", done.narratedBookId)
        assertEquals("Pocahontas (narrated)", done.narratedTitle)
        assertEquals("Pocahontas (narrated)", job.specs.single().title)
        assertEquals(listOf("narrated.epub"), library.imported.map { it.name })
        val dir = job.pairDir(done.pairId)
        assertEquals(listOf("pair.json"), dir.list().orEmpty().sorted(), "only the record stays")
        assertEquals(NarratedEdition("n1", "e", "a"), pairer.narratedEditionOf("e").first())
        assertEquals(NarratedEdition("n1", "e", "a"), pairer.narratedEditionOf("a").first())
        assertEquals(NarratedEdition("n1", "e", "a"), pairer.narratedEditionOf("n1").first())
        assertNull(pairer.narratedEditionOf("other").first())
        assertTrue(job.specs.single().tracks.single().mediaType == "audio/mpeg" && seen.isEmpty())
    }

    @Test
    fun `progress from the job shows as its stage and fraction`() = wait {
        val gate = CompletableDeferred<Unit>()
        val pairer = pairer(FakeJob(behaviour = { _, _ -> gate.await() }), FakeLibrary())
        pairer.start(request)
        val working = pairer.state.first { it is PairState.Working && it.stage == PairStage.Speech } as PairState.Working
        assertEquals(0.25f, working.fraction)
        gate.complete(Unit)
        pairer.state.first { it is PairState.Done }
    }

    @Test
    fun `no notification permission still runs the job and says so`() = wait {
        val platform = FakePlatform(allowed = false)
        val pairer = pairer(FakeJob(), FakeLibrary(), platform)
        pairer.start(request)
        pairer.state.first { it is PairState.Done }
        assertTrue(pairer.notificationsOff.value)
        assertEquals(1, platform.served)
    }

    @Test
    fun `a second start while one runs is ignored`() = wait {
        val gate = CompletableDeferred<Unit>()
        val job = FakeJob(behaviour = { _, _ -> gate.await() })
        val pairer = pairer(job, FakeLibrary())
        pairer.start(request)
        pairer.state.first { it is PairState.Working && it.stage == PairStage.Speech }
        pairer.start(PairRequest("e2", "a2", "Other"))
        gate.complete(Unit)
        pairer.state.first { it is PairState.Done }
        assertEquals(1, job.specs.size)
    }

    @Test
    fun `stop cancels the job and deletes everything it wrote`() = wait {
        val job = FakeJob(behaviour = { _, _ -> awaitCancellation() })
        val pairer = pairer(job, FakeLibrary())
        pairer.start(request)
        val working = pairer.state.first { it is PairState.Working && it.stage == PairStage.Speech } as PairState.Working
        pairer.cancel()
        assertTrue(pairer.state.value is PairState.Cancelled)
        // The next start waits for the cleanup, so a new run never meets the old files.
        pairer.start(request)
        pairer.state.first { it is PairState.Working && it.stage == PairStage.Speech }
        assertFalse(File(job.pairDir(working.pairId), "narrated.epub").exists() && job.specs.size == 1)
        pairer.cancel()
        pairer.state.first { it is PairState.Cancelled }
        withTimeout(5_000) { while (job.pairDir(working.pairId).exists()) kotlinx.coroutines.delay(20) }
    }

    @Test
    fun `another book fails as not the same book and deletes the partial files`() = wait {
        val job = FakeJob(behaviour = { _, _ -> throw BooksDontMatch() })
        val pairer = pairer(job, FakeLibrary())
        pairer.start(request)
        val failed = pairer.state.first { it is PairState.Failed } as PairState.Failed
        assertEquals(PairFailure.NotSameBook, failed.reason)
        assertFalse(job.pairDir(failed.pairId).exists())
    }

    @Test
    fun `a failure keeps the speech checkpoint so a retry resumes and drops the half-built edition`() = wait {
        val job = FakeJob(behaviour = { _, _ -> throw IllegalStateException("boom") })
        val pairer = pairer(job, FakeLibrary())
        pairer.start(request)
        val failed = pairer.state.first { it is PairState.Failed } as PairState.Failed
        assertEquals(PairFailure.AudioUnreadable, failed.reason, "the last stage was speech")
        val dir = job.pairDir(failed.pairId)
        assertTrue(File(dir, "asr.jsonl").exists())
        assertFalse(File(dir, "narrated.epub").exists())
    }

    @Test
    fun `a job that throws right after reporting speech is named from that stage even if no watcher has run`() = wait {
        // One thread: the stage watcher cannot run before the job's throw (QA-BUG-0510, was a race on Default).
        val one = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            val job = FakeJob(behaviour = { _, _ -> throw IllegalStateException("boom") })
            val pairer = AndroidNarrationPairer(job, FakeLibrary(), FakePlatform(), hub).also { it.scope = CoroutineScope(SupervisorJob() + one) }
            pairer.start(request)
            val failed = pairer.state.first { it is PairState.Failed } as PairState.Failed
            assertEquals(PairFailure.AudioUnreadable, failed.reason)
        } finally { one.close() }
    }

    @Test
    fun `an import that fails is a failure and the narrated file is not left behind`() = wait {
        val library = FakeLibrary().also { it.importResult = null }
        val job = FakeJob()
        val pairer = pairer(job, library)
        pairer.start(request)
        val failed = pairer.state.first { it is PairState.Failed } as PairState.Failed
        assertEquals(PairFailure.Failed, failed.reason)
        assertFalse(File(job.pairDir(failed.pairId), "narrated.epub").exists())
    }

    @Test
    fun `an ebook or audiobook that left the phone fails at once without running the job`() = wait {
        val library = FakeLibrary().also { it.ebooks.clear() }
        val job = FakeJob()
        val pairer = pairer(job, library)
        pairer.start(request)
        assertEquals(PairFailure.EbookMissing, (pairer.state.first { it is PairState.Failed } as PairState.Failed).reason)
        assertTrue(job.specs.isEmpty())
        library.ebooks["e"] = PairEbook("/b.epub", "P", true, 1)
        library.audios.clear()
        pairer.dismiss()
        pairer.start(request)
        assertEquals(PairFailure.AudioUnreadable, (pairer.state.first { it is PairState.Failed } as PairState.Failed).reason)
    }

    @Test
    fun `plan says what blocks and otherwise gives the estimate`() = wait {
        val library = FakeLibrary()
        val job = FakeJob(model = 600_000_000L, free = 5_000_000_000L)
        val pairer = pairer(job, library)
        val ready = pairer.plan("e", "a") as PairPlan.Ready
        assertTrue(ready.english && ready.modelDownloadNeeded)
        assertEquals(3, ready.estimate.minutesOpen)
        assertEquals(11, ready.estimate.minutesLocked)
        assertEquals(600_000_000L, ready.estimate.modelBytes)
        assertEquals(5_000_000_000L, ready.estimate.freeBytes)
        library.ebooks["e"] = PairEbook("/books/e.epub", "Livre", false, 400_000)
        assertFalse((pairer.plan("e", "a") as PairPlan.Ready).english)
        assertEquals(PairPlan.Blocked(PairPlan.Reason.EbookNotOnPhone), pairer.plan("nope", "a"))
        assertEquals(PairPlan.Blocked(PairPlan.Reason.AudioNotOnPhone), pairer.plan("e", "nope"))
    }

    @Test
    fun `plan is blocked while a job runs and for books that are already paired`() = wait {
        val gate = CompletableDeferred<Unit>()
        val pairer = pairer(FakeJob(behaviour = { _, _ -> gate.await() }), FakeLibrary())
        pairer.start(request)
        pairer.state.first { it is PairState.Working && it.stage == PairStage.Speech }
        assertEquals(PairPlan.Blocked(PairPlan.Reason.AnotherJobRunning), pairer.plan("x", "y"))
        gate.complete(Unit)
        pairer.state.first { it is PairState.Done }
        assertEquals(PairPlan.Blocked(PairPlan.Reason.AlreadyPaired), pairer.plan("e", "a"))
    }

    @Test
    fun `unpair deletes the narrated book and the pair's folder and leaves the ebook and audiobook`() = wait {
        val library = FakeLibrary()
        val job = FakeJob()
        val pairer = pairer(job, library)
        pairer.start(request)
        val done = pairer.state.first { it is PairState.Done } as PairState.Done
        pairer.unpair("a")
        assertEquals(listOf("n1"), library.deleted)
        assertTrue("e" in library.shelf && "a" in library.shelf)
        assertFalse(job.pairDir(done.pairId).exists())
        assertNull(pairer.narratedEditionOf("e").first())
        assertTrue(pairer.plan("e", "a") is PairPlan.Ready)
    }

    @Test
    fun `a narrated book deleted for good ends the pair and the cleanup clears its record`() = wait {
        val library = FakeLibrary()
        val job = FakeJob()
        val pairer = pairer(job, library)
        pairer.start(request)
        val done = pairer.state.first { it is PairState.Done } as PairState.Done
        library.shelf -= "n1"
        assertNull(pairer.narratedEditionOf("e").first())
        assertTrue(File(job.pairDir(done.pairId), "pair.json").exists(), "a read never deletes")
        pairer.cleanUp()
        assertFalse(job.pairDir(done.pairId).exists())
    }

    @Test
    fun `a narrated book in the trash keeps its record and is the edition again once restored`() = wait {
        val library = FakeLibrary()
        val job = FakeJob()
        val pairer = pairer(job, library)
        pairer.start(request)
        val done = pairer.state.first { it is PairState.Done } as PairState.Done
        library.shelf -= "n1"
        library.trashed += "n1"
        assertNull(pairer.narratedEditionOf("e").first())
        pairer.cleanUp()
        assertTrue(File(job.pairDir(done.pairId), "pair.json").exists(), "the record survives the trash")
        library.trashed -= "n1"
        library.shelf += "n1"
        assertEquals(NarratedEdition("n1", "e", "a"), pairer.narratedEditionOf("e").first())
    }

    private fun leftover(job: FakeJob, pairId: String, checkpoint: Boolean = true, spec: PairSpec? = PairSpec(pairId, "/books/e.epub", listOf(PairTrack("/audio/1.mp3", "1.mp3", "audio/mpeg")), "Pocahontas (narrated)", ebookId = pairId.substringBefore('-'), audioId = pairId.substringAfter('-'))): File {
        val dir = job.pairDir(pairId).also { it.mkdirs() }
        if (spec != null) File(dir, "pair.json").writeText(SpecJson.encodeToString(PairSpec.serializer(), spec))
        if (checkpoint) File(dir, "asr.jsonl").writeText("{}")
        File(dir, "audio").mkdirs()
        return dir
    }

    @Test
    fun `after the app was killed mid job the checkpoint is offered as a pairing to resume`() = wait {
        val job = FakeJob()
        val pairer = pairer(job, FakeLibrary())
        leftover(job, "e-a")
        assertEquals(request, pairer.interrupted("e"))
        assertEquals(request, pairer.interrupted("a"))
        assertNull(pairer.interrupted("other"))
    }

    @Test
    fun `starting an interrupted pairing again resumes from its checkpoint`() = wait {
        val job = FakeJob()
        val pairer = pairer(job, FakeLibrary())
        leftover(job, "e-a")
        pairer.start(pairer.interrupted("e")!!)
        pairer.state.first { it is PairState.Done }
        assertEquals(true, job.sawCheckpoint)
    }

    @Test
    fun `an interrupted pairing is not offered while a job of this session has the book`() = wait {
        val gate = CompletableDeferred<Unit>()
        val job = FakeJob(behaviour = { _, _ -> gate.await() })
        val pairer = pairer(job, FakeLibrary())
        pairer.start(request)
        pairer.state.first { it is PairState.Working && it.stage == PairStage.Speech }
        assertNull(pairer.interrupted("e"))
        pairer.cleanUp()
        assertTrue(job.pairDir("e-a").exists(), "the running job's files are not leftovers")
        gate.complete(Unit)
        pairer.state.first { it is PairState.Done }
    }

    @Test
    fun `discarding an interrupted pairing deletes its leftovers`() = wait {
        val job = FakeJob()
        val pairer = pairer(job, FakeLibrary())
        leftover(job, "e-a")
        pairer.discardInterrupted("e")
        assertFalse(job.pairDir("e-a").exists())
        assertNull(pairer.interrupted("e"))
    }

    @Test
    fun `the cleanup removes leftovers that cannot be resumed and keeps those that can`() = wait {
        val library = FakeLibrary().also { it.ebooks["e2"] = PairEbook("/books/e.epub", "Two", true, 1); it.audios["a2"] = library0() }
        val job = FakeJob()
        val pairer = pairer(job, library)
        leftover(job, "e-a")                                   // resumable
        leftover(job, "e2-a2", checkpoint = false)             // never got a checkpoint
        leftover(job, "e3-a3")                                 // its ebook is not in the library
        leftover(job, "junk", spec = null)                     // no record at all
        val stale = leftover(job, "e4-a4").also { it.resolve("pair.json").setLastModified(System.currentTimeMillis() - 30L * 24 * 3600 * 1000) }
        library.ebooks["e4"] = library.ebooks.getValue("e"); library.audios["a4"] = library0()
        pairer.cleanUp()
        assertEquals(listOf("e-a"), job.pairIds().sorted(), "stale: ${stale.exists()}")
    }

    private fun library0() = PairAudio("A", listOf(PairAudioTrack("/audio/1.mp3", "1.mp3", "audio/mpeg", 1, 1)))

    @Test
    fun `a failed build leaves no temp file of the narrated epub`() = wait {
        val job = FakeJob(behaviour = { _, dir -> File(dir, "narrated.epub.tmp").writeText("half"); throw IOException("No space left on device") })
        val pairer = pairer(job, FakeLibrary())
        pairer.start(request)
        val failed = pairer.state.first { it is PairState.Failed } as PairState.Failed
        val dir = job.pairDir(failed.pairId)
        assertFalse(File(dir, "narrated.epub.tmp").exists())
        assertFalse(File(dir, "narrated.epub").exists())
    }

    @Test
    fun `stopping while the edition is being imported ends done with the edition on the shelf`() = wait {
        val library = FakeLibrary().also { it.importGate = CompletableDeferred() }
        val pairer = pairer(FakeJob(), library)
        pairer.start(request)
        pairer.state.first { it is PairState.Working && it.stage == PairStage.Import }
        pairer.cancel()
        library.importGate!!.complete(Unit)
        val end = pairer.state.first { it !is PairState.Working }
        assertTrue(end is PairState.Done, "the state is $end")
        assertEquals(NarratedEdition("n1", "e", "a"), pairer.narratedEditionOf("e").first())
    }

    @Test
    fun `failures are told by the stage and the kind of error`() {
        assertEquals(PairFailure.NotSameBook, pairFailureOf(BooksDontMatch(), AlignStage.SPEECH))
        assertEquals(PairFailure.NoSpace, pairFailureOf(NotEnoughStorage(), AlignStage.MODEL))
        assertEquals(PairFailure.NoSpace, pairFailureOf(IOException("write failed: ENOSPC (No space left on device)"), AlignStage.BUILD))
        assertEquals(PairFailure.ModelDownload, pairFailureOf(IOException("timeout"), AlignStage.MODEL))
        assertEquals(PairFailure.AudioUnreadable, pairFailureOf(IllegalStateException("decoder"), AlignStage.SPEECH))
        assertEquals(PairFailure.AudioUnreadable, pairFailureOf(IOException("404"), AlignStage.FETCH))
        assertEquals(PairFailure.EbookMissing, pairFailureOf(ZipException("bad"), AlignStage.BUILD))
        assertEquals(PairFailure.EbookMissing, pairFailureOf(IllegalArgumentException("No META-INF/container.xml"), AlignStage.BUILD))
        assertEquals(PairFailure.Failed, pairFailureOf(IllegalStateException("other"), AlignStage.BUILD))
        assertEquals(PairFailure.Failed, pairFailureOf(RuntimeException(), null))
    }
}
