package com.retro99.reader.ui.tts

import kotlinx.coroutines.test.runTest
import okio.Path
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OwnVoiceRouterTest {
    private class Fake(val name: String, private val voices: List<TtsVoice> = emptyList()) : NeuralTtsSynthesizer {
        val calls = mutableListOf<String>()
        private fun ok(call: String): TtsSynthesisResult { calls += call; return TtsSynthesisResult(TtsSynthesisStatus.SUCCESS) }
        override fun isReady() = true
        override suspend fun awaitReady(timeoutMs: Long): Boolean { calls += "awaitReady"; return true }
        override fun availableVoices() = voices
        override fun defaultVoice(): TtsVoice? = null
        override suspend fun resolveSystemVoiceIdentity(voiceId: String?): TtsSystemVoiceIdentity? {
            calls += "systemVoiceIdentity"
            return TtsSystemVoiceIdentity("engine", "system:en", "en-US")
        }
        override suspend fun prepareVoice(voiceId: String?, updateToLatest: Boolean, onProgress: (TtsPreparationProgress) -> Unit): Boolean { calls += "prepare"; return true }
        override suspend fun synthesize(text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?) = ok("synthesize")
        override suspend fun synthesizeIfDownloaded(text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?) = ok("synthesizeIfDownloaded")
        override suspend fun warmUp(voiceId: String?): Boolean { calls += "warmUp"; return true }
        override fun activeModelVersion(voiceId: String?): String { calls += "modelVersion"; return name }
        override fun stop() { calls += "stop" }
        override suspend fun release() { calls += "release" }
    }

    private val system = Fake("system")
    private val kokoro = Fake("kokoro")
    private val own = Fake("own", listOf(OWN_VOICE_ENTRY.copy(isDownloaded = true)))
    private val router = TtsSynthesizerRouter(system, kokoro, Fake("supertonic"), ownVoiceSynthesizer = own)
    private val out = "/tmp/out.wav".toPath()

    @Test
    fun `all six engines route their voice ids with endpoint and own voice present together`() = runTest {
        val ids = listOf("system:en", "kokoro:af_heart", "supertonic:0", ARTUR_VOICE_ID, ENDPOINT_VOICE_ID, OWN_VOICE_ID)
        val engines = ids.map { id -> Fake(id, listOf(TtsVoice(id = id, name = id, locale = "en"))) }
        val all = TtsSynthesizerRouter(engines[0], engines[1], engines[2], engines[3], engines[4], engines[5])
        assertEquals(ids, all.availableVoices().map { it.id })

        for ((index, id) in ids.withIndex()) {
            engines.forEach { it.calls.clear() }
            assertEquals(TtsSynthesisStatus.SUCCESS, all.synthesize("Hello there.", id, 1f, 1f, out, "en").status, id)
            assertTrue(all.prepareVoice(id, false) {}, id)
            assertEquals(index != 0, all.warmUp(id), id)
            assertEquals(if (index == 0) null else id, all.activeModelVersion(id), id)
            engines.forEachIndexed { engineIndex, engine ->
                val expected = when {
                    engineIndex != index -> emptyList()
                    index == 0 -> listOf("synthesize", "awaitReady")
                    else -> listOf("synthesize", "prepare", "warmUp", "modelVersion")
                }
                assertEquals(expected, engine.calls, "$id routed to ${engine.name}")
            }
        }
    }

    @Test
    fun `the own voice id is recognised`() {
        assertTrue(OWN_VOICE_ID.isOwnVoice())
        assertTrue(!"kokoro:af_heart".isOwnVoice() && !null.isOwnVoice())
    }

    @Test
    fun `an own voice sentence goes to the own engine and nowhere else`() = runTest {
        router.synthesize("Hello there my friend.", OWN_VOICE_ID, 1f, 1f, out, "en")
        assertEquals(listOf("synthesize"), own.calls)
        assertEquals(emptyList(), system.calls)
        assertEquals(emptyList(), kokoro.calls)
    }

    @Test
    fun `an own voice start does not query the Android system engine`() = runTest {
        assertNull(router.resolveSystemVoiceIdentity(OWN_VOICE_ID))
        assertTrue(system.calls.isEmpty())
        assertEquals("system:en", router.resolveSystemVoiceIdentity("system:en")?.voiceName)
        assertEquals(listOf("systemVoiceIdentity"), system.calls)
    }

    @Test
    fun `automatic synthesis never uses the own voice`() = runTest {
        val result = router.synthesizeAutomatic("Hello there my friend.", OWN_VOICE_ID, 1f, 1f, null, out, "en")
        assertEquals(TtsSynthesisStatus.ERROR, result.status)
        assertEquals(emptyList(), own.calls)
        assertEquals(emptyList(), system.calls)
    }

    @Test
    fun `the own voice is in the voice list`() = assertEquals(listOf(OWN_VOICE_ID), router.availableVoices().map { it.id })

    @Test
    fun `preparing and warming the own voice reach the own engine`() = runTest {
        router.prepareVoice(OWN_VOICE_ID, false) {}
        router.warmUp(OWN_VOICE_ID)
        assertEquals(listOf("prepare", "warmUp"), own.calls)
        assertEquals(emptyList(), system.calls)
    }

    @Test
    fun `German text is refused before the engine runs`() = runTest {
        val result = router.synthesize("Guten Tag, mein Freund.", OWN_VOICE_ID, 1f, 1f, out, "de")
        assertEquals(TtsSynthesisStatus.ERROR, result.status)
        assertEquals(OWN_VOICE_NOT_ENGLISH_ERROR, result.error)
        assertEquals(emptyList(), own.calls)
    }

    @Test
    fun `automatic synthesis for a non English book is refused too`() = runTest {
        val result = router.synthesizeAutomatic("Dober dan.", OWN_VOICE_ID, 1f, 1f, null, out, "sl-SI")
        assertEquals(TtsSynthesisStatus.ERROR, result.status)
        assertEquals(emptyList(), own.calls)
    }

    @Test
    fun `English regional tags are let through`() = runTest {
        router.synthesize("Hello there my friend.", OWN_VOICE_ID, 1f, 1f, out, "en-GB")
        router.synthesize("Hello there my friend.", OWN_VOICE_ID, 1f, 1f, out, "eng")
        assertEquals(listOf("synthesize", "synthesize"), own.calls)
    }

    @Test
    fun `an unknown language is refused before the engine runs`() = runTest {
        val result = router.synthesize("Dober dan, prijatelj.", OWN_VOICE_ID, 1f, 1f, out, null)
        assertEquals(TtsSynthesisStatus.ERROR, result.status)
        assertEquals(OWN_VOICE_NOT_ENGLISH_ERROR, result.error)
        assertEquals(emptyList(), own.calls)
    }

    @Test
    fun `an unknown language with an English book language detected is let through`() {
        assertEquals(null, ownVoiceRefusal(null, detectedLanguage = "en"))
        assertEquals(OWN_VOICE_NOT_ENGLISH_ERROR, ownVoiceRefusal(null, detectedLanguage = "sl"))
        assertEquals(OWN_VOICE_NOT_ENGLISH_ERROR, ownVoiceRefusal(null, detectedLanguage = null))
        assertEquals(OWN_VOICE_NOT_ENGLISH_ERROR, ownVoiceRefusal("de", detectedLanguage = "en"))
        assertEquals(OWN_VOICE_NOT_ENGLISH_ERROR, ownVoiceRefusal("", detectedLanguage = null))
    }

    @Test
    fun `other voices are not affected by the language rule`() = runTest {
        router.synthesize("Guten Tag.", "kokoro:af_heart", 1f, 1f, out, "de")
        assertEquals(listOf("synthesize"), kokoro.calls)
    }

    @Test
    fun `stop and release reach the own engine`() = runTest {
        router.stop()
        router.release()
        assertEquals(listOf("stop", "release"), own.calls)
    }
}
