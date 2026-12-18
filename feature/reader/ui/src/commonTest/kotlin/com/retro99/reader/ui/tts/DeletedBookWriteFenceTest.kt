package com.retro99.reader.ui.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * RA-42 round 2: a book's audio is deleted while a run of it ignores the cancel past the wait
 * (a voice that cannot be interrupted). The run must not write the book's audio back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DeletedBookWriteFenceTest {
    private val id = PreparedChapterId("book-1", "server", "chapter.xhtml")
    private val settings = PreparedVoiceSettings("system", "v1", 1f, 1f)
    private val writes = TtsPreparedChapterWriteCoordinator()

    /** The book's audio on disk: what the coordinator let the run write. */
    private val onDisk = mutableSetOf<String>()

    @Test fun `a run that outlives the wait writes nothing after its book's audio is deleted`() = runTest {
        val sentenceGoesOn = CompletableDeferred<Unit>()
        val core = TtsChapterPreparationCore(
            sentences = object : TtsPreparationSentenceSource {
                override fun key(text: String, settings: PreparedVoiceSettings) = text

                override suspend fun prepare(id: PreparedChapterId, text: String, settings: PreparedVoiceSettings): PreparedAudioEncoding {
                    // Not interruptible: the sentence finishes and is saved whatever the cancel says.
                    withContext(NonCancellable) { sentenceGoesOn.await() }
                    writes.replace(id) { onDisk += text }
                    return PreparedAudioEncoding.Success("$text.m4a".toPath(), 1_000)
                }
            },
            chapters = object : TtsPreparationChapterStore {
                override fun begin(id: PreparedChapterId, settings: PreparedVoiceSettings, keys: List<String>) = Unit
                override fun isPrepared(id: PreparedChapterId, key: String) = key in onDisk
                override fun markComplete(id: PreparedChapterId) { writes.replace(id) { onDisk += "manifest" } }
                override fun enforceLimit(active: PreparedChapterId) = Unit
            },
            scope = this,
            analytics = {},
            usableBytes = { Long.MAX_VALUE },
        )
        // As TtsChapterPreparationJob wires it.
        writes.runningBook = { (core.state.value as? TtsChapterPreparationState.Running)?.bookId }
        core.start(TtsChapterPreparationInput(id, settings, TtsPreparationVoiceKind.SYSTEM, listOf("One.", "Two.")))
        advanceUntilIdle()

        core.cancel()
        assertFalse(awaitBookRunEnded(core.state, "book-1", timeoutMillis = 1_000), "the run outlives the wait")
        writes.replaceBook("book-1") { onDisk.clear() }
        sentenceGoesOn.complete(Unit)
        advanceUntilIdle()

        assertTrue(core.state.value !is TtsChapterPreparationState.Running, "the run has ended")
        assertEquals(emptySet(), onDisk, "nothing written after the delete")
    }

    @Test fun `once the run has ended the book's chapters can be written again and other books never stop`() {
        var running: String? = "book-1"
        writes.runningBook = { running }
        writes.replaceBook("book-1") { onDisk.clear() }

        writes.replace(PreparedChapterId("book-2", "server", "a.xhtml")) { onDisk += "other book" }
        writes.replace(id) { onDisk += "late" }
        running = null
        writes.replace(id) { onDisk += "prepared again" }

        assertEquals(setOf("other book", "prepared again"), onDisk)
    }

    @Test fun `RA-42 round 4 a run whose book is deleted writes nothing once the runner has moved on to another book`() = runTest {
        val sentenceGoesOn = CompletableDeferred<Unit>()
        var running: String? = "book-1"
        writes.runningBook = { running }
        val core = TtsChapterPreparationCore(
            sentences = Sentences(sinceBook = null, goOn = sentenceGoesOn),
            chapters = Chapters(sinceBook = null),
            scope = this,
            analytics = {},
            usableBytes = { Long.MAX_VALUE },
        )
        // As the runner starts it: the book's generation taken before its last held check.
        val since = writes.bookGeneration("book-1")
        core.start(TtsChapterPreparationInput(id, settings, TtsPreparationVoiceKind.SYSTEM, listOf("One.", "Two."), sinceBook = since))
        advanceUntilIdle()

        writes.replaceBook("book-1") { onDisk.clear() }
        running = "book-2"
        sentenceGoesOn.complete(Unit)
        advanceUntilIdle()

        assertEquals(emptySet(), onDisk, "nothing of book-1 written after its delete")
    }

    @Test fun `RA-54 a book deleted while it prepares then on the device again prepares again and its writes and live saves land`() = runTest {
        var gate = CompletableDeferred<Unit>()
        val core = TtsChapterPreparationCore(
            sentences = GatedSentences(sinceBook = null) { gate },
            chapters = Chapters(sinceBook = null),
            scope = this,
            analytics = {},
            usableBytes = { Long.MAX_VALUE },
        )
        // As TtsChapterPreparationJob wires it, and as the runner starts each run.
        writes.runningBook = { (core.state.value as? TtsChapterPreparationState.Running)?.bookId }
        val firstSince = writes.bookGeneration("book-1")
        core.start(TtsChapterPreparationInput(id, settings, TtsPreparationVoiceKind.SYSTEM, listOf("One."), sinceBook = firstSince))
        advanceUntilIdle()

        writes.replaceBook("book-1") { onDisk.clear() }
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(core.state.value !is TtsChapterPreparationState.Running, "the deleted book's run has ended")
        assertEquals(emptySet(), onDisk, "nothing of the deleted run written")

        // Downloaded again and prepared again before any other book writes.
        gate = CompletableDeferred()
        val againSince = writes.bookGeneration("book-1")
        core.start(TtsChapterPreparationInput(id, settings, TtsPreparationVoiceKind.SYSTEM, listOf("Again."), sinceBook = againSince))
        advanceUntilIdle()
        val liveSaved = writes.runIfCurrent(id, writes.token(id)) { onDisk += "live save" }
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(liveSaved, "the live save lands")

        assertEquals(setOf("live save", "Again.", "manifest"), onDisk)
    }

    private inner class GatedSentences(private val sinceBook: Long?, private val gate: () -> CompletableDeferred<Unit>) : TtsPreparationSentenceSource {
        override fun since(sinceBook: Long?) = GatedSentences(sinceBook, gate)
        override fun key(text: String, settings: PreparedVoiceSettings) = text
        override suspend fun prepare(id: PreparedChapterId, text: String, settings: PreparedVoiceSettings): PreparedAudioEncoding {
            withContext(NonCancellable) { gate().await() }
            writes.replace(id, sinceBook) { onDisk += text }
            return PreparedAudioEncoding.Success("$text.m4a".toPath(), 1_000)
        }
    }

    /** A sentence that finishes whatever the cancel says, saved through the run's fence as the generator does. */
    private inner class Sentences(private val sinceBook: Long?, private val goOn: CompletableDeferred<Unit>) : TtsPreparationSentenceSource {
        override fun since(sinceBook: Long?) = Sentences(sinceBook, goOn)
        override fun key(text: String, settings: PreparedVoiceSettings) = text
        override suspend fun prepare(id: PreparedChapterId, text: String, settings: PreparedVoiceSettings): PreparedAudioEncoding {
            withContext(NonCancellable) { goOn.await() }
            writes.replace(id, sinceBook) { onDisk += text }
            return PreparedAudioEncoding.Success("$text.m4a".toPath(), 1_000)
        }
    }

    private inner class Chapters(private val sinceBook: Long?) : TtsPreparationChapterStore {
        override fun since(sinceBook: Long?) = Chapters(sinceBook)
        override fun begin(id: PreparedChapterId, settings: PreparedVoiceSettings, keys: List<String>) = Unit
        override fun isPrepared(id: PreparedChapterId, key: String) = key in onDisk
        override fun markComplete(id: PreparedChapterId) { writes.replace(id, sinceBook) { onDisk += "manifest" } }
        override fun enforceLimit(active: PreparedChapterId) = Unit
    }

    // RA-42 round 3: live saves (TtsPreparedLiveAudioSaveQueue) write through runIfCurrent.
    @Test fun `a live save that arrives after its book's delete writes nothing while the book's run goes on`() {
        var running: String? = "book-1"
        writes.runningBook = { running }
        val before = writes.token(id)
        writes.replaceBook("book-1") { onDisk.clear() }
        val after = writes.token(id)

        assertFalse(writes.runIfCurrent(id, before) { onDisk += "queued before" })
        assertFalse(writes.runIfCurrent(id, after) { onDisk += "offered after" })
        assertEquals(emptySet(), onDisk)

        running = null
        assertTrue(writes.runIfCurrent(id, writes.token(id)) { onDisk += "read again" })
        assertEquals(setOf("read again"), onDisk)
    }

    // RA-54 round 3: the fence holds the run that was preparing the deleted book, not the book.
    @Test fun `RA-54 round 3 a stale clear after a new run of the same book was deleted again leaves the new fence in place`() {
        var running: String? = "book-1"
        var staleOnce = false
        writes.runningBook = {
            if (staleOnce) {
                staleOnce = false
                // Between the stale "not running" read and its clear: prepared again, deleted again.
                running = "book-1"
                writes.replaceBook("book-1") { onDisk.clear() }
                null
            } else {
                running
            }
        }
        writes.replaceBook("book-1") { onDisk.clear() }
        running = null
        staleOnce = true
        writes.bookGeneration("book-1")

        assertFalse(writes.replace(id) { onDisk += "deleted run" }, "the new fence holds a write with no sinceBook")
        assertFalse(writes.runIfCurrent(id, writes.token(id)) { onDisk += "live save" }, "the new fence holds a fresh live save")
        assertEquals(emptySet(), onDisk)
    }

    @Test fun `RA-54 round 3 a fenced run ending between the generation read and the next start does not drop the next run`() = runTest {
        var gate = CompletableDeferred<Unit>()
        val core = TtsChapterPreparationCore(
            sentences = GatedSentences(sinceBook = null) { gate },
            chapters = Chapters(sinceBook = null),
            scope = this,
            analytics = {},
            usableBytes = { Long.MAX_VALUE },
        )
        // As TtsChapterPreparationJob wires it.
        writes.runningBook = { (core.state.value as? TtsChapterPreparationState.Running)?.bookId }
        writes.runningRun = core::runningRun
        core.start(TtsChapterPreparationInput(id, settings, TtsPreparationVoiceKind.SYSTEM, listOf("One."), sinceBook = writes.bookGeneration("book-1")))
        advanceUntilIdle()
        writes.replaceBook("book-1") { onDisk.clear() }

        // The runner reads the re-added book's generation while the deleted run still goes; then that run ends.
        val againSince = writes.bookGeneration("book-1")
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(core.state.value !is TtsChapterPreparationState.Running, "the deleted book's run has ended")

        gate = CompletableDeferred()
        assertEquals(
            TtsChapterPreparationRequest.STARTED,
            core.start(TtsChapterPreparationInput(id, settings, TtsPreparationVoiceKind.SYSTEM, listOf("Again."), sinceBook = againSince)),
        )
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(core.state.value is TtsChapterPreparationState.Completed, "the next run completes, not dropped: ${core.state.value}")
        assertEquals(setOf("Again.", "manifest"), onDisk)
    }
}
