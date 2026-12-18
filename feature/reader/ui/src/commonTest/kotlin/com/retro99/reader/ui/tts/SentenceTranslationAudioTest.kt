package com.retro99.reader.ui.tts

import com.retro99.base.ui.translate.SentenceTranslator
import com.retro99.base.ui.translate.TranslationFailure
import com.retro99.base.ui.translate.TranslationResult
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

internal class FakeSentenceTranslator : SentenceTranslator {
    override val available = true
    val calls = mutableListOf<Triple<String, String, String>>()
    var failure: TranslationFailure? = null
    var throwing = false
    var closed = 0
    val warmed = mutableListOf<Pair<String, String>>()
    override suspend fun warmUp(from: String, to: String) { warmed += from to to }
    override fun close() { closed++ }
    override fun supports(language: String) = true
    override fun modelSizeMb(language: String): Int? = 30
    override suspend fun downloaded(): Set<String> = emptySet()
    override suspend fun download(language: String): TranslationFailure? = null
    override suspend fun delete(language: String) = Unit
    override suspend fun translate(text: String, from: String, to: String): TranslationResult {
        calls += Triple(text, from, to)
        if (throwing) error("boom")
        return failure?.let { TranslationResult.Failure(it) } ?: TranslationResult.Text("[$to] $text")
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SentenceTranslationAudioTest {
    private val directory = createTestDirectory("tr-audio")
    private val source = FakeSentenceAudioSource(directory)
    private val translator = FakeSentenceTranslator()
    private val hints = mutableListOf<BilingualHint>()
    private val sentences = (0..5).map { TtsSentence(it, "p$it", "Sentence $it.") }
    private val german = TtsVoice("de-a", "German", "de-DE")

    @AfterTest fun tearDown() { directory.deleteTestTree() }

    private fun TestScope.audio(voice: TtsVoice? = german, ahead: Int = 3) = SentenceTranslationAudio(
        scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler)),
        translator = translator, audio = source, from = "en", to = "de",
        voiceFor = { voice }, onHint = { hints += it }, ahead = ahead,
    )

    @Test fun `a clip is the translation spoken by the voice of the target language`() = runTest {
        val clip = audio().clipFor(sentences[0], 1.2f, 1f)
        assertNotNull(clip)
        assertEquals("de-a", clip.voiceId)
        assertEquals(listOf(Triple("Sentence 0.", "en", "de")), translator.calls)
        val request = source.requests.single()
        assertEquals("[de] Sentence 0.", request.text)
        assertEquals("de-a", request.voiceId)
        assertEquals("de", request.language)
        assertEquals(1.2f, request.rate)
    }

    @Test fun `prefetch makes only the next few sentences`() = runTest {
        val audio = audio(ahead = 3)
        audio.prefetch(sentences, from = 0, rate = 1f, pitch = 1f)
        assertEquals(listOf("Sentence 0.", "Sentence 1.", "Sentence 2."), translator.calls.map { it.first })
        audio.prefetch(sentences, from = 1, rate = 1f, pitch = 1f)
        assertEquals(4, translator.calls.size, "only the new sentence 3 is made")
    }

    @Test fun `a sentence asked twice is translated once`() = runTest {
        val audio = audio()
        audio.prefetch(sentences, from = 0, rate = 1f, pitch = 1f)
        audio.clipFor(sentences[0], 1f, 1f)
        audio.clipFor(sentences[0], 1f, 1f)
        assertEquals(1, translator.calls.count { it.first == "Sentence 0." })
    }

    @Test fun `no voice of the language gives no clip and one hint for many sentences`() = runTest {
        val audio = audio(voice = null)
        assertNull(audio.clipFor(sentences[0], 1f, 1f))
        assertNull(audio.clipFor(sentences[1], 1f, 1f))
        assertEquals(listOf(BilingualHint.NoVoice), hints)
        assertEquals(emptyList(), translator.calls)
    }

    @Test fun `a missing model gives no clip and one hint`() = runTest {
        translator.failure = TranslationFailure.ModelMissing
        val audio = audio()
        assertNull(audio.clipFor(sentences[0], 1f, 1f))
        assertNull(audio.clipFor(sentences[1], 1f, 1f))
        assertEquals(listOf(BilingualHint.NoModel), hints)
    }

    @Test fun `a failing translation is a missing clip and not an exception`() = runTest {
        translator.throwing = true
        assertNull(audio().clipFor(sentences[0], 1f, 1f))
    }

    @Test fun `a failing voice is a missing clip`() = runTest {
        source.failingTexts += "[de] Sentence 0."
        assertNull(audio().clipFor(sentences[0], 1f, 1f))
    }

    @Test fun `a clip made at another rate is made again at the new rate`() = runTest {
        val audio = audio()
        audio.clipFor(sentences[0], 1f, 1f)
        audio.clipFor(sentences[0], 1.5f, 1f)
        assertEquals(listOf(1f, 1.5f), source.requests.map { it.rate })
    }

    @Test fun `a prefetch at another rate drops the clips of the old rate`() = runTest {
        val audio = audio()
        audio.prefetch(sentences, from = 0, rate = 1f, pitch = 1f)
        audio.prefetch(sentences, from = 0, rate = 1.5f, pitch = 1f)
        assertEquals(listOf(1f, 1f, 1f, 1.5f, 1.5f, 1.5f), source.requests.map { it.rate })
    }
}
