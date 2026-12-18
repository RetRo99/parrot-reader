package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointEngine
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointSettings
import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.reader.domain.tts.endpoint.SpeechResult
import com.retro99.reader.domain.tts.endpoint.SpeechServerKind
import com.retro99.reader.domain.tts.endpoint.withKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EndpointSpeechSynthesizerTest {
    private class FakeSettings(initial: SpeechEndpointConfig, accepted: Set<String> = emptySet()) : SpeechEndpointSettings {
        val state = MutableStateFlow(initial)
        val acceptedHosts = MutableStateFlow(accepted)
        override val config: Flow<SpeechEndpointConfig> = state
        override suspend fun current() = state.value
        override suspend fun save(config: SpeechEndpointConfig, keyTyped: Boolean) { state.value = config }
        override suspend fun clear() { state.value = SpeechEndpointConfig() }
        override fun noticeAccepted(origin: String): Flow<Boolean> = acceptedHosts.map { origin.lowercase() in it }
        override suspend fun isNoticeAccepted(origin: String) = origin.lowercase() in acceptedHosts.value
        override suspend fun acceptNotice(origin: String) { acceptedHosts.value += origin.lowercase() }
    }

    private class FakeEngine(var result: () -> SpeechResult) : SpeechEndpointEngine {
        val calls = mutableListOf<Triple<SpeechEndpointConfig, String, Float>>()
        override suspend fun speak(config: SpeechEndpointConfig, text: String, speed: Float): SpeechResult {
            calls += Triple(config, text, speed)
            return result()
        }
    }

    private val wav = ByteArray(100) { it.toByte() }
    private val configured = SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", "sk-1")
    private fun file(): Path = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "endpoint-test-${kotlin.random.Random.nextLong().toULong()}" / "out.wav"

    private fun TestScopeSynth(settings: SpeechEndpointSettings, engine: SpeechEndpointEngine, scope: CoroutineScope) =
        EndpointSpeechSynthesizer(settings, engine, scope)

    @Test
    fun `no voice is offered until a usable server is set up and it follows the setup`() = runTest {
        val settings = FakeSettings(SpeechEndpointConfig())
        val synth = TestScopeSynth(settings, FakeEngine { SpeechResult.Audio(wav) }, CoroutineScope(StandardTestDispatcher(testScheduler) + Job()))
        advanceUntilIdle()
        assertTrue(synth.availableVoices().isEmpty())
        settings.save(configured)
        advanceUntilIdle()
        val voice = synth.availableVoices().single()
        assertEquals(ENDPOINT_VOICE_ID, voice.id)
        assertEquals(NeuralVoicePackage.ENDPOINT, voice.neuralVoicePackage)
        assertTrue(voice.isNeural && voice.isDownloaded && voice.requiresNetwork && !voice.needsDownload)
        assertEquals("af_bella", voice.name)
        settings.save(configured.copy(voice = ""))
        advanceUntilIdle()
        assertTrue(synth.availableVoices().isEmpty())
        settings.save(configured.copy(baseUrl = "http://203.0.113.9/v1"))
        advanceUntilIdle()
        assertTrue(synth.availableVoices().isEmpty(), "a server that may not be reached offers no voice")
    }

    @Test
    fun `a sentence is asked of the server and kept as a wav file`() = runTest {
        val settings = FakeSettings(configured, accepted = setOf(configured.origin!!))
        val engine = FakeEngine { SpeechResult.Audio(wav) }
        val synth = TestScopeSynth(settings, engine, CoroutineScope(StandardTestDispatcher(testScheduler) + Job()))
        val out = file()
        val result = synth.synthesize("Call me Ishmael.", ENDPOINT_VOICE_ID, 1.1f, 1f, out, "en")
        assertEquals(TtsSynthesisStatus.SUCCESS, result.status)
        assertEquals(out, result.file)
        assertContentEquals(wav, systemFileSystem.read(out) { readByteArray() })
        assertEquals(Triple(configured, "Call me Ishmael.", 1.1f), engine.calls.single())
        assertNull(synth.lastEndpointFailure())
        systemFileSystem.deleteRecursively(out.parent!!)
    }

    @Test
    fun `nothing is sent before the notice is accepted on this device for this host`() = runTest {
        val settings = FakeSettings(configured, accepted = setOf("other.example.com"))
        val engine = FakeEngine { SpeechResult.Audio(wav) }
        val synth = TestScopeSynth(settings, engine, CoroutineScope(StandardTestDispatcher(testScheduler) + Job()))
        val out = file()
        val result = synth.synthesize("The text of the book", ENDPOINT_VOICE_ID, 1f, 1f, out, null)
        assertEquals(TtsSynthesisStatus.ERROR, result.status)
        assertTrue(engine.calls.isEmpty())
        assertEquals(SpeechFailure.NOTICE_NEEDED, synth.lastEndpointFailure())
        assertFalse(systemFileSystem.exists(out))
        // The same notice, accepted for the same host: the text goes.
        settings.acceptNotice(configured.origin!!)
        assertEquals(TtsSynthesisStatus.SUCCESS, synth.synthesize("The text of the book", ENDPOINT_VOICE_ID, 1f, 1f, out, null).status)
        assertNull(synth.lastEndpointFailure())
        systemFileSystem.deleteRecursively(out.parent!!)
    }

    @Test
    fun `the notice belongs to the origin so a new port or scheme or host asks again and sends nothing`() = runTest {
        val settings = FakeSettings(configured, accepted = setOf(configured.origin!!))
        val engine = FakeEngine { SpeechResult.Audio(wav) }
        val synth = TestScopeSynth(settings, engine, CoroutineScope(StandardTestDispatcher(testScheduler) + Job()))
        val out = file()
        assertEquals(TtsSynthesisStatus.SUCCESS, synth.synthesize("a", ENDPOINT_VOICE_ID, 1f, 1f, out, null).status)
        for (moved in listOf("https://tts.example.com:8443/v1", "http://192.168.1.20/v1", "https://other.example.com/v1")) {
            settings.save(configured.copy(baseUrl = moved), keyTyped = false)
            val before = engine.calls.size
            assertEquals(TtsSynthesisStatus.ERROR, synth.synthesize("a", ENDPOINT_VOICE_ID, 1f, 1f, out, null).status, moved)
            assertEquals(SpeechFailure.NOTICE_NEEDED, synth.lastEndpointFailure(), moved)
            assertEquals(before, engine.calls.size, "nothing was sent to $moved")
        }
        // The same origin written another way (the default port spelled out, a path) is the same server.
        settings.save(configured.copy(baseUrl = "HTTPS://TTS.example.com:443/other/path"), keyTyped = false)
        assertEquals(TtsSynthesisStatus.SUCCESS, synth.synthesize("a", ENDPOINT_VOICE_ID, 1f, 1f, out, null).status)
        systemFileSystem.deleteRecursively(out.parent!!)
    }

    @Test
    fun `switching to MiMo asks for the notice again for its origin and sends nothing until then`() = runTest {
        val settings = FakeSettings(configured, accepted = setOf(configured.origin!!))
        val engine = FakeEngine { SpeechResult.Audio(wav) }
        val synth = TestScopeSynth(settings, engine, CoroutineScope(StandardTestDispatcher(testScheduler) + Job()))
        val out = file()
        settings.save(configured.withKind(SpeechServerKind.MIMO).copy(apiKey = "sk-mimo"), keyTyped = true)
        assertEquals(TtsSynthesisStatus.ERROR, synth.synthesize("a", ENDPOINT_VOICE_ID, 1f, 1f, out, null).status)
        assertEquals(SpeechFailure.NOTICE_NEEDED, synth.lastEndpointFailure())
        assertTrue(engine.calls.isEmpty())
        settings.acceptNotice("https://api.xiaomimimo.com:443")
        assertEquals(TtsSynthesisStatus.SUCCESS, synth.synthesize("a", ENDPOINT_VOICE_ID, 1f, 1f, out, null).status)
        assertEquals(SpeechServerKind.MIMO, engine.calls.single().first.kind)
        systemFileSystem.deleteRecursively(out.parent!!)
    }

    @Test
    fun `stop ends the request in flight without a failure and without cancelling the caller`() = runTest {
        val settings = FakeSettings(configured, accepted = setOf(configured.origin!!))
        val gate = CompletableDeferred<SpeechResult>()
        var engineCancelled = false
        var started = false
        val engine = object : SpeechEndpointEngine {
            override suspend fun speak(config: SpeechEndpointConfig, text: String, speed: Float): SpeechResult =
                try { started = true; gate.await() } catch (c: kotlinx.coroutines.CancellationException) { engineCancelled = true; throw c }
        }
        val synth = TestScopeSynth(settings, engine, CoroutineScope(StandardTestDispatcher(testScheduler) + Job()))
        val out = file()
        val call = async(StandardTestDispatcher(testScheduler)) { synth.synthesize("x", ENDPOINT_VOICE_ID, 1f, 1f, out, null) }
        advanceUntilIdle()
        assertTrue(started && !call.isCompleted, "the request is waiting for the server")
        synth.stop()
        advanceUntilIdle()
        assertTrue(call.isCompleted, "stop ends the request that is waiting for the server")
        assertEquals(TtsSynthesisStatus.CANCELLED, call.await().status)
        assertTrue(engineCancelled)
        assertNull(synth.lastEndpointFailure(), "a stop is not a failure")
        assertFalse(systemFileSystem.exists(out))
        // The next sentence is not touched by the earlier stop.
        gate.complete(SpeechResult.Audio(wav))
        assertEquals(TtsSynthesisStatus.SUCCESS, synth.synthesize("y", ENDPOINT_VOICE_ID, 1f, 1f, out, null).status)
        systemFileSystem.deleteRecursively(out.parent!!)
    }

    @Test
    fun `a setup that cannot be used sends nothing`() = runTest {
        val settings = FakeSettings(configured.copy(model = ""), accepted = setOf(configured.origin!!))
        val engine = FakeEngine { SpeechResult.Audio(wav) }
        val synth = TestScopeSynth(settings, engine, CoroutineScope(StandardTestDispatcher(testScheduler) + Job()))
        val result = synth.synthesize("x", ENDPOINT_VOICE_ID, 1f, 1f, file(), null)
        assertEquals(TtsSynthesisStatus.ERROR, result.status)
        assertEquals(SpeechFailure.NOT_CONFIGURED, synth.lastEndpointFailure())
        assertTrue(engine.calls.isEmpty())
    }

    @Test
    fun `a failure is remembered for the screen and leaves no file and the next success clears it`() = runTest {
        val settings = FakeSettings(configured, accepted = setOf(configured.origin!!))
        var answer: SpeechResult = SpeechResult.Failed(SpeechFailure.UNAUTHORIZED)
        val engine = FakeEngine { answer }
        val synth = TestScopeSynth(settings, engine, CoroutineScope(StandardTestDispatcher(testScheduler) + Job()))
        val out = file()
        assertEquals(TtsSynthesisStatus.ERROR, synth.synthesize("x", ENDPOINT_VOICE_ID, 1f, 1f, out, null).status)
        assertEquals(SpeechFailure.UNAUTHORIZED, synth.lastEndpointFailure())
        assertFalse(systemFileSystem.exists(out))
        answer = SpeechResult.Failed(SpeechFailure.TIMEOUT)
        assertEquals(TtsSynthesisStatus.TIMEOUT, synth.synthesize("x", ENDPOINT_VOICE_ID, 1f, 1f, out, null).status)
        assertEquals(SpeechFailure.TIMEOUT, synth.lastEndpointFailure())
        answer = SpeechResult.Audio(wav)
        assertEquals(TtsSynthesisStatus.SUCCESS, synth.synthesize("x", ENDPOINT_VOICE_ID, 1f, 1f, out, null).status)
        assertNull(synth.lastEndpointFailure())
        systemFileSystem.deleteRecursively(out.parent!!)
    }

    @Test
    fun `prepared audio is scoped to the server the model and the voice`() = runTest {
        val settings = FakeSettings(configured, accepted = setOf(configured.origin!!))
        val synth = TestScopeSynth(settings, FakeEngine { SpeechResult.Audio(wav) }, CoroutineScope(StandardTestDispatcher(testScheduler) + Job()))
        advanceUntilIdle()
        val first = synth.activeModelVersion(ENDPOINT_VOICE_ID)
        assertEquals(configured.fingerprint, first)
        settings.save(configured.copy(voice = "af_sky"))
        advanceUntilIdle()
        assertNotEquals(first, synth.activeModelVersion(ENDPOINT_VOICE_ID))
    }

    @Test
    fun `the router sends the endpoint voice to the endpoint synthesizer and reports its failure`() = runTest {
        val settings = FakeSettings(configured, accepted = setOf(configured.origin!!))
        val engine = FakeEngine { SpeechResult.Failed(SpeechFailure.NETWORK) }
        val endpoint = TestScopeSynth(settings, engine, CoroutineScope(StandardTestDispatcher(testScheduler) + Job()))
        val system = RecordingSynthesizer()
        val router = TtsSynthesizerRouter(system, UnavailableNeuralSynthesizer, UnavailableNeuralSynthesizer, UnavailableNeuralSynthesizer, endpoint)
        advanceUntilIdle()
        assertEquals(TtsSynthesisStatus.ERROR, router.synthesize("x", ENDPOINT_VOICE_ID, 1f, 1f, file(), null).status)
        assertEquals(SpeechFailure.NETWORK, router.lastEndpointFailure())
        assertEquals(1, engine.calls.size)
        assertTrue(system.texts.isEmpty())
        assertEquals(TtsSynthesisStatus.SUCCESS, router.synthesize("y", null, 1f, 1f, file(), null).status)
        assertEquals(listOf("y"), system.texts)
        assertTrue(router.availableVoices().any { it.id == ENDPOINT_VOICE_ID })
        assertEquals(NeuralVoicePackage.ENDPOINT, ENDPOINT_VOICE_ID.neuralVoicePackage())
    }

    /** Starting playback asks the voice to warm up first: a server that is set up is "warm" at once (nothing to load), one that is not is not. */
    @Test
    fun `starting playback on the speech server voice is allowed only while it is set up`() = runTest {
        val settings = FakeSettings(configured, accepted = setOf(configured.origin!!))
        val endpoint = TestScopeSynth(settings, FakeEngine { SpeechResult.Audio(wav) }, CoroutineScope(StandardTestDispatcher(testScheduler) + Job()))
        val router = TtsSynthesizerRouter(RecordingSynthesizer(), UnavailableNeuralSynthesizer, UnavailableNeuralSynthesizer, UnavailableNeuralSynthesizer, endpoint)
        advanceUntilIdle()
        assertTrue(router.warmUp(ENDPOINT_VOICE_ID))
        assertTrue(router.prepareVoice(ENDPOINT_VOICE_ID, false) {})
        settings.save(configured.copy(model = ""))
        advanceUntilIdle()
        assertFalse(router.warmUp(ENDPOINT_VOICE_ID))
        assertFalse(router.prepareVoice(ENDPOINT_VOICE_ID, false) {})
    }

    private class RecordingSynthesizer : TtsSynthesizer {
        val texts = mutableListOf<String>()
        override fun isReady() = true
        override suspend fun awaitReady(timeoutMs: Long) = true
        override fun availableVoices(): List<TtsVoice> = emptyList()
        override fun defaultVoice(): TtsVoice? = null
        override suspend fun synthesize(text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?): TtsSynthesisResult {
            texts += text
            return TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, outputFile)
        }
        override fun stop() = Unit
        override suspend fun release() = Unit
    }
}
