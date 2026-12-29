package com.retro99.reader.ui.tts

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** The queue's lock across real threads; the rest of its tests are in commonTest. */
class TtsPreparedLiveAudioSaveQueueThreadTest {
    private val directory = createTestDirectory("live-save-queue-thread")
    private val cache = TtsAudioCacheStore(directory)

    @AfterTest fun cleanup() { directory.deleteRecursively() }

    @Test
    fun `an offer is admitted at once while a save is writing`() {
        val scope = CoroutineScope(Dispatchers.Default)
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val queue = TtsPreparedLiveAudioSaveQueue(scope, cache) { _, _, writeIfCurrent ->
            writeIfCurrent {
                writing.countDown()
                release.await()
            }
        }
        try {
            assertTrue(queue.tryEnqueue(item(0)))
            assertTrue(writing.await(5, TimeUnit.SECONDS))
            // The offer comes from the main thread; before review 5.3 it waited for the write.
            assertTrue(CompletableFuture.supplyAsync { queue.tryEnqueue(item(1)) }.get(1, TimeUnit.SECONDS))
        } finally {
            release.countDown()
            queue.close()
            scope.cancel()
        }
    }


    private fun item(index: Int): TtsPreparedLiveAudioSave {
        val key = "key-$index"
        val wav = cache.fileFor(key).apply {
            writeBytes(wavBytes(dataBytes = 100))
            setLastModified(System.currentTimeMillis() - TtsAudioCacheStore.RECENTLY_USED_WINDOW_MS - 1)
        }
        return TtsPreparedLiveAudioSave(
            id = PreparedChapterId("book", "local", "chapter.xhtml"),
            settings = PreparedVoiceSettings("system", null, 1f, 1f),
            keys = lazyOf(listOf(key)),
            sentenceIndex = 0,
            wav = wav,
        )
    }
}
