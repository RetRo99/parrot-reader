package com.retro99.reader.ui.tts

import okio.Path
import okio.Path.Companion.toPath
import okio.FileSystem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.time.Clock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TtsPreparedLiveAudioSaveQueueTest {
    private val directory = createTestDirectory("live-save-queue")
    private val cache = TtsAudioCacheStore(directory)
    private val id = PreparedChapterId("book", "local", "chapter.xhtml")
    private val settings = PreparedVoiceSettings("system", null, 1f, 1f)

    @AfterTest fun cleanup() { directory.deleteRecursively() }

    @Test
    fun `one active save and eight waiting saves are admitted without blocking`() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var active = 0
        var maximumActive = 0
        val saved = mutableListOf<String>()
        val items = (0..9).map(::item)
        val queue = TtsPreparedLiveAudioSaveQueue(this, cache) { item, isCurrent, _ ->
            active++
            maximumActive = maxOf(maximumActive, active)
            if (item.key == "key-0") {
                started.complete(Unit)
                release.await()
            }
            if (isCurrent()) saved += checkNotNull(item.key)
            active--
        }

        assertTrue(queue.tryEnqueue(items[0]))
        runCurrent()
        started.await()
        (1..8).forEach { assertTrue(queue.tryEnqueue(items[it])) }
        assertFalse(queue.tryEnqueue(items[9]), "a full queue drops the new save immediately")
        cache.trim(maxBytes = 0)
        assertTrue(items.take(9).all { it.wav.isFile() }, "every admitted WAV stays pinned")
        assertFalse(items[9].wav.exists(), "a dropped WAV is released")

        release.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, maximumActive)
        assertEquals(9, saved.size)
        queue.close()
    }

    @Test
    fun `turning saving off drops waiting items and invalidates an active encode`() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val activeItem = item(0)
        val waitingItem = item(1)
        var committed = false
        val queue = TtsPreparedLiveAudioSaveQueue(this, cache) { _, isCurrent, _ ->
            started.complete(Unit)
            release.await()
            committed = isCurrent()
        }

        assertTrue(queue.tryEnqueue(activeItem))
        runCurrent()
        started.await()
        assertTrue(queue.tryEnqueue(waitingItem))
        queue.setEnabled(false)
        cache.trim(maxBytes = 0)
        assertFalse(waitingItem.wav.exists(), "waiting work is discarded and unpinned")

        release.complete(Unit)
        advanceUntilIdle()

        assertFalse(committed, "an encode finishing after opt-out cannot publish")
        cache.trim(maxBytes = 0)
        assertFalse(activeItem.wav.exists(), "the active WAV is released when encoding ends")
        queue.close()
    }

    @Test
    fun `changed voice settings invalidate waiting and active saves`() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val saved = mutableListOf<String>()
        val queue = TtsPreparedLiveAudioSaveQueue(this, cache) { item, isCurrent, _ ->
            if (item.key == "key-0") {
                started.complete(Unit)
                release.await()
            }
            if (isCurrent()) saved += checkNotNull(item.key)
        }

        assertTrue(queue.tryEnqueue(item(0)))
        runCurrent()
        started.await()
        val waiting = item(1)
        assertTrue(queue.tryEnqueue(waiting))
        queue.invalidate()
        cache.trim(maxBytes = 0)
        assertFalse(waiting.wav.exists(), "settings changes release queued audio")

        release.complete(Unit)
        advanceUntilIdle()

        assertTrue(saved.isEmpty(), "audio from old settings cannot be published")
        queue.close()
    }

    @Test
    fun `RA-51 a live save offered after its book's delete with no run going writes nothing`() = runTest {
        val writes = TtsPreparedChapterWriteCoordinator()
        var onDevice = true
        val written = mutableListOf<String>()
        val queue = TtsPreparedLiveAudioSaveQueue(this, cache, writes, bookOnDevice = { onDevice }) { item, _, writeIfCurrent ->
            writeIfCurrent { written += checkNotNull(item.key) }
        }

        assertTrue(queue.tryEnqueue(item(0)))
        advanceUntilIdle()
        assertEquals(listOf("key-0"), written, "a book still on the device keeps its live save")

        // The delete's order: the book leaves the device, then its audio goes (generation bump).
        onDevice = false
        writes.replaceBook(id.bookId) { written.clear() }
        assertTrue(queue.tryEnqueue(item(1)))
        advanceUntilIdle()
        assertEquals(emptyList(), written, "nothing of the deleted book written")
        queue.close()
    }

    @Test
    fun `RA-51 a live save whose book presence cannot be read is kept`() = runTest {
        val written = mutableListOf<String>()
        val queue = TtsPreparedLiveAudioSaveQueue(
            this, cache, TtsPreparedChapterWriteCoordinator(), bookOnDevice = { error("no profile open") },
        ) { item, _, writeIfCurrent -> writeIfCurrent { written += checkNotNull(item.key) } }

        assertTrue(queue.tryEnqueue(item(0)))
        advanceUntilIdle()
        assertEquals(listOf("key-0"), written)
        queue.close()
    }

    private fun item(index: Int): TtsPreparedLiveAudioSave {
        val key = "key-$index"
        val wav = cache.fileFor(key).apply {
            writeBytes(wavBytes(dataBytes = 100))
            setLastModified(Clock.System.now().toEpochMilliseconds() - TtsAudioCacheStore.RECENTLY_USED_WINDOW_MS - 1)
        }
        return TtsPreparedLiveAudioSave(
            id = id,
            settings = settings,
            keys = lazyOf(listOf(key)),
            sentenceIndex = 0,
            wav = wav,
        )
    }
}
