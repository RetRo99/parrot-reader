package com.retro99.reader.ui.tts

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.Path
import okio.Path.Companion.toOkioPath

/**
 * dfix-play-stuck: a live sentence gets its first sound promptly while a preparation job works,
 * also when the preparation is on the very sentence the reader needs (same text, same voice).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsAudioGeneratorLivePriorityTest {

    private val directory: File = Files.createTempDirectory("tts-generator-live-priority").toFile()
    private val cache = TtsAudioCacheStore(directory = directory.toOkioPath(), now = { 1_700_000_000_000L })
    private val prepared = TtsPreparedStore(File(directory, "prepared").apply { mkdirs() })
    private val encoder = TtsPreparedAudioEncoder { _, output ->
        output.toFile().writeBytes(byteArrayOf(9, 9, 9))
        PreparedAudioEncoding.Success(output, 1_000)
    }

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun `live waits no longer than its own synthesis while preparation is busy on the same sentence`() = runTest {
        val synthesizer = TimedSynthesizer(preparationMs = 8_000, liveMs = 1_000)
        val generator = TtsAudioGeneratorCore(
            synthesizer, cache, prepared, encoder, ioContext = StandardTestDispatcher(testScheduler),
        )
        val id = begin(generator, TEXT, OTHER)
        launch { generator.prepareSentence(id, TEXT, VOICE, 1f, 1f, language = null) }
        runCurrent()
        assertEquals(1, synthesizer.started, "the preparation sentence is in flight")

        val requestedAt = currentTime
        var liveDoneAt = -1L
        launch {
            generator.synthesize(TEXT, VOICE, 1f, 1f, language = null)
            liveDoneAt = currentTime
        }
        advanceUntilIdle()

        val waited = liveDoneAt - requestedAt
        assertTrue(waited in 0..1_500, "live first sound after $waited ms (-1: never), its own synthesis takes 1000 ms")
    }

    @Test
    fun `live waits no longer than its own synthesis while preparation is busy on another sentence`() = runTest {
        val synthesizer = TimedSynthesizer(preparationMs = 8_000, liveMs = 1_000)
        val generator = TtsAudioGeneratorCore(
            synthesizer, cache, prepared, encoder, ioContext = StandardTestDispatcher(testScheduler),
        )
        val id = begin(generator, TEXT, OTHER)
        launch { generator.prepareSentence(id, OTHER, VOICE, 1f, 1f, language = null) }
        runCurrent()

        val requestedAt = currentTime
        var liveDoneAt = -1L
        launch {
            generator.synthesize(TEXT, VOICE, 1f, 1f, language = null)
            liveDoneAt = currentTime
        }
        advanceUntilIdle()

        val waited = liveDoneAt - requestedAt
        assertTrue(waited in 0..1_500, "live first sound after $waited ms (-1: never), its own synthesis takes 1000 ms")
    }

    @Test
    fun `a cancelled preparation leaves no prepared-synthesis file behind`() = runTest {
        val synthesizer = TimedSynthesizer(preparationMs = 8_000, liveMs = 1_000, writeFirst = true)
        val generator = TtsAudioGeneratorCore(
            synthesizer, cache, prepared, encoder, ioContext = StandardTestDispatcher(testScheduler),
        )
        val id = begin(generator, TEXT)
        val job = launch { generator.prepareSentence(id, TEXT, VOICE, 1f, 1f, language = null) }
        runCurrent()
        assertEquals(1, synthesizer.started)
        assertEquals(1, tempFiles().size, "the engine's partial output exists while it works")
        job.cancelAndJoin()
        assertEquals(emptyList(), tempFiles())
    }

    @Test
    fun `a preparation preempted by a live sentence finishes and leaves no prepared-synthesis file`() = runTest {
        val synthesizer = TimedSynthesizer(preparationMs = 8_000, liveMs = 1_000, writeFirst = true)
        val generator = TtsAudioGeneratorCore(
            synthesizer, cache, prepared, encoder, ioContext = StandardTestDispatcher(testScheduler),
        )
        val id = begin(generator, TEXT, OTHER)
        launch { generator.prepareSentence(id, OTHER, VOICE, 1f, 1f, language = null) }
        runCurrent()
        launch { generator.synthesize(TEXT, VOICE, 1f, 1f, language = null) }
        advanceUntilIdle()
        assertEquals(emptyList(), tempFiles())
    }

    @Test
    fun `two preparations of one sentence leave one valid prepared entry`() = runTest {
        val synthesizer = TimedSynthesizer(preparationMs = 2_000, liveMs = 1_000)
        val generator = TtsAudioGeneratorCore(
            synthesizer, cache, prepared, encoder, ioContext = StandardTestDispatcher(testScheduler),
        )
        val id = begin(generator, TEXT)
        launch { generator.prepareSentence(id, TEXT, VOICE, 1f, 1f, language = null) }
        launch { generator.prepareSentence(id, TEXT, VOICE, 1f, 1f, language = null) }
        advanceUntilIdle()
        val key = generator.preparedKeyFor(TEXT, PreparedVoiceSettings(VOICE, null, 1f, 1f), null)
        val entry = prepared.findAudio(id, key)
        assertTrue(entry != null && entry.file.toFile().length() > 0, "the entry exists and is not empty")
        assertEquals(1, directory.walkTopDown().count { it.isFile && it.extension == PREPARED_AUDIO_EXTENSION })
        assertEquals(emptyList(), tempFiles())
    }

    private fun tempFiles() = directory.walkTopDown().filter { it.isFile && it.name.startsWith("prepared-synthesis-") }.map { it.name }.toList()

    private fun begin(generator: TtsAudioGeneratorCore, vararg texts: String): PreparedChapterId {
        val id = PreparedChapterId("book", "local", "chapter.xhtml")
        val settings = PreparedVoiceSettings(VOICE, null, 1f, 1f)
        prepared.begin(id, settings, texts.map { generator.preparedKeyFor(it, settings, null) })
        return id
    }

    /** A preparation sentence takes [preparationMs], a live one [liveMs]; both can be cancelled, as a terminated ONNX run can. */
    private class TimedSynthesizer(private val preparationMs: Long, private val liveMs: Long, private val writeFirst: Boolean = false) : TtsSynthesizer {
        var started = 0
        override fun isReady() = true
        override suspend fun awaitReady(timeoutMs: Long) = true
        override fun availableVoices(): List<TtsVoice> = emptyList()
        override fun defaultVoice(): TtsVoice? = null
        override suspend fun synthesize(
            text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?,
        ): TtsSynthesisResult {
            started++
            if (writeFirst) outputFile.toFile().writeBytes(byteArrayOf(1))
            // The generator names a preparation's private file "prepared-synthesis-*": that is how the fake tells them apart.
            delay(if (outputFile.name.startsWith("prepared-synthesis-")) preparationMs else liveMs)
            outputFile.toFile().writeBytes(wavBytes(data = ByteArray(44_100)))
            return TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, outputFile)
        }
        override fun stop() = Unit
        override suspend fun release() = Unit
    }

    private companion object {
        const val TEXT = "Der Hund schläft im Garten."
        const val OTHER = "Another sentence."
        const val VOICE = "kokoro:0"
    }
}
