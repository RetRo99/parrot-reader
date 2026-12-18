package com.retro99.reader.ui.tts

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** R16 with R10: preparing never makes the one loaded neural engine swap on every sentence. */
class AwaitOwnNeuralEngineTest {
    private val session = MutableStateFlow(true)
    private var live: String? = "${SUPERTONIC_VOICE_PREFIX}F1"

    @Test
    fun `a Kokoro chapter waits while live reading uses Supertonic and goes on when it stops`() = runTest {
        val wait = async { awaitOwnNeuralEngine("${KOKORO_VOICE_PREFIX}3", session) { live } }
        runCurrent()
        assertFalse(wait.isCompleted)
        session.value = false
        runCurrent()
        assertTrue(wait.isCompleted)
    }

    @Test
    fun `the same engine and the system voice never wait`() = runTest {
        awaitOwnNeuralEngine("${SUPERTONIC_VOICE_PREFIX}M2", session) { live }
        awaitOwnNeuralEngine("com.apple.voice.compact.en-US.Samantha", session) { live }
        live = "com.apple.voice.compact.en-US.Samantha"
        awaitOwnNeuralEngine("${KOKORO_VOICE_PREFIX}3", session) { live }
    }
}
