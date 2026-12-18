package com.retro99.reader.ui.tts

import com.retro99.database.api.tts.ListeningActivityRecorder
import com.retro99.database.api.tts.TtsDeviceVoiceSentenceCompletion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class TtsDeviceVoiceHistoryRetryTest {
    @Test fun `failed history write is retried three times then dropped and logged once`() = runTest {
        var attempts = 0
        var logs = 0
        val writer = TtsDeviceVoiceHistoryWriter(backgroundScope, { attempts++; error("database unavailable") }) { logs++ }
        writer.enqueue(completion())
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(3, attempts)
        assertEquals(1, logs)
        writer.close()
    }

    @Test fun `history write channel stays bounded when database remains unavailable`() = runTest {
        var attempts = 0
        var accepted = 0
        val writer = TtsDeviceVoiceHistoryWriter(backgroundScope, { attempts++; error("database unavailable") }) {}
        repeat(100) { if (writer.enqueue(completion(it))) accepted++ }
        runCurrent()
        advanceTimeBy(48_000)
        runCurrent()
        assertEquals(16, accepted)
        assertEquals(48, attempts)
        writer.close()
    }

    @Test fun `a finished sentence also records listening activity once its history is saved`() = runTest {
        val listened = mutableListOf<TtsDeviceVoiceSentenceCompletion>()
        val recorder = ListeningActivityRecorder { completion -> listened += completion }
        var fail = false
        val writer = TtsDeviceVoiceHistoryWriter(backgroundScope, { if (fail) error("database unavailable") }, recorder) {}

        writer.enqueue(completion(1))
        runCurrent()
        fail = true
        writer.enqueue(completion(2))
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()

        assertEquals(listOf(completion(1)), listened)
        writer.close()
    }

    private fun completion(index: Int = 0) = TtsDeviceVoiceSentenceCompletion(
        bookId = "book", serverId = "local", chapterHref = "chapter.xhtml", completedAtMs = index.toLong(),
        sentenceIndex = index, voiceKind = "system", voiceId = null, modelVersion = null,
        rateHundredths = 100, pitchHundredths = 100, sentenceCount = 100, contentFingerprint = "fingerprint",
    )
}
