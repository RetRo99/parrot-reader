package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

/** The part of the generator tests that needs the Android-only [TtsPreparedStore]. */
class TtsAudioGeneratorPreparedTest {

    private val directory: File = Files.createTempDirectory("tts-generator-prepared").toFile()
    private val store = TtsAudioCacheStore(directory = directory.toOkioPath(), now = { 1_700_000_000_000L })

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun `saving live audio encodes its WAV without synthesizing the sentence again`() = runTest {
        val prepared = TtsPreparedStore(File(directory, "prepared").apply { mkdirs() })
        val synthesizer = CountingSynthesizer()
        val id = PreparedChapterId("book", "local", "chapter.xhtml")
        val settings = PreparedVoiceSettings(VOICE_ID, null, 1f, 1f)
        val generator = TtsAudioGeneratorCore(
            synthesizer = synthesizer,
            cache = store,
            prepared = prepared,
            encoder = TtsPreparedAudioEncoder { _, output ->
                output.writeBytes(byteArrayOf(1, 2, 3))
                PreparedAudioEncoding.Success(output, 1_000)
            },
        )
        val key = generator.preparedKey(TEXT, VOICE_ID, 1f, 1f, language = null)
        prepared.begin(id, settings, listOf(key))
        val liveWav = File(directory, "heard.wav").apply { writeBytes(wavBytes(dataBytes = 88_200)) }

        val result = generator.saveLiveAudio(id, key, liveWav.toOkioPath())

        assertEquals(PreparedAudioEncoding.Success(File(prepared.chapterFolder(id), "$key.m4a").toOkioPath(), 1_000), result)
        assertEquals(0, synthesizer.calls, "saving uses the live WAV, not a second synthesis")
        assertEquals(PreparedChapterState.Partial(1, 1), prepared.state(id, settings))
    }

    @Test
    fun `a sentence answered from the prepared store is flagged cached and counts as cached`() = runTest {
        val prepared = TtsPreparedStore(File(directory, "prepared").apply { mkdirs() })
        val synthesizer = CountingSynthesizer()
        val id = PreparedChapterId("book", "local", "chapter.xhtml")
        val generator = TtsAudioGeneratorCore(
            synthesizer = synthesizer,
            cache = store,
            prepared = prepared,
            encoder = TtsPreparedAudioEncoder { _, output ->
                output.writeBytes(byteArrayOf(1, 2, 3))
                PreparedAudioEncoding.Success(output, 1_000)
            },
        )
        val key = generator.preparedKey(TEXT, VOICE_ID, 1f, 1f, language = null)
        prepared.begin(id, PreparedVoiceSettings(VOICE_ID, null, 1f, 1f), listOf(key))
        generator.saveLiveAudio(id, key, File(directory, "heard.wav").apply { writeBytes(wavBytes(dataBytes = 88_200)) }.toOkioPath())

        val result = generator.synthesizeForPlayback(TEXT, VOICE_ID, 1f, 1f, 1f, null, false)

        assertEquals(TtsSynthesisStatus.SUCCESS, result.status)
        assertEquals(true, result.cached, "the prepared store answered, so the engine must not take its speed as production")
        assertEquals(true, generator.isCached(TEXT, VOICE_ID, 1f, 1f, null), "a sentence the prepared store holds is not cut into parts")
        assertEquals(0, synthesizer.calls)
    }

    @Test
    fun `a measured preparation keeps its own speech server failure`() = runTest {
        val prepared = TtsPreparedStore(File(directory, "prepared").apply { mkdirs() })
        val generator = TtsAudioGeneratorCore(
            synthesizer = CountingSynthesizer(SpeechFailure.TIMEOUT.name),
            cache = store,
            prepared = prepared,
            encoder = TtsPreparedAudioEncoder { _, _ -> error("Failed synthesis must not reach the encoder") },
        )

        val work = generator.prepareSentenceMeasured(
            PreparedChapterId("book", "local", "chapter.xhtml"), TEXT, "endpoint:test", 1f, 1f, language = "en",
        )

        assertEquals(PreparedAudioEncoding.Failure, work.encoding)
        assertEquals(SpeechFailure.TIMEOUT, work.speechFailure)
    }

    private class CountingSynthesizer(private val error: String = "unused") : TtsSynthesizer {
        var calls: Int = 0
            private set

        override fun isReady(): Boolean = true
        override suspend fun awaitReady(timeoutMs: Long): Boolean = true
        override fun availableVoices(): List<TtsVoice> = emptyList()
        override fun defaultVoice(): TtsVoice? = null
        override suspend fun synthesize(
            text: String,
            voiceId: String?,
            rate: Float,
            pitch: Float,
            outputFile: okio.Path,
            language: String?,
        ): TtsSynthesisResult {
            calls++
            return TtsSynthesisResult(status = TtsSynthesisStatus.ERROR, error = error)
        }

        override fun stop() = Unit
        override suspend fun release() = Unit
    }

    private companion object {
        const val TEXT = "A sentence that fails."
        const val VOICE_ID = "kokoro:0"
    }
}
