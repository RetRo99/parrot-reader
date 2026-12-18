package com.retro99.reader.ui.tts

import okio.Path
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class TtsPreparedGeneratorTest {
    private val root = Files.createTempDirectory("prepared-generator").toFile()
    private val cache = TtsAudioCacheStore(File(root, "cache").apply { mkdirs() }.toOkioPath())
    private val store = TtsPreparedStore(File(root, "prepared"))
    private val id = PreparedChapterId("book", null, "chapter")
    private val systemIdentity = TtsSystemVoiceIdentity("engine", "system", "en-US")
    private val synth = Synth(systemIdentity)
    private var encodes = 0
    private var encodeFails = false
    private val encoder = TtsPreparedAudioEncoder { _, out ->
        encodes++
        if (encodeFails) PreparedAudioEncoding.Failure else {
            out.writeBytes(byteArrayOf(1, 2, 3))
            PreparedAudioEncoding.Success(out, 1_020)
        }
    }
    private val generator = TtsAudioGeneratorCore(synth, cache, store, encoder)
    private val settings = PreparedVoiceSettings("system", "v1", 1f, 1f)
    private fun key(text: String = "Sentence.", settings: PreparedVoiceSettings = this.settings) =
        cache.key(settings.voiceId.orEmpty(), settings.modelVersion, settings.rate, settings.pitch, text)

    @AfterTest fun cleanup() { root.deleteRecursively() }

    @Test fun `prepared hit precedes cache and synthesis and word lookup remains cache only`() = runTest {
        seed()
        val result = generator.synthesize("Sentence.", "system", 1f, 1f, language = null)
        assertEquals(assertNotNull(store.lookup(key())).file, result.file)
        assertEquals(1_020L, result.durationMs)
        assertEquals(0, synth.calls)
        assertNull(generator.findCached("Sentence.", "system", 1f, 1f))
        cache.fileFor(key()).writeBytes(wavBytes(88_200))
        assertEquals(assertNotNull(store.lookup(key())).file, generator.synthesize("Sentence.", "system", 1f, 1f, language = null).file)
    }

    @Test fun `changed sentence chunks fall back to live synthesis instead of stale prepared audio`() = runTest {
        val oldText = "Dr. Smith paid \$3.50. He left."
        val oldKey = key(oldText)
        val oldAudio = File(root, "old-prepared.m4a").apply { writeBytes(byteArrayOf(9, 8, 7)) }
        store.begin(id, settings, listOf(oldKey))
        store.add(id, oldKey, oldAudio, 2_000)
        store.markComplete(id)
        val oldPreparedAudio = assertNotNull(store.lookup(id, oldKey)).file

        val chunks = TtsSentenceChunker.chunk(oldText)
        val audio = chunks.map { sentence -> generator.synthesize(sentence, "system", 1f, 1f, language = null) }

        assertEquals(listOf("Dr. Smith paid \$3.50.", "He left."), chunks)
        assertEquals(chunks, synth.order)
        assertEquals(2, synth.calls)
        assertFalse(audio.any { result -> result.file == oldPreparedAudio })
        assertEquals(PreparedChapterState.Ready(3), store.state(id, settings))
    }

    @Test fun `voice model rate and pitch changes miss prepared audio`() = runTest {
        seed()
        generator.synthesize("Sentence.", "other", 1f, 1f, language = null)
        generator.synthesize("Sentence.", "system", 1.1f, 1f, language = null)
        generator.synthesize("Sentence.", "system", 1f, 1.2f, language = null)
        synth.version = "v2"
        generator.synthesize("Sentence.", "system", 1f, 1f, language = null)
        assertEquals(4, synth.calls)
    }

    @Test fun `preparation uses a cached WAV then skips already prepared audio`() = runTest {
        store.begin(id, settings, listOf(key()))
        cache.fileFor(key()).writeBytes(wavBytes(88_200))
        assertIs<PreparedAudioEncoding.Success>(generator.prepareSentence(id, "Sentence.", "system", 1f, 1f, language = null))
        assertIs<PreparedAudioEncoding.Success>(generator.prepareSentence(id, "Sentence.", "system", 1f, 1f, language = null))
        assertEquals(0, synth.calls)
        assertEquals(1, encodes)
        assertEquals(PreparedChapterState.Partial(1, 1), store.state(id, settings))
    }

    @Test fun `preparation synthesizes encodes and serves measured prepared duration`() = runTest {
        store.begin(id, settings, listOf(key()))
        assertIs<PreparedAudioEncoding.Success>(generator.prepareSentence(id, "Sentence.", "system", 1f, 1f, language = null))
        assertEquals(1, synth.calls)
        assertEquals(1, encodes)
        assertEquals(1_020L, generator.synthesize("Sentence.", "system", 1f, 1f, language = null).durationMs)
        assertEquals(1, synth.calls)
        assertEquals(setOf("${key()}.wav"), cache.fileFor(key()).parentFile!!.list()!!.toSet())
    }

    @Test fun `automatic generation uses the automatic budgeted storage path`() = runTest {
        store.beginAutomatic(id, settings, listOf(key()))

        assertIs<PreparedAudioEncoding.Success>(
            generator.prepareAutomaticSentenceMeasured(
                id, "Sentence.", "system", 1f, 1f, currentlyPlaying = null, checkpointHref = "current.xhtml",
                expectedSystemVoiceIdentity = systemIdentity,
                language = null,
            ).encoding,
        )

        assertEquals(true, store.isPreparedAutomatically(id))
        assertEquals(true, store.storageBreakdown().automaticBytes > 0)
    }

    @Test fun `a cache directory Android trimmed away is made again for automatic and manual work`() = runTest {
        store.beginAutomatic(id, settings, listOf(key()))
        cache.fileFor(key()).parentFile!!.deleteRecursively()

        assertIs<PreparedAudioEncoding.Success>(
            generator.prepareAutomaticSentenceMeasured(
                id, "Sentence.", "system", 1f, 1f, currentlyPlaying = null, checkpointHref = "current.xhtml",
                expectedSystemVoiceIdentity = systemIdentity,
                language = null,
            ).encoding,
        )

        val manual = PreparedChapterId("book", null, "manual")
        store.begin(manual, settings, listOf(key("Other.")))
        cache.fileFor(key()).parentFile!!.deleteRecursively()

        assertIs<PreparedAudioEncoding.Success>(generator.prepareSentence(manual, "Other.", "system", 1f, 1f, language = null))
    }

    @Test fun `automatic System synthesis uses the no-fallback voice path`() = runTest {
        store.beginAutomatic(id, settings, listOf(key()))

        generator.prepareAutomaticSentenceMeasured(
            id, "Sentence.", "system", 1f, 1f, currentlyPlaying = null, checkpointHref = "current.xhtml",
            expectedSystemVoiceIdentity = systemIdentity,
            language = null,
        )

        assertEquals(1, synth.exactSystemCalls)
    }

    @Test fun `failed synthesis leaves no new file in either store and never encodes`() = runTest {
        store.begin(id, settings, listOf(key())); synth.fails = true
        assertEquals(PreparedAudioEncoding.Failure, generator.prepareSentence(id, "Sentence.", "system", 1f, 1f, language = null))
        assertEquals(1, synth.calls)
        assertEquals(0, encodes)
        assertNull(cache.get(key())); assertNull(store.lookup(key()))
    }

    @Test fun `failed encode removes newly synthesized WAV and publishes no prepared audio`() = runTest {
        store.begin(id, settings, listOf(key())); encodeFails = true
        assertEquals(PreparedAudioEncoding.Failure, generator.prepareSentence(id, "Sentence.", "system", 1f, 1f, language = null))
        assertEquals(1, synth.calls); assertEquals(1, encodes)
        assertNull(cache.get(key())); assertNull(store.lookup(key()))
        assertEquals(emptyList(), cache.fileFor(key()).parentFile!!.list()!!.toList())
    }

    @Test fun `real generator preempts running preparation for live and runs the sentence again after queued preparation`() = runTest {
        val core = TtsAudioGeneratorCore(synth, cache, store, encoder, StandardTestDispatcher(testScheduler))
        val release = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        synth.onCall = { text -> if (text == "first") { entered.complete(Unit); release.await() } }
        store.begin(id, settings, listOf(key("first"), key("second")))
        launch { core.prepareSentence(id, "first", "system", 1f, 1f, language = null) }
        entered.await()
        launch { core.prepareSentence(id, "second", "system", 1f, 1f, language = null) }
        launch { core.synthesize("live", "system", 1f, 1f, language = null) }
        runCurrent()
        assertEquals(listOf("first", "live", "second", "first"), synth.order)
        release.complete(Unit); runCurrent()
        assertEquals(listOf("first", "live", "second", "first"), synth.order)
    }

    @Test fun `preparing the same key in another chapter stores a self contained copy`() = runTest {
        seed()
        val other = id.copy(chapterHref = "other")
        store.begin(other, settings, listOf(key()))
        assertIs<PreparedAudioEncoding.Success>(generator.prepareSentence(other, "Sentence.", "system", 1f, 1f, language = null))
        assertEquals(PreparedChapterState.Partial(1, 1), store.state(other, settings))
        store.delete(id)
        assertNotNull(store.lookup(key()))
        assertEquals(0, synth.calls)
    }

    @Test fun `encode failure cannot delete a WAV handed to live playback during encoding`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val delayedEncoder = TtsPreparedAudioEncoder { _, _ -> entered.complete(Unit); finish.await(); PreparedAudioEncoding.Failure }
        val core = TtsAudioGeneratorCore(synth, cache, store, delayedEncoder, StandardTestDispatcher(testScheduler))
        store.begin(id, settings, listOf(key()))
        launch { core.prepareSentence(id, "Sentence.", "system", 1f, 1f, language = null) }
        entered.await()
        val live = core.synthesize("Sentence.", "system", 1f, 1f, language = null)
        finish.complete(Unit); runCurrent()
        assertEquals(true, assertNotNull(live.file).exists(), "Live playback owns a valid file even when the background encode fails")
        assertNull(store.lookup(key()))
    }

    // RA-42 round 5: a write the fence skipped means the book was deleted; the run ends as a quiet cancel.
    @Test fun `RA-42 round 5 a manual run whose write is fenced ends cancelled not failed`() = runTest {
        val (core, input) = fencedRun(this)
        core.start(input)
        advanceUntilIdle()

        assertIs<TtsChapterPreparationState.Cancelled>(core.state.value, "a deleted book's run is a cancel")
    }

    @Test fun `RA-42 round 5 an automatic slice whose write is fenced ends cancelled not at the storage budget`() = runTest {
        val (core, input) = fencedRun(this)
        val result = core.runAutomaticSlice(input, deadlineMillis = Long.MAX_VALUE)

        assertEquals(TtsAutomaticSliceResult.INTERRUPTED, result, "no budget yield, no failed attempt")
        assertIs<TtsChapterPreparationState.Cancelled>(core.state.value, "a deleted book's slice is a cancel")
    }

    // RA-53: every sentence was written before the delete; only the final writes were fenced.
    @Test fun `RA-53 a manual run whose final writes are fenced ends cancelled with no finished notification`() = runTest {
        val prepared = mutableListOf<PreparedChapterId>()
        val (core, input) = finalWritesFencedRun(this, prepared)
        core.start(input)
        advanceUntilIdle()

        assertIs<TtsChapterPreparationState.Cancelled>(core.state.value, "no finished notification for a deleted book")
        assertEquals(emptyList(), prepared, "a deleted book's chapter is not handed to backup")
    }

    @Test fun `RA-53 an automatic slice whose final writes are fenced is not counted as a prepared chapter`() = runTest {
        val (core, input) = finalWritesFencedRun(this, mutableListOf())
        val result = core.runAutomaticSlice(input, deadlineMillis = Long.MAX_VALUE)

        assertEquals(TtsAutomaticSliceResult.INTERRUPTED, result, "no automatic count for a deleted book")
        assertIs<TtsChapterPreparationState.Cancelled>(core.state.value)
    }

    /** A run whose one sentence is written, after which its book is deleted before the final writes. */
    private fun finalWritesFencedRun(
        test: TestScope,
        prepared: MutableList<PreparedChapterId>,
    ): Pair<TtsChapterPreparationCore, TtsChapterPreparationInput> {
        val writes = TtsPreparedChapterWriteCoordinator()
        val since = writes.bookGeneration(id.bookId)
        val sentences = object : TtsPreparationSentenceSource {
            override fun key(text: String, settings: PreparedVoiceSettings) = this@TtsPreparedGeneratorTest.key(text, settings)
            override suspend fun prepare(id: PreparedChapterId, text: String, settings: PreparedVoiceSettings): PreparedAudioEncoding {
                val key = key(text, settings)
                store.add(id, key, File(root, "sentence.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }, 1_020)
                writes.replaceBook(id.bookId) {} // the delete lands after the last sentence write
                return PreparedAudioEncoding.Success(assertNotNull(store.lookup(id, key)).file, 1_020)
            }
        }
        val chapters = StoreChapters({ store }, writes, { null }) { chapter, _ -> prepared += chapter }
        val core = TtsChapterPreparationCore(sentences, chapters, test, analytics = {}, usableBytes = { Long.MAX_VALUE })
        val input = TtsChapterPreparationInput(
            id, settings, TtsPreparationVoiceKind.SYSTEM, listOf("Sentence."),
            systemVoiceIdentity = systemIdentity, sinceBook = since,
        )
        return core to input
    }

    /** A run of [id]'s book through the real generator, begun before the book's audio was deleted. */
    private fun fencedRun(test: TestScope): Pair<TtsChapterPreparationCore, TtsChapterPreparationInput> {
        val generator = TtsAudioGeneratorCore(synth, cache, store, encoder, StandardTestDispatcher(test.testScheduler))
        val since = generator.writes.bookGeneration(id.bookId)
        generator.writes.replaceBook(id.bookId) {} // the delete, after the run took its generation
        val sentences = object : TtsPreparationSentenceSource {
            override fun key(text: String, settings: PreparedVoiceSettings) = this@TtsPreparedGeneratorTest.key(text, settings)
            override suspend fun prepare(id: PreparedChapterId, text: String, settings: PreparedVoiceSettings) =
                prepareMeasured(id, text, settings).encoding
            override suspend fun prepareMeasured(id: PreparedChapterId, text: String, settings: PreparedVoiceSettings) =
                generator.prepareSentenceMeasured(id, text, settings.voiceId, settings.rate, settings.pitch, null, since)
            override suspend fun prepareAutomaticMeasured(
                id: PreparedChapterId,
                text: String,
                settings: PreparedVoiceSettings,
                checkpointHref: String,
                systemVoiceIdentity: TtsSystemVoiceIdentity?,
            ) = generator.prepareAutomaticSentenceMeasured(
                id, text, settings.voiceId, settings.rate, settings.pitch, null, checkpointHref, systemVoiceIdentity, since,
                language = null,
            )
        }
        val chapters = object : TtsPreparationChapterStore {
            override fun begin(id: PreparedChapterId, settings: PreparedVoiceSettings, keys: List<String>) = Unit
            override fun isPrepared(id: PreparedChapterId, key: String) = false
            override fun markComplete(id: PreparedChapterId) = Unit
            override fun enforceLimit(active: PreparedChapterId) = Unit
        }
        val core = TtsChapterPreparationCore(sentences, chapters, test, analytics = {}, usableBytes = { Long.MAX_VALUE })
        val input = TtsChapterPreparationInput(
            id, settings, TtsPreparationVoiceKind.SYSTEM, listOf("Sentence."),
            systemVoiceIdentity = systemIdentity, sinceBook = since,
        )
        return core to input
    }

    private fun seed() {
        store.begin(id, settings, listOf(key()))
        val audio = File(root, "seed.wav").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        store.add(id, key(), audio, 1_020)
    }

    private class Synth(private val systemIdentity: TtsSystemVoiceIdentity) : TtsSynthesizer {
        var calls = 0
        var exactSystemCalls = 0
        var fails = false
        var version = "v1"
        val order = mutableListOf<String>()
        var onCall: suspend (String) -> Unit = {}
        override fun isReady() = true
        override suspend fun awaitReady(timeoutMs: Long) = true
        override fun availableVoices() = emptyList<TtsVoice>()
        override fun defaultVoice(): TtsVoice? = null
        override fun activeModelVersion(voiceId: String?) = version
        override suspend fun resolveSystemVoiceIdentity(voiceId: String?) = systemIdentity
        override suspend fun synthesize(text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?): TtsSynthesisResult {
            calls++
            order += text
            onCall(text)
            outputFile.writeBytes(wavBytes(88_200))
            return TtsSynthesisResult(if (fails) TtsSynthesisStatus.ERROR else TtsSynthesisStatus.SUCCESS,
                if (fails) null else outputFile, durationMs = 1_000)
        }
        override suspend fun synthesizeExactSystem(
            text: String,
            voiceId: String?,
            rate: Float,
            pitch: Float,
            expectedIdentity: TtsSystemVoiceIdentity,
            outputFile: Path,
            language: String?,
        ): TtsSynthesisResult {
            exactSystemCalls++
            return synthesize(text, voiceId, rate, pitch, outputFile, language)
        }
        override fun stop() = Unit
        override suspend fun release() = Unit
    }
}
