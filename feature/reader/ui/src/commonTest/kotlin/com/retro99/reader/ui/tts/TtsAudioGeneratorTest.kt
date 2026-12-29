package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import okio.FileSystem
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * TTS-F03: a synthesis that did not succeed must leave no cache entry. The output file the
 * synthesizer writes to *is* the cache entry, so a partial WAV left behind is served as a
 * valid hit forever. See the finding in `docs/tts-investigation.md`.
 */
class TtsAudioGeneratorTest {

    private val directory: Path = createTestDirectory("tts-generator")
    private val store = TtsAudioCacheStore(directory = directory, now = { NOW_MS })

    @AfterTest
    fun tearDown() {
        directory.deleteTestTree()
    }

    @Test
    fun `a synthesis that fails leaves no cache entry`() = runTest {
        // Given a synthesizer that writes a partial WAV and then reports a failure
        val synthesizer = PartialWriteSynthesizer(outcome = Outcome.ERROR)
        val generator = TtsAudioGeneratorCore(synthesizer = synthesizer, cache = store)

        // When
        val result = generator.synthesize(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)

        // Then
        assertEquals(TtsSynthesisStatus.ERROR, result.status)
        assertNull(
            generator.findCached(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f),
            "a failed synthesis must not leave a cache entry",
        )
        assertFalse(synthesizer.writtenFile!!.exists(), "the partial file must be deleted")
    }

    @Test
    fun `a synthesis that fails is retried instead of served from the cache`() = runTest {
        // Given
        val synthesizer = PartialWriteSynthesizer(outcome = Outcome.ERROR)
        val generator = TtsAudioGeneratorCore(synthesizer = synthesizer, cache = store)

        // When the same sentence is asked for twice
        generator.synthesize(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)
        generator.synthesize(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)

        // Then
        assertEquals(2, synthesizer.calls, "the second call must synthesise again")
    }

    @Test
    fun `a cancelled synthesis leaves no cache entry`() = runTest {
        // Given
        val synthesizer = PartialWriteSynthesizer(outcome = Outcome.CANCELLED)
        val generator = TtsAudioGeneratorCore(synthesizer = synthesizer, cache = store)

        // When
        val result = generator.synthesize(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)

        // Then
        assertEquals(TtsSynthesisStatus.CANCELLED, result.status)
        assertNull(generator.findCached(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f))
        assertFalse(synthesizer.writtenFile!!.exists(), "the partial file must be deleted")
    }

    @Test
    fun `a synthesis that throws leaves no cache entry`() = runTest {
        // Given
        val synthesizer = PartialWriteSynthesizer(outcome = Outcome.THROW)
        val generator = TtsAudioGeneratorCore(synthesizer = synthesizer, cache = store)

        // When
        assertFailsWith<IllegalStateException> {
            generator.synthesize(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)
        }

        // Then
        assertNull(generator.findCached(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f))
        assertFalse(synthesizer.writtenFile!!.exists(), "the partial file must be deleted")
    }

    @Test
    fun `a successful synthesis is stored and served from the cache`() = runTest {
        // Given
        val synthesizer = PartialWriteSynthesizer(outcome = Outcome.SUCCESS)
        val generator = TtsAudioGeneratorCore(synthesizer = synthesizer, cache = store)

        // When
        val result = generator.synthesize(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)
        val second = generator.synthesize(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)

        // Then
        assertEquals(TtsSynthesisStatus.SUCCESS, result.status)
        assertEquals(TtsSynthesisStatus.SUCCESS, second.status)
        assertEquals(1, synthesizer.calls, "the second call must be a cache hit")
        assertNotNull(generator.findCached(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f))
        assertEquals(1_000L, second.durationMs, "the duration comes from the cached WAV header")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a word cache lookup waits for the sentence WAV to finish`() = runTest {
        val finishWrite = CompletableDeferred<Unit>()
        val synthesizer = PartialWriteSynthesizer(Outcome.SUCCESS, finishWrite = finishWrite)
        val generator = TtsAudioGeneratorCore(
            synthesizer = synthesizer,
            cache = store,
            ioContext = StandardTestDispatcher(testScheduler),
        )

        val sentence = async { generator.synthesize(TEXT, VOICE_ID, 1f, 1f, language = null) }
        runCurrent()
        val file = assertNotNull(synthesizer.writtenFile)
        val prefixSize = assertNotNull(systemFileSystem.metadata(file).size)
        val lookup = async { generator.findCached(TEXT, VOICE_ID, 1f, 1f) }
        runCurrent()

        assertFalse(lookup.isCompleted, "the word preview must not read an incomplete sentence")
        finishWrite.complete(Unit)
        assertEquals(TtsSynthesisStatus.SUCCESS, sentence.await().status)
        assertEquals(file, lookup.await())
        assertTrue(assertNotNull(systemFileSystem.metadata(file).size) > prefixSize)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a cancelled word lookup waits to release its cache lock reference`() = runTest {
        val finishWrite = CompletableDeferred<Unit>()
        val registryMutex = Mutex()
        val generator = TtsAudioGeneratorCore(
            synthesizer = PartialWriteSynthesizer(Outcome.SUCCESS, finishWrite = finishWrite),
            cache = store,
            ioContext = StandardTestDispatcher(testScheduler),
            lockRegistryMutex = registryMutex,
        )
        val sentence = async { generator.synthesize(TEXT, VOICE_ID, 1f, 1f, language = null) }
        runCurrent()
        val lookup = async { generator.findCached(TEXT, VOICE_ID, 1f, 1f) }
        runCurrent()
        assertFalse(lookup.isCompleted)

        registryMutex.lock()
        try {
            lookup.cancel()
            runCurrent()
            assertFalse(lookup.isCompleted, "the lookup must release its registry reference before finishing")
        } finally {
            registryMutex.unlock()
            finishWrite.complete(Unit)
        }

        lookup.join()
        assertEquals(TtsSynthesisStatus.SUCCESS, sentence.await().status)
    }

    @Test
    fun `a playback request reads the model version once even with two pitches`() = runTest {
        val synthesizer = PartialWriteSynthesizer(outcome = Outcome.SUCCESS)
        val generator = TtsAudioGeneratorCore(synthesizer = synthesizer, cache = store)

        val result = generator.synthesizeForPlayback(TEXT, VOICE_ID, 1f, 1f, 1.2f, language = null)

        assertEquals(TtsSynthesisStatus.SUCCESS, result.status)
        assertEquals(1, synthesizer.versionLookups)
    }

    @Test
    fun `silent neural audio an old build cached is made again`() = runTest {
        val synthesizer = PartialWriteSynthesizer(outcome = Outcome.SUCCESS, silent = true)
        val generator = TtsAudioGeneratorCore(synthesizer = synthesizer, cache = store)

        generator.synthesize(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)
        assertNull(generator.findCached(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f))
        generator.synthesize(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)

        assertEquals(2, synthesizer.calls)
    }

    @Test
    fun `a read that finds old silence leaves the file for the locked synthesis`() = runTest {
        val synthesizer = PartialWriteSynthesizer(outcome = Outcome.SUCCESS, silent = true)
        val generator = TtsAudioGeneratorCore(synthesizer = synthesizer, cache = store)

        generator.synthesize(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)
        assertNull(generator.findCached(text = TEXT, voiceId = VOICE_ID, rate = 1f, pitch = 1f))

        assertTrue(systemFileSystem.exists(checkNotNull(synthesizer.writtenFile)))
    }

    @Test
    fun `the short silence of a text with letters but no tokens stays cached`() = runTest {
        // 0.25 s at 44100 Hz: what the voices give text such as a script they have no tokens for.
        val synthesizer = PartialWriteSynthesizer(Outcome.SUCCESS, silent = true, dataBytes = 22_050)
        val generator = TtsAudioGeneratorCore(synthesizer = synthesizer, cache = store)

        generator.synthesize(text = "\u7B2C\u4E00\u7AE0", voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)
        generator.synthesize(text = "\u7B2C\u4E00\u7AE0", voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)

        assertEquals(1, synthesizer.calls)
        assertNotNull(generator.findCached(text = "\u7B2C\u4E00\u7AE0", voiceId = VOICE_ID, rate = 1f, pitch = 1f))
    }

    @Test
    fun `nothing-to-say silence stays cached`() = runTest {
        val synthesizer = PartialWriteSynthesizer(outcome = Outcome.SUCCESS, silent = true)
        val generator = TtsAudioGeneratorCore(synthesizer = synthesizer, cache = store)

        generator.synthesize(text = ">", voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)
        generator.synthesize(text = ">", voiceId = VOICE_ID, rate = 1f, pitch = 1f, language = null)

        assertEquals(1, synthesizer.calls)
    }

    @Test
    fun `silence from a system voice stays cached`() = runTest {
        val synthesizer = PartialWriteSynthesizer(outcome = Outcome.SUCCESS, silent = true)
        val generator = TtsAudioGeneratorCore(synthesizer = synthesizer, cache = store)

        generator.synthesize(text = TEXT, voiceId = "system", rate = 1f, pitch = 1f, language = null)
        generator.synthesize(text = TEXT, voiceId = "system", rate = 1f, pitch = 1f, language = null)

        assertEquals(1, synthesizer.calls)
    }

    @Test
    fun `RA-56 - Supertonic above 1 point 5 is synthesized at 1 point 5 and shares the 1 point 5 clip`() = runTest {
        val synthesizer = PartialWriteSynthesizer(outcome = Outcome.SUCCESS)
        val generator = TtsAudioGeneratorCore(synthesizer = synthesizer, cache = store)

        generator.synthesize(text = TEXT, voiceId = SUPERTONIC, rate = 2f, pitch = 1f, language = null)

        assertEquals(1.5f, synthesizer.lastRate)
        assertEquals(
            generator.preparedKey(TEXT, SUPERTONIC, 1.5f, 1f, language = null),
            generator.preparedKey(TEXT, SUPERTONIC, 2f, 1f, language = null),
            "2.0 and 1.5 are the same audio",
        )
        generator.synthesize(text = TEXT, voiceId = SUPERTONIC, rate = 1.5f, pitch = 1f, language = null)
        assertEquals(1, synthesizer.calls, "1.5 plays the clip made for 2.0")

        generator.synthesize(text = TEXT, voiceId = SUPERTONIC, rate = 1.2f, pitch = 1f, language = null)
        assertEquals(1.2f, synthesizer.lastRate, "at or under the cap nothing changes")
    }

    @Test
    fun `RA-56 - Kokoro at 2 point 0 is still synthesized at 2 point 0`() = runTest {
        val synthesizer = PartialWriteSynthesizer(outcome = Outcome.SUCCESS)
        val generator = TtsAudioGeneratorCore(synthesizer = synthesizer, cache = store)

        generator.synthesize(text = TEXT, voiceId = VOICE_ID, rate = 2f, pitch = 1f, language = null)

        assertEquals(2f, synthesizer.lastRate)
        assertNotEquals(generator.preparedKey(TEXT, VOICE_ID, 1.5f, 1f, language = null), generator.preparedKey(TEXT, VOICE_ID, 2f, 1f, language = null))
    }

    private enum class Outcome { SUCCESS, ERROR, CANCELLED, THROW }

    /**
     * Writes to the output file the way a neural engine does — the file is the cache entry —
     * and only then reports its outcome.
     */
    private class PartialWriteSynthesizer(
        private val outcome: Outcome,
        private val silent: Boolean = false,
        private val dataBytes: Int = 88_200,
        private val finishWrite: CompletableDeferred<Unit>? = null,
    ) : TtsSynthesizer {

        var calls: Int = 0
            private set

        var versionLookups = 0
            private set

        var writtenFile: Path? = null
            private set

        var lastRate: Float? = null
            private set

        override fun isReady(): Boolean = true

        override suspend fun awaitReady(timeoutMs: Long): Boolean = true

        override fun availableVoices(): List<TtsVoice> = emptyList()

        override fun defaultVoice(): TtsVoice? = null

        override fun activeModelVersion(voiceId: String?): String? {
            versionLookups++
            return null
        }

        override suspend fun synthesize(
            text: String,
            voiceId: String?,
            rate: Float,
            pitch: Float,
            outputFile: Path,
            language: String?,
        ): TtsSynthesisResult {
            calls++
            lastRate = rate
            writtenFile = outputFile
            if (outcome == Outcome.SUCCESS) {
                val wav = wavBytes(data = ByteArray(dataBytes) { if (silent) 0 else 1 })
                if (finishWrite != null) {
                    outputFile.writeBytes(wav.copyOf(wav.size / 2))
                    finishWrite.await()
                }
                outputFile.writeBytes(wav)
                return TtsSynthesisResult(status = TtsSynthesisStatus.SUCCESS, file = outputFile)
            }
            outputFile.writeBytes(byteArrayOf(1, 2, 3, 4))
            return when (outcome) {
                Outcome.ERROR -> TtsSynthesisResult(
                    status = TtsSynthesisStatus.ERROR,
                    error = "failed to save audio",
                )

                Outcome.CANCELLED -> TtsSynthesisResult(
                    status = TtsSynthesisStatus.CANCELLED,
                    error = "stopped",
                )

                Outcome.THROW -> error("synthesis blew up")
                Outcome.SUCCESS -> error("unreachable")
            }
        }

        override fun stop() = Unit

        override suspend fun release() = Unit
    }

    private companion object {
        const val NOW_MS = 1_700_000_000_000L
        const val TEXT = "A sentence that fails."
        const val VOICE_ID = "kokoro:0"
        const val SUPERTONIC = "supertonic:9"
    }
}
