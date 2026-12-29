package com.retro99.reader.domain.tts.endpoint

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SpeechEndpointTest {
    private fun config(url: String, model: String = "kokoro", voice: String = "af_bella", key: String = "sk-SECRET-123") =
        SpeechEndpointConfig(url, model, voice, key)

    @Test
    fun `the speech url is the address plus audio speech unless it already ends so`() {
        assertEquals("http://192.168.1.20:8880/v1/audio/speech", config("http://192.168.1.20:8880/v1").speechUrl)
        assertEquals("https://api.openai.com/v1/audio/speech", config(" https://api.openai.com/v1/ ").speechUrl)
        assertEquals("https://tts.example.com/v1/audio/speech", config("https://tts.example.com/v1/audio/speech").speechUrl)
    }

    @Test
    fun `a setup is checked in order and plain http is allowed only on this network`() {
        assertEquals(SpeechConfigProblem.NO_URL, config("").problem())
        assertEquals(SpeechConfigProblem.BAD_URL, config("tts.example.com/v1").problem())
        assertEquals(SpeechConfigProblem.BAD_URL, config("ftp://host/v1").problem())
        assertEquals(SpeechConfigProblem.BAD_URL, config("https://user:secret@tts.example.com/v1").problem())
        assertEquals(SpeechConfigProblem.BAD_URL, config("http://evil.com\\@localhost/v1").problem())
        assertEquals(SpeechConfigProblem.INSECURE_URL, config("http://203.0.113.9:8880/v1").problem())
        assertNull(config("http://192.168.1.20:8880/v1").problem())
        assertNull(config("http://10.0.2.2:8880/v1", key = "").problem())
        assertNull(config("http://my-mac.local:8880/v1").problem())
        assertEquals(SpeechConfigProblem.NO_MODEL, config("https://tts.example.com/v1", model = " ").problem())
        assertEquals(SpeechConfigProblem.NO_VOICE, config("https://tts.example.com/v1", voice = "").problem())
        assertEquals(SpeechConfigProblem.KEY_UNREADABLE, config("https://tts.example.com/v1").copy(keyUnreadable = true).problem())
        assertNull(config("http://203.0.113.9:8880/v1").speechUrl)
        assertTrue(config("https://tts.example.com/v1").isUsable)
        assertEquals("tts.example.com", config("https://TTS.example.com:443/v1").host)
    }

    @Test
    fun `the key is never printed`() {
        val text = config("https://tts.example.com/v1").toString()
        assertFalse("SECRET" in text)
        assertTrue("key=set" in text)
    }

    @Test
    fun `the fingerprint changes with the address the model and the voice and not with the key`() {
        val base = config("https://tts.example.com/v1")
        assertEquals(base.fingerprint, base.copy(apiKey = "other").fingerprint)
        assertEquals(base.fingerprint, base.copy(baseUrl = " https://tts.example.com/v1/ ").fingerprint)
        assertNotEquals(base.fingerprint, base.copy(baseUrl = "https://other.example.com/v1").fingerprint)
        assertNotEquals(base.fingerprint, base.copy(model = "tts-1").fingerprint)
        assertNotEquals(base.fingerprint, base.copy(voice = "af_sky").fingerprint)
        assertTrue(base.fingerprint.isNotEmpty())
    }

    @Test
    fun `an http status becomes one plain failure`() {
        assertEquals(SpeechFailure.UNAUTHORIZED, mapSpeechStatus(401))
        assertEquals(SpeechFailure.UNAUTHORIZED, mapSpeechStatus(403))
        assertEquals(SpeechFailure.NOT_FOUND, mapSpeechStatus(404))
        assertEquals(SpeechFailure.TIMEOUT, mapSpeechStatus(408))
        assertEquals(SpeechFailure.RATE_LIMITED, mapSpeechStatus(429))
        assertEquals(SpeechFailure.REFUSED, mapSpeechStatus(400))
        assertEquals(SpeechFailure.REFUSED, mapSpeechStatus(422))
        assertEquals(SpeechFailure.SERVER, mapSpeechStatus(500))
        assertEquals(SpeechFailure.SERVER, mapSpeechStatus(503))
        assertEquals(SpeechFailure.BAD_AUDIO, mapSpeechStatus(302))
    }

    private fun le(value: Long, bytes: Int) = ByteArray(bytes) { ((value shr (8 * it)) and 0xFF).toByte() }
    private fun ascii(text: String) = text.encodeToByteArray()

    private fun wav(
        data: ByteArray,
        channels: Int = 1,
        bits: Int = 16,
        format: Int = 1,
        riffSize: Long = 36L + data.size,
        dataSize: Long = data.size.toLong(),
        extra: ByteArray = ByteArray(0),
    ): ByteArray = ascii("RIFF") + le(riffSize, 4) + ascii("WAVE") + extra + ascii("fmt ") + le(16, 4) + le(format.toLong(), 2) +
        le(channels.toLong(), 2) + le(24000, 4) + le(24000L * channels * bits / 8, 4) + le((channels * bits / 8).toLong(), 2) + le(bits.toLong(), 2) +
        ascii("data") + le(dataSize, 4) + data

    @Test
    fun `a plain wav is kept as it is`() {
        val data = ByteArray(480) { (it % 100).toByte() }
        val input = wav(data)
        assertSame(input, SpeechWav.normalize(input))
        assertContentEquals(wav(data), input)
    }

    @Test
    fun `a 44 byte header still repairs the byte rate and frame alignment`() {
        val data = ByteArray(480) { 7 }
        val input = wav(data)
        input[28] = 0
        input[32] = 1

        assertSame(input, SpeechWav.normalize(input))
        assertContentEquals(wav(data), input)
    }

    @Test
    fun `a stream header with unknown sizes is repaired in the received buffer`() {
        val data = ByteArray(480) { 7 }
        for (unknown in listOf(0xFFFFFFFFL, 0x7FFFFFFFL, 0L)) {
            val input = wav(data, riffSize = unknown, dataSize = unknown)
            assertSame(input, SpeechWav.normalize(input))
            assertContentEquals(wav(data), input)
        }
    }

    @Test
    fun `a data size larger than the body is cut to what arrived and to whole samples`() {
        val data = ByteArray(481) { 3 }
        val repaired = SpeechWav.normalize(wav(data, dataSize = 5000))!!
        assertContentEquals(wav(ByteArray(480) { 3 }), repaired)
    }

    @Test
    fun `chunks before the audio are skipped`() {
        val data = ByteArray(200) { 1 }
        val list = ascii("LIST") + le(5, 4) + ByteArray(5) + ByteArray(1) // odd size is padded
        // The list chunk sits between fmt and data in this file.
        val head = wav(ByteArray(0))
        val input = head.copyOfRange(0, 36) + list + ascii("data") + le(200, 4) + data
        assertContentEquals(wav(data), SpeechWav.normalize(input))
    }

    @Test
    fun `anything that is not 16 bit pcm wav is refused`() {
        assertNull(SpeechWav.normalize(ByteArray(0)))
        assertNull(SpeechWav.normalize(ascii("ID3") + ByteArray(500)))
        assertNull(SpeechWav.normalize(ascii("{\"error\":\"bad voice\"}")))
        assertNull(SpeechWav.normalize(wav(ByteArray(480), bits = 8)))
        assertNull(SpeechWav.normalize(wav(ByteArray(480), format = 3, bits = 32)))
        assertNull(SpeechWav.normalize(wav(ByteArray(480), channels = 6)))
        assertNull(SpeechWav.normalize(wav(ByteArray(0))))
        assertNull(SpeechWav.normalize(wav(ByteArray(480)).copyOfRange(0, 30)))
    }

    @Test
    fun `a stereo wav is kept`() {
        val data = ByteArray(400) { 2 }
        assertContentEquals(wav(data, channels = 2), SpeechWav.normalize(wav(data, channels = 2)))
    }

    @Test
    fun `the origin is scheme host and port in lower case with the default port written`() {
        assertEquals("https://tts.example.com:443", speechOrigin("https://TTS.example.com/v1"))
        assertEquals("https://tts.example.com:443", speechOrigin(" https://tts.example.com:443/other "))
        assertEquals("https://tts.example.com:8443", config("https://tts.example.com:8443/v1").origin)
        assertEquals("http://192.168.1.20:8880", config("http://192.168.1.20:8880/v1").origin)
        assertEquals("http://192.168.1.20:80", speechOrigin("http://192.168.1.20/v1"))
        assertNotEquals(speechOrigin("https://tts.example.com"), speechOrigin("http://tts.example.com"))
        assertNotEquals(speechOrigin("http://192.168.1.20:8880"), speechOrigin("http://192.168.1.20:8881"))
        assertNull(speechOrigin(""))
        assertNull(speechOrigin("tts.example.com"))
        assertNull(speechOrigin("https://user:pw@tts.example.com"))
    }

    @Test
    fun `the stored key is shown only for the stored origin and a new origin needs it typed again`() {
        val stored = config("https://tts.example.com/v1", key = "sk-STORED")
        assertEquals("sk-STORED", speechKeyFor(stored, "https://tts.example.com/v1", null))
        assertEquals("sk-STORED", speechKeyFor(stored, "https://tts.example.com:443/v2", null), "the same origin, another path")
        assertEquals("", speechKeyFor(stored, "https://tts.example.com:8443/v1", null), "another port")
        assertEquals("", speechKeyFor(stored, "http://tts.example.com/v1", null), "another scheme")
        assertEquals("", speechKeyFor(stored, "https://evil.example.org/v1", null), "another host")
        assertEquals("", speechKeyFor(stored, "https://", null), "an address being typed")
        // Back to the stored origin before anything was typed: the key is there again, it was never lost.
        assertEquals("sk-STORED", speechKeyFor(stored, "https://tts.example.com/v1", null))
        // What the reader typed is kept, whatever the address; an emptied field stays empty.
        assertEquals("sk-NEW", speechKeyFor(stored, "https://other.example.com/v1", "sk-NEW"))
        assertEquals("sk-NEW", speechKeyFor(stored, "https://tts.example.com/v1", "sk-NEW"))
        assertEquals("", speechKeyFor(stored, "https://tts.example.com/v1", ""))
        assertEquals("", speechKeyFor(SpeechEndpointConfig(), "https://tts.example.com/v1", null), "nothing stored, nothing shown")
    }

    @Test
    fun `a typed key is dropped when the address moves to another origin so Save and Test send no key`() {
        val none = SpeechEndpointConfig()
        val old = "https://tts.example.com/v1"
        for (new in listOf("https://other.example.com/v1", "http://tts.example.com/v1", "https://tts.example.com:8443/v1")) {
            val typed = speechTypedKeyAfterAddressChange("sk-TYPED", old, new)
            assertNull(typed, new)
            // What Save and Test send is speechKeyFor of the sheet's state: no key.
            assertEquals("", speechKeyFor(none, new, typed), new)
        }
        assertEquals("sk-TYPED", speechTypedKeyAfterAddressChange("sk-TYPED", old, "https://tts.example.com:443/v2"), "same origin, another path")
        assertEquals("sk-TYPED", speechTypedKeyAfterAddressChange("sk-TYPED", "", old), "typed before an address was usable")
        assertNull(speechTypedKeyAfterAddressChange(null, old, "https://other.example.com/v1"))
        assertEquals("", speechTypedKeyAfterAddressChange("", old, old), "an emptied field stays empty")
    }

    @Test
    fun `only this phone itself is loopback and a private network address is not`() {
        for (loopback in listOf("127.0.0.1", "127.8.9.1", "::1", "[::1]", "0:0:0:0:0:0:0:1", "::ffff:127.0.0.1")) {
            assertTrue(com.retro99.reader.domain.ask.isLoopbackAddress(loopback), loopback)
        }
        for (other in listOf("192.168.1.20", "10.0.2.2", "169.254.1.1", "fd00::5", "203.0.113.9", "localhost", "")) {
            assertFalse(com.retro99.reader.domain.ask.isLoopbackAddress(other), other)
        }
    }

    private val mimo = SpeechEndpointConfig("https://api.xiaomimimo.com/v1", "mimo-v2.5-tts", "Mia", "sk-mimo", kind = SpeechServerKind.MIMO)

    @Test
    fun `a MiMo server is asked at chat completions and needs a key`() {
        assertEquals("https://api.xiaomimimo.com/v1/chat/completions", mimo.speechUrl)
        assertEquals("https://api.xiaomimimo.com/v1/chat/completions", mimo.copy(baseUrl = "https://api.xiaomimimo.com/v1/chat/completions/").speechUrl)
        assertEquals(SpeechConfigProblem.NO_KEY, mimo.copy(apiKey = " ").problem())
        assertNull(mimo.copy(apiKey = " ").speechUrl)
        // The OpenAI-compatible type still works without a key (a home server needs none).
        assertNull(mimo.copy(apiKey = "", kind = SpeechServerKind.OPENAI).problem())
        // Every address rule is the same for MiMo: plain http only on this network.
        assertEquals(SpeechConfigProblem.INSECURE_URL, mimo.copy(baseUrl = "http://203.0.113.9/v1").problem())
        assertEquals("https://api.xiaomimimo.com:443", mimo.origin)
        assertFalse("sk-mimo" in mimo.toString())
        assertTrue("MIMO" in mimo.toString())
    }

    @Test
    fun `prepared audio of a MiMo server is never mixed with the OpenAI-compatible type at the same address`() {
        assertNotEquals(mimo.fingerprint, mimo.copy(kind = SpeechServerKind.OPENAI).fingerprint)
        // The OpenAI-compatible fingerprint is what it was before the type existed, so audio prepared earlier stays usable.
        assertEquals("ep1:" + "https://tts.example.com/v1|kokoro|af_bella".hashCode().toUInt().toString(16), config("https://tts.example.com/v1").fingerprint)
    }

    @Test
    fun `choosing MiMo fills its address and model and choosing OpenAI-compatible again empties them`() {
        val typed = config("http://192.168.1.20:8880/v1")
        val chosen = typed.withKind(SpeechServerKind.MIMO)
        assertEquals(SpeechServerKind.MIMO, chosen.kind)
        assertEquals("https://api.xiaomimimo.com/v1", chosen.baseUrl)
        assertEquals("mimo-v2.5-tts", chosen.model)
        assertEquals("mimo_default", chosen.voice)
        val back = chosen.copy(voice = "Chloe").withKind(SpeechServerKind.OPENAI)
        assertEquals(SpeechConfigOpenAiCleared, Triple(back.baseUrl, back.model, back.voice))
        assertEquals(SpeechServerKind.OPENAI, back.kind)
        // A voice the reader already chose for MiMo stays when MiMo is picked again.
        assertEquals("Chloe", mimo.copy(voice = "Chloe").withKind(SpeechServerKind.MIMO).voice)
        // Switching to OpenAI-compatible keeps a server the reader typed (it was never MiMo's address).
        assertEquals(typed.baseUrl, typed.copy(kind = SpeechServerKind.MIMO).withKind(SpeechServerKind.OPENAI).baseUrl)
    }

    private val SpeechConfigOpenAiCleared = Triple("", "", "")
}
