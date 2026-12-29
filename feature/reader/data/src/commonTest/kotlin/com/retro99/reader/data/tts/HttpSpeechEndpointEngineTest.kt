package com.retro99.reader.data.tts

import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.reader.domain.tts.endpoint.SpeechResult
import com.retro99.reader.domain.tts.endpoint.SpeechServerKind
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HttpSpeechEndpointEngineTest {
    /** The time cap runs on real clocks; the mock engine works on real threads, so these tests run in real time. */
    private fun realTime(body: suspend CoroutineScope.() -> Unit): TestResult = runTest { withContext(Dispatchers.Default) { body() } }

    private val secret = "sk-TOPSECRET-4242"
    private val config = SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", secret)

    private fun le(value: Long, bytes: Int) = ByteArray(bytes) { ((value shr (8 * it)) and 0xFF).toByte() }
    private val pcm = ByteArray(960) { (it % 50).toByte() }
    private val wav = "RIFF".encodeToByteArray() + le(36L + pcm.size, 4) + "WAVEfmt ".encodeToByteArray() + le(16, 4) + le(1, 2) + le(1, 2) +
        le(24000, 4) + le(48000, 4) + le(2, 2) + le(16, 2) + "data".encodeToByteArray() + le(pcm.size.toLong(), 4) + pcm

    private fun engine(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
        seen: MutableList<HttpRequestData> = mutableListOf(),
        resolve: suspend (String) -> List<String> = { emptyList() },
        totalTimeoutMs: Long = 5_000,
        maxBytes: Long = HttpSpeechEndpointEngine.MAX_AUDIO_BYTES,
        onLan: Boolean = true,
    ) = HttpSpeechEndpointEngine(
        HttpClient(MockEngine { request -> seen += request; handler(request) }) {
            followRedirects = false
            install(HttpTimeout) { requestTimeoutMillis = 5_000 }
        },
        resolve, totalTimeoutMs, maxBytes, { onLan },
    )

    private fun ok() : suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData =
        { respond(wav, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "audio/wav")) }

    @Test
    fun `the request goes to the typed address with the key the model the voice and the text`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        val result = engine(ok(), seen).speak(config, "Call me Ishmael.", 1.25f)
        val request = seen.single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("https://tts.example.com/v1/audio/speech", request.url.toString())
        assertEquals("Bearer $secret", request.headers[HttpHeaders.Authorization])
        val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
        assertEquals("kokoro", body["model"]!!.jsonPrimitive.content)
        assertEquals("af_bella", body["voice"]!!.jsonPrimitive.content)
        assertEquals("Call me Ishmael.", body["input"]!!.jsonPrimitive.content)
        assertEquals("wav", body["response_format"]!!.jsonPrimitive.content)
        assertEquals(1.25, body["speed"]!!.jsonPrimitive.content.toDouble(), 0.001)
        assertContentEquals(wav, assertIs<SpeechResult.Audio>(result).wav)
    }

    @Test
    fun `no key means no authorization header and the speed stays in the range servers take`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        engine(ok(), seen).speak(config.copy(apiKey = ""), "Hi", 9f)
        engine(ok(), seen).speak(config.copy(apiKey = ""), "Hi", 0.01f)
        assertNull(seen[0].headers[HttpHeaders.Authorization])
        assertEquals(4.0, Json.parseToJsonElement((seen[0].body as TextContent).text).jsonObject["speed"]!!.jsonPrimitive.content.toDouble(), 0.001)
        assertEquals(0.25, Json.parseToJsonElement((seen[1].body as TextContent).text).jsonObject["speed"]!!.jsonPrimitive.content.toDouble(), 0.001)
    }

    @Test
    fun `a setup that cannot be used sends nothing`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        val result = engine(ok(), seen).speak(config.copy(voice = ""), "Hi", 1f)
        assertEquals(SpeechResult.Failed(SpeechFailure.NOT_CONFIGURED), result)
        assertTrue(seen.isEmpty())
    }

    @Test
    fun `a refused key or a missing route or a failing server is one plain failure each and its body is not read`() = realTime {
        for ((status, expected) in listOf(401 to SpeechFailure.UNAUTHORIZED, 403 to SpeechFailure.UNAUTHORIZED, 404 to SpeechFailure.NOT_FOUND,
            429 to SpeechFailure.RATE_LIMITED, 400 to SpeechFailure.REFUSED, 500 to SpeechFailure.SERVER)) {
            val result = engine({ respondError(HttpStatusCode.fromValue(status), "echo: Call me Ishmael. $secret") }).speak(config, "Call me Ishmael.", 1f)
            assertEquals(SpeechResult.Failed(expected), result, "status $status")
        }
    }

    @Test
    fun `a redirect is not followed and carries nothing anywhere`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        val result = engine({ respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://evil.example.net/")) }, seen).speak(config, "Hi", 1f)
        assertEquals(SpeechResult.Failed(SpeechFailure.BAD_AUDIO), result)
        assertEquals(1, seen.size)
    }

    @Test
    fun `an answer that is not a wav is refused`() = realTime {
        assertEquals(SpeechResult.Failed(SpeechFailure.BAD_AUDIO), engine({ respond("""{"error":"no such voice"}""", HttpStatusCode.OK) }).speak(config, "Hi", 1f))
        assertEquals(SpeechResult.Failed(SpeechFailure.BAD_AUDIO), engine({ respond(ByteArray(2000) { 0x49 }, HttpStatusCode.OK) }).speak(config, "Hi", 1f))
    }

    @Test
    fun `an answer over the size limit is refused`() = realTime {
        assertEquals(SpeechResult.Failed(SpeechFailure.BAD_AUDIO), engine(ok(), maxBytes = 500).speak(config, "Hi", 1f))
        assertIs<SpeechResult.Audio>(engine(ok(), maxBytes = wav.size.toLong()).speak(config, "Hi", 1f))
    }

    @Test
    fun `a server that is too slow ends in a timeout and one that cannot be reached in a network failure`() = realTime {
        assertEquals(SpeechResult.Failed(SpeechFailure.TIMEOUT), engine({ delay(10_000); respond(wav) }, totalTimeoutMs = 300).speak(config, "Hi", 1f))
        assertEquals(SpeechResult.Failed(SpeechFailure.NETWORK), engine({ throw Exception("Connection refused") }).speak(config, "Hi", 1f))
    }

    @Test
    fun `plain http goes only to an address on this network and a name is checked on what it resolves to`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        val local = config.copy(baseUrl = "http://192.168.1.20:8880/v1")
        assertIs<SpeechResult.Audio>(engine(ok(), seen).speak(local, "Hi", 1f))
        assertEquals("http://192.168.1.20:8880/v1/audio/speech", seen.single().url.toString())
        val named = config.copy(baseUrl = "http://my-mac.local:8880/v1")
        // A name that leads off this network: refused, nothing sent.
        seen.clear()
        assertEquals(SpeechResult.Failed(SpeechFailure.INSECURE), engine(ok(), seen, resolve = { listOf("203.0.113.9") }).speak(named, "Hi", 1f))
        assertEquals(SpeechResult.Failed(SpeechFailure.INSECURE), engine(ok(), seen, resolve = { emptyList() }).speak(named, "Hi", 1f))
        assertEquals(SpeechResult.Failed(SpeechFailure.INSECURE), engine(ok(), seen, resolve = { listOf("192.168.1.9", "203.0.113.9") }).speak(named, "Hi", 1f))
        assertTrue(seen.isEmpty())
        // On this network: the request goes to the resolved address, with the typed name as Host.
        assertIs<SpeechResult.Audio>(engine(ok(), seen, resolve = { listOf("192.168.1.9") }).speak(named, "Hi", 1f))
        assertEquals("http://192.168.1.9:8880/v1/audio/speech", seen.single().url.toString())
        assertEquals("my-mac.local:8880", seen.single().headers[HttpHeaders.Host])
    }

    @Test
    fun `plain http to a private address is refused with its own reason when the phone is not on wi-fi or ethernet`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        val refused = SpeechResult.Failed(SpeechFailure.LOCAL_NETWORK_ONLY)
        for (address in listOf("http://192.168.1.20:8880/v1", "http://10.0.2.2:8880/v1", "http://169.254.1.1/v1", "http://[fd00::5]:8880/v1")) {
            assertEquals(refused, engine(ok(), seen, onLan = false).speak(config.copy(baseUrl = address), "Hi", 1f), address)
        }
        // A name that leads to this network, asked for on mobile data.
        assertEquals(refused, engine(ok(), seen, resolve = { listOf("192.168.1.9") }, onLan = false).speak(config.copy(baseUrl = "http://my-mac.local:8880/v1"), "Hi", 1f))
        assertTrue(seen.isEmpty(), "nothing went out")
        // An address that is not this network at all stays the old plain refusal.
        assertEquals(SpeechResult.Failed(SpeechFailure.INSECURE), engine(ok(), seen, resolve = { listOf("203.0.113.9") }, onLan = false).speak(config.copy(baseUrl = "http://my-mac.local/v1"), "Hi", 1f))
    }

    @Test
    fun `the same private address is used on wi-fi and https and this device itself never need the local network`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        assertIs<SpeechResult.Audio>(engine(ok(), seen, onLan = true).speak(config.copy(baseUrl = "http://192.168.1.20:8880/v1"), "Hi", 1f))
        assertIs<SpeechResult.Audio>(engine(ok(), seen, onLan = false).speak(config, "Hi", 1f), "https as typed")
        assertIs<SpeechResult.Audio>(engine(ok(), seen, onLan = false).speak(config.copy(baseUrl = "http://127.0.0.1:8880/v1"), "Hi", 1f), "loopback is this phone")
        assertIs<SpeechResult.Audio>(engine(ok(), seen, onLan = false).speak(config.copy(baseUrl = "http://[::1]:8880/v1"), "Hi", 1f))
        assertIs<SpeechResult.Audio>(engine(ok(), seen, resolve = { listOf("127.0.0.1", "::1") }, onLan = false).speak(config.copy(baseUrl = "http://localhost:8880/v1"), "Hi", 1f))
        assertEquals(5, seen.size)
    }

    @Test
    fun `the lookup of a name is cancelled when the call times out`() = realTime {
        var lookupCancelled = false
        val result = engine(
            ok(),
            resolve = { try { delay(60_000); emptyList() } catch (c: kotlinx.coroutines.CancellationException) { lookupCancelled = true; throw c } },
            totalTimeoutMs = 300,
        ).speak(config.copy(baseUrl = "http://my-mac.local:8880/v1"), "Hi", 1f)
        assertEquals(SpeechResult.Failed(SpeechFailure.TIMEOUT), result)
        repeat(40) { if (!lookupCancelled) delay(50) }
        assertTrue(lookupCancelled, "the abandoned lookup is cancelled, not left running")
    }

    private val mimo = SpeechEndpointConfig("https://api.xiaomimimo.com/v1", "mimo-v2.5-tts", "Mia", secret, kind = SpeechServerKind.MIMO)

    @OptIn(ExperimentalEncodingApi::class)
    private fun mimoAnswer(data: String? = Base64.encode(wav)) =
        """{"id":"x","choices":[{"index":0,"message":{"role":"assistant","content":"",""" +
            (if (data == null) "\"audio\":null" else "\"audio\":{\"id\":\"a\",\"data\":\"$data\"}") + """}}]}"""

    private fun json(body: String): suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData =
        { respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) }

    @Test
    @OptIn(ExperimentalEncodingApi::class)
    fun `both server formats repair placeholder sizes and preserve the samples`() = realTime {
        val streamed = wav.copyOf().also { bytes ->
            bytes.fill(-1, 4, 8)
            bytes.fill(-1, 40, 44)
        }
        val binary = engine({ respond(streamed) }).speak(config, "Call me Ishmael.", 1f)
        val wrapped = engine(json(mimoAnswer(Base64.encode(streamed)))).speak(mimo, "Call me Ishmael.", 1f)

        assertContentEquals(wav, assertIs<SpeechResult.Audio>(binary).wav)
        assertContentEquals(wav, assertIs<SpeechResult.Audio>(wrapped).wav)
        assertEquals(-1, streamed[4].toInt())
        assertEquals(-1, streamed[40].toInt())
    }

    @Test
    fun `a MiMo request goes to chat completions with the text as the assistant message and asks for wav`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        val result = engine(json(mimoAnswer()), seen).speak(mimo, "Call me Ishmael.", 1.25f)
        val request = seen.single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("https://api.xiaomimimo.com/v1/chat/completions", request.url.toString())
        assertEquals("Bearer $secret", request.headers[HttpHeaders.Authorization])
        val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
        assertEquals("mimo-v2.5-tts", body["model"]!!.jsonPrimitive.content)
        val message = body["messages"]!!.jsonArray.single().jsonObject
        assertEquals("assistant", message["role"]!!.jsonPrimitive.content)
        assertEquals("Call me Ishmael.", message["content"]!!.jsonPrimitive.content)
        val audio = body["audio"]!!.jsonObject
        assertEquals("wav", audio["format"]!!.jsonPrimitive.content)
        assertEquals("Mia", audio["voice"]!!.jsonPrimitive.content)
        assertNull(body["stream"]?.jsonPrimitive?.content?.takeIf { it == "true" })
        assertContentEquals(wav, assertIs<SpeechResult.Audio>(result).wav)
    }

    @Test
    @OptIn(ExperimentalEncodingApi::class)
    fun `a MiMo answer without usable audio is bad audio`() = realTime {
        val answers = listOf(
            mimoAnswer(data = null),
            mimoAnswer(data = "not base64 !!"),
            mimoAnswer(data = Base64.encode("ID3 an mp3".encodeToByteArray())),
            """{"choices":[]}""",
            """{"error":{"code":"400","message":"echo of the text"}}""",
            "<html>not json</html>",
        )
        for (answer in answers) {
            assertEquals(SpeechResult.Failed(SpeechFailure.BAD_AUDIO), engine(json(answer)).speak(mimo, "a", 1f), answer)
        }
    }

    @Test
    fun `a MiMo answer larger than the cap is refused`() = realTime {
        val result = engine(json(mimoAnswer()), maxBytes = 500).speak(mimo, "a", 1f)
        assertEquals(SpeechResult.Failed(SpeechFailure.BAD_AUDIO), result)
    }

    /** QA-BUG-0575: an answer past the cap is cut at the cap, never read to its end (a pin: the read was already bounded). */
    @Test
    fun `an answer past the cap is not read to its end`() = realTime {
        var written = 0L
        val channel = ByteChannel()
        val producer = launch {
            try {
                val chunk = ByteArray(64 * 1024)
                while (true) { channel.writeFully(chunk); written += chunk.size }
            } catch (_: Throwable) {
            }
        }
        val result = engine({ respond(channel, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "audio/wav")) }, maxBytes = 100_000)
            .speak(config, "a", 1f)
        producer.cancelAndJoin()
        assertEquals(SpeechResult.Failed(SpeechFailure.BAD_AUDIO), result)
        assertTrue(written < 16_000_000, "the body was read on to $written bytes")
    }

    /** QA-BUG-0743: 2 MiB (about 43 s at 24 kHz) failed a long sentence; a sentence of about 100 s must come through. */
    @Test
    @OptIn(ExperimentalEncodingApi::class)
    fun `a MiMo sentence of about 100 seconds of audio is accepted`() = realTime {
        val longWav = wav + ByteArray(5 * 1024 * 1024)
        assertIs<SpeechResult.Audio>(engine(json(mimoAnswer(Base64.encode(longWav)))).speak(mimo, "a", 1f))
    }

    @Test
    @OptIn(ExperimentalEncodingApi::class)
    fun `MiMo has a small production cap while OpenAI keeps its audio limit`() = realTime {
        val largeWav = wav + ByteArray(8 * 1024 * 1024)
        // Even valid JSON with excess whitespace is refused before parsing or decoding audio.
        val padded = mimoAnswer() + " ".repeat(12 * 1024 * 1024)
        assertEquals(SpeechResult.Failed(SpeechFailure.BAD_AUDIO), engine(json(padded)).speak(mimo, "a", 1f))
        assertEquals(SpeechResult.Failed(SpeechFailure.BAD_AUDIO), engine(json(mimoAnswer(Base64.encode(largeWav)))).speak(mimo, "a", 1f))
        assertIs<SpeechResult.Audio>(engine({ respond(largeWav) }).speak(config, "a", 1f))
        assertContentEquals(wav, assertIs<SpeechResult.Audio>(engine(json(mimoAnswer())).speak(mimo, "a", 1f)).wav)
    }

    @Test
    fun `MiMo escapes quotes newlines and backslashes in the request body`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        val text = "He said \"Hello\".\nNext line: C:\\books\t雪"
        engine(json(mimoAnswer()), seen).speak(mimo, text, 1.5f)
        val body = Json.parseToJsonElement((seen.single().body as TextContent).text).jsonObject
        assertEquals(text, body["messages"]!!.jsonArray.single().jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun `MiMo errors map to the same plain failures`() = realTime {
        for ((status, failure) in listOf(401 to SpeechFailure.UNAUTHORIZED, 429 to SpeechFailure.RATE_LIMITED, 400 to SpeechFailure.REFUSED, 500 to SpeechFailure.SERVER)) {
            assertEquals(SpeechResult.Failed(failure), engine({ respondError(HttpStatusCode.fromValue(status)) }).speak(mimo, "a", 1f), "$status")
        }
        // A redirect is never followed: the key and text would go to another address.
        val seen = mutableListOf<HttpRequestData>()
        val moved = engine({ respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://evil.example.com/")) }, seen).speak(mimo, "a", 1f)
        assertIs<SpeechResult.Failed>(moved)
        assertEquals(1, seen.size)
        // A MiMo setup with no key sends nothing.
        val none = mutableListOf<HttpRequestData>()
        assertEquals(SpeechResult.Failed(SpeechFailure.NOT_CONFIGURED), engine(json(mimoAnswer()), none).speak(mimo.copy(apiKey = ""), "a", 1f))
        assertTrue(none.isEmpty())
    }
}
