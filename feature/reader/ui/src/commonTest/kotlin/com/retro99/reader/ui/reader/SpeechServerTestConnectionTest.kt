package com.retro99.reader.ui.reader

import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointEngine
import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.reader.domain.tts.endpoint.SpeechResult
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class SpeechServerTestConnectionTest {
    private val config = SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", "sk-1")

    private class Engine(val answer: () -> SpeechResult) : SpeechEndpointEngine {
        val sent = mutableListOf<Pair<SpeechEndpointConfig, String>>()
        override suspend fun speak(config: SpeechEndpointConfig, text: String, speed: Float): SpeechResult {
            sent += config to text
            return answer()
        }
    }

    @Test
    fun `the connection test sends the sample sentence and the key and nothing from a book`() = runTest {
        val engine = Engine { SpeechResult.Audio(ByteArray(4)) }
        assertIs<SpeechResult.Audio>(testSpeechServer(engine, config))
        val (sentConfig, text) = engine.sent.single()
        assertEquals(SPEECH_TEST_SENTENCE, text)
        assertEquals("This is a test of your speech server.", text)
        assertEquals("sk-1", sentConfig.apiKey)
    }

    @Test
    fun `a failure of the test is a plain failure and a cancellation is passed on`() = runTest {
        assertEquals(SpeechResult.Failed(SpeechFailure.NETWORK), testSpeechServer(Engine { error("boom") }, config))
        assertEquals(SpeechResult.Failed(SpeechFailure.UNAUTHORIZED), testSpeechServer(Engine { SpeechResult.Failed(SpeechFailure.UNAUTHORIZED) }, config))
        assertFailsWith<CancellationException> { testSpeechServer(Engine { throw CancellationException("stop") }, config) }
    }
}
