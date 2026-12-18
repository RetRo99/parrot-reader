package com.retro99.reader.data.ask

import com.retro99.reader.domain.ask.AskError
import com.retro99.reader.domain.ask.AskEvent
import com.retro99.reader.domain.ask.AskFailure
import com.retro99.reader.domain.ask.AskMessage
import com.retro99.reader.domain.ask.AskServiceConfig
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
import io.ktor.http.headersOf
import io.ktor.http.content.TextContent
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ClosedByteChannelException
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenAiAskEngineTest {
    /** The engine's time cap runs on the clock of whoever collects it; the mock engine works on real threads, so the test runs in real time too. */
    private fun realTime(body: suspend CoroutineScope.() -> Unit): TestResult = runTest { withContext(Dispatchers.Default) { body() } }

    private val secret = "sk-TOPSECRET-4242"
    private val config = AskServiceConfig("https://api.example.com/v1", "gpt-test", secret)
    private val messages = listOf(AskMessage("system", "rules"), AskMessage("user", "Who is Darcy?"))

    private fun engine(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
        seen: MutableList<HttpRequestData> = mutableListOf(),
        resolve: suspend (String) -> List<String> = { emptyList() },
        totalTimeoutMs: Long = OpenAiAskEngine.TOTAL_TIMEOUT_MS,
    ) = OpenAiAskEngine(
        HttpClient(MockEngine { request -> seen += request; handler(request) }) {
            followRedirects = false
            install(HttpTimeout) { requestTimeoutMillis = 5_000 }
        },
        resolve,
        totalTimeoutMs = totalTimeoutMs,
    )

    private fun sse(vararg lines: String) = lines.joinToString("\n\n", postfix = "\n\n")
    private val delta = { text: String -> """data: {"choices":[{"delta":{"content":"$text"}}]}""" }

    @Test
    fun `the request goes to the typed address with the key and the model and the messages`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        engine({ respond(sse(delta("Hi"), "data: [DONE]"), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream")) }, seen).ask(config, messages).toList()
        val request = seen.single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("https://api.example.com/v1/chat/completions", request.url.toString())
        assertEquals("Bearer $secret", request.headers[HttpHeaders.Authorization])
        val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
        assertEquals("gpt-test", body["model"]!!.jsonPrimitive.content)
        assertEquals("true", body["stream"]!!.jsonPrimitive.content)
        assertEquals(listOf("system" to "rules", "user" to "Who is Darcy?"), body["messages"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content to it.jsonObject["content"]!!.jsonPrimitive.content })
        // Newer models refuse these two, so they are not sent.
        assertNull(body["temperature"])
        assertNull(body["max_tokens"])
        // The key is only the header: not the body, not the address.
        assertFalse(secret in (request.body as TextContent).text)
        assertFalse(secret in request.url.toString())
    }

    @Test
    fun `a service that needs no key gets no authorization header`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        engine({ respond(sse("data: [DONE]"), HttpStatusCode.OK) }, seen, resolve = { listOf("::1") }).ask(AskServiceConfig("http://localhost:11434/v1", "llama3", ""), messages).toList()
        assertNull(seen.single().headers[HttpHeaders.Authorization])
        // A name that resolves to an IPv6 address is connected to by that address, in brackets.
        assertEquals("http://[::1]:11434/v1/chat/completions", seen.single().url.toString())
    }

    @Test
    fun `an unusable setup sends nothing`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        val events = engine({ respond("", HttpStatusCode.OK) }, seen).ask(AskServiceConfig("http://203.0.113.9/v1", "m", secret), messages).toList()
        assertEquals(listOf<AskEvent>(AskEvent.Failed(AskFailure(AskError.NOT_CONFIGURED))), events)
        assertTrue(seen.isEmpty(), "the key must not go over plain http to a public address")
    }

    @Test
    fun `a stream arrives as deltas and then done`() = realTime {
        val events = engine({ respond(sse(delta("Darcy "), ": keep-alive", delta("is proud"), """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""", "data: [DONE]"), HttpStatusCode.OK) }).ask(config, messages).toList()
        assertEquals(listOf(AskEvent.Delta("Darcy "), AskEvent.Delta("is proud"), AskEvent.Done), events)
    }

    @Test
    fun `a stream that ends without done still ends the answer and one json body works too`() = realTime {
        assertEquals(listOf(AskEvent.Delta("Hi"), AskEvent.Done), engine({ respond(sse(delta("Hi")), HttpStatusCode.OK) }).ask(config, messages).toList())
        val plain = """{"choices":[{"message":{"role":"assistant","content":"All at once"}}]}"""
        assertEquals(listOf(AskEvent.Delta("All at once"), AskEvent.Done), engine({ respond(plain, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) }).ask(config, messages).toList())
        // The same body spread over lines.
        val pretty = "{\n  \"choices\": [\n    {\"message\": {\"content\": \"Pretty\"}}\n  ]\n}\n"
        assertEquals(listOf(AskEvent.Delta("Pretty"), AskEvent.Done), engine({ respond(pretty, HttpStatusCode.OK) }).ask(config, messages).toList())
    }

    @Test
    fun `garbage and empty answers are a bad response and an error object or a content filter is a refusal`() = realTime {
        assertEquals(AskError.BAD_RESPONSE, failure(engine({ respond("<html>hello</html>", HttpStatusCode.OK) })))
        assertEquals(AskError.BAD_RESPONSE, failure(engine({ respond("""{"choices":[{"message":{"content":""}}]}""", HttpStatusCode.OK) })))
        assertEquals(AskError.REFUSED, failure(engine({ respond("""{"error":{"message":"nope"}}""", HttpStatusCode.OK) })))
        assertEquals(AskError.REFUSED, failure(engine({ respond(sse("""data: {"error":{"message":"overloaded"}}"""), HttpStatusCode.OK) })))
        assertEquals(AskError.REFUSED, failure(engine({ respond(sse("""data: {"choices":[{"delta":{},"finish_reason":"content_filter"}]}"""), HttpStatusCode.OK) })))
    }

    private suspend fun failure(engine: OpenAiAskEngine): AskError =
        (engine.ask(config, messages).toList().last() as AskEvent.Failed).failure.error

    @Test
    fun `statuses map to errors and a rate limit keeps the wait`() = realTime {
        val cases = mapOf(401 to AskError.UNAUTHORIZED, 403 to AskError.UNAUTHORIZED, 404 to AskError.NOT_FOUND, 413 to AskError.TOO_LONG, 422 to AskError.REFUSED, 500 to AskError.SERVER, 502 to AskError.SERVER)
        cases.forEach { (status, error) ->
            assertEquals(error, failure(engine({ respondError(HttpStatusCode.fromValue(status), "the question was: Who is Darcy?") })), "status $status")
        }
        val limited = engine({ respond("slow down", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "17")) }).ask(config, messages).toList()
        assertEquals(listOf<AskEvent>(AskEvent.Failed(AskFailure(AskError.RATE_LIMITED, 17))), limited)
        assertEquals(AskError.TOO_LONG, failure(engine({ respond("""{"error":{"message":"maximum context length is 4096 tokens"}}""", HttpStatusCode.BadRequest) })))
    }

    @Test
    fun `a cancelled read of an error body cancels the question and is not an answer`() = realTime {
        val cancelled = engine({
            respond(ByteChannel().also { it.cancel(kotlinx.coroutines.CancellationException("stopped")) }, HttpStatusCode.BadRequest)
        })
        val outcome = runCatching { cancelled.ask(config, messages).toList() }
        assertTrue(outcome.exceptionOrNull() is kotlinx.coroutines.CancellationException, "got $outcome")
    }

    @Test
    fun `a redirect is not followed so the key stays with the typed address`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        val events = engine({ respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://evil.example.net/steal")) }, seen).ask(config, messages).toList()
        assertEquals(1, seen.size)
        assertEquals(AskError.BAD_RESPONSE, (events.last() as AskEvent.Failed).failure.error)
    }

    @Test
    fun `a network failure and a timeout are told apart and no event or error text carries the key or the question`() = realTime {
        val down = engine({ throw RuntimeException("connect failed to https://api.example.com with $secret Who is Darcy?") }).ask(config, messages).toList()
        assertEquals(AskError.NETWORK, (down.single() as AskEvent.Failed).failure.error)
        val slow = engine({ throw io.ktor.client.plugins.HttpRequestTimeoutException("https://api.example.com", 5_000) }).ask(config, messages).toList()
        assertEquals(AskError.TIMEOUT, (slow.single() as AskEvent.Failed).failure.error)
        val everything = (down + slow).joinToString { it.toString() } + config + messages
        assertFalse(secret in everything)
        assertFalse("Who is Darcy" in (down + slow).joinToString { it.toString() })
    }

    @Test
    fun `the request body builds without a temperature or limit`() {
        val body = Json.parseToJsonElement(OpenAiAskEngine.requestBody("m", listOf(AskMessage("user", "q \"quoted\"\nline")))).jsonObject
        assertEquals("q \"quoted\"\nline", body["messages"]!!.jsonArray.single().jsonObject["content"]!!.jsonPrimitive.content)
    }

    // ---- Plain http goes only to an address that is on this device or this network, checked on the address the name resolved to.

    private val lan = AskServiceConfig("http://books.lan:8080/v1", "m", secret)

    private suspend fun askPlain(config: AskServiceConfig, resolved: List<String>, seen: MutableList<HttpRequestData> = mutableListOf()): List<AskEvent> =
        engine({ respond(sse(delta("Hi"), "data: [DONE]"), HttpStatusCode.OK) }, seen, resolve = { resolved }).ask(config, messages).toList()

    @Test
    fun `a lan name that resolves to a public address is refused over plain http and nothing is sent`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        val asked = mutableListOf<String>()
        val events = engine({ respond("", HttpStatusCode.OK) }, seen, resolve = { host -> asked += host; listOf("93.184.216.34") }).ask(lan, messages).toList()
        assertEquals(listOf<AskEvent>(AskEvent.Failed(AskFailure(AskError.INSECURE))), events)
        assertTrue(seen.isEmpty(), "the key and the book text must not go to a public address in clear text")
        assertEquals(listOf("books.lan"), asked)
    }

    @Test
    fun `one public address among private ones refuses the name and a name that does not resolve is not sent plain`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        assertEquals(AskError.INSECURE, (askPlain(lan, listOf("192.168.1.5", "8.8.8.8"), seen).single() as AskEvent.Failed).failure.error)
        assertEquals(AskError.INSECURE, (askPlain(lan, emptyList(), seen).single() as AskEvent.Failed).failure.error)
        assertEquals(AskError.INSECURE, (askPlain(lan, listOf("not an address"), seen).single() as AskEvent.Failed).failure.error)
        assertTrue(seen.isEmpty())
    }

    @Test
    fun `a public name that resolves to a private address is allowed and the request is pinned to that address`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        val events = askPlain(AskServiceConfig("http://ollama.example.com:11434/v1", "m", secret), listOf("192.168.1.40", "10.0.0.7"), seen)
        assertEquals(listOf(AskEvent.Delta("Hi"), AskEvent.Done), events)
        val request = seen.single()
        // Connected by the address that was checked, not by the name (a second lookup could answer differently).
        assertEquals("http://192.168.1.40:11434/v1/chat/completions", request.url.toString())
        assertEquals("ollama.example.com:11434", request.headers[HttpHeaders.Host])
        assertEquals("Bearer $secret", request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun `loopback private link local and unique local addresses are allowed in both families and public ones are not`() = realTime {
        listOf("127.0.0.1", "10.1.2.3", "172.16.0.9", "172.31.255.1", "192.168.0.2", "169.254.10.10", "::1", "fd00::5", "fc00::1", "fe80::1", "::ffff:192.168.1.2")
            .forEach { address ->
                val seen = mutableListOf<HttpRequestData>()
                assertEquals(listOf(AskEvent.Delta("Hi"), AskEvent.Done), askPlain(lan, listOf(address), seen), address)
                assertEquals(1, seen.size, address)
            }
        listOf("8.8.8.8", "172.32.0.1", "172.15.0.1", "192.169.0.1", "169.255.0.1", "100.64.0.1", "0.0.0.0", "2606:4700::1111", "2001:db8::1", "::ffff:8.8.8.8", "fe00::1", "fb00::1", "::")
            .forEach { address ->
                val seen = mutableListOf<HttpRequestData>()
                assertEquals(AskError.INSECURE, (askPlain(lan, listOf(address), seen).single() as AskEvent.Failed).failure.error, address)
                assertTrue(seen.isEmpty(), address)
            }
    }

    @Test
    fun `an ipv6 loopback or unique local address typed in the address is sent as typed and a public one is not sent`() = realTime {
        var asked = false
        suspend fun run(url: String, seen: MutableList<HttpRequestData>) =
            engine({ respond(sse("data: [DONE]"), HttpStatusCode.OK) }, seen, resolve = { asked = true; emptyList() }).ask(AskServiceConfig(url, "m", secret), messages).toList()
        val seen = mutableListOf<HttpRequestData>()
        assertEquals(listOf<AskEvent>(AskEvent.Done), run("http://[::1]:11434/v1", seen))
        assertEquals("http://[::1]:11434/v1/chat/completions", seen.last().url.toString())
        assertEquals(listOf<AskEvent>(AskEvent.Done), run("http://[fd12:3456:789a::1]/v1", seen))
        assertEquals(2, seen.size)
        assertEquals(AskError.NOT_CONFIGURED, (run("http://[2001:db8::1]/v1", seen).single() as AskEvent.Failed).failure.error)
        assertEquals(2, seen.size)
        assertFalse(asked, "an address needs no lookup")
    }

    @Test
    fun `a decimal octal or hex address form is never sent`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        // 2130706433 is 127.0.0.1 and 134744072 is 8.8.8.8; a system lookup reads all of these as addresses.
        listOf("http://2130706433/v1", "http://134744072/v1", "http://0177.0.0.1:11434/v1", "http://0x7f.0.0.1/v1", "http://127.1/v1", "http://010.0.0.1/v1").forEach { url ->
            val events = engine({ respond(sse("data: [DONE]"), HttpStatusCode.OK) }, seen, resolve = { error("a numeric form must not be looked up") })
                .ask(AskServiceConfig(url, "m", secret), messages).toList()
            assertEquals(listOf<AskEvent>(AskEvent.Failed(AskFailure(AskError.NOT_CONFIGURED))), events, url)
        }
        assertTrue(seen.isEmpty())
    }

    @Test
    fun `https is sent as typed with no lookup and a name that moved to a public address is caught on the next question`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        engine({ respond(sse("data: [DONE]"), HttpStatusCode.OK) }, seen, resolve = { error("https needs no lookup") }).ask(config, messages).toList()
        assertEquals("https://api.example.com/v1/chat/completions", seen.single().url.toString())
        // The same name, asked twice: the check is made again each time.
        var answers = listOf(listOf("10.0.0.5"), listOf("8.8.8.8"))
        val engine = engine({ respond(sse("data: [DONE]"), HttpStatusCode.OK) }, seen, resolve = { answers.first().also { answers = answers.drop(1) } })
        assertEquals(listOf<AskEvent>(AskEvent.Done), engine.ask(lan, messages).toList())
        assertEquals(listOf<AskEvent>(AskEvent.Failed(AskFailure(AskError.INSECURE))), engine.ask(lan, messages).toList())
    }

    // ---- A service that is hostile or only badly behaved cannot use up memory or time.

    private fun bytes(text: String) = ByteReadChannel(text.encodeToByteArray())
    private fun content(size: Int) = "a".repeat(size)

    @Test
    fun `an endless line is cut off at 64 KiB and the answer is invalid`() = realTime {
        val events = engine({ respond(bytes("data: " + content(10_000_000)), HttpStatusCode.OK) }).ask(config, messages).toList()
        assertEquals(listOf<AskEvent>(AskEvent.Failed(AskFailure(AskError.BAD_RESPONSE))), events)
    }

    @Test
    fun `a huge line that is not data is cut off too and a line just under the limit is read`() = realTime {
        val body = sse(delta("Hi"), ": " + content(70_000), delta("never"))
        assertEquals(listOf(AskEvent.Delta("Hi"), AskEvent.Failed(AskFailure(AskError.BAD_RESPONSE))), engine({ respond(bytes(body), HttpStatusCode.OK) }).ask(config, messages).toList())
        val big = content(60_000)
        assertEquals(listOf(AskEvent.Delta(big), AskEvent.Done), engine({ respond(bytes(sse(delta(big), "data: [DONE]")), HttpStatusCode.OK) }).ask(config, messages).toList())
    }

    @Test
    fun `thousands of short lines that are not data cannot fill memory`() = realTime {
        val body = (1..5_000).joinToString("\n") { content(100) }
        assertEquals(listOf<AskEvent>(AskEvent.Failed(AskFailure(AskError.BAD_RESPONSE))), engine({ respond(bytes(body), HttpStatusCode.OK) }).ask(config, messages).toList())
    }

    @Test
    fun `an answer is cut off at 64 KiB of text with a note and one that is exactly that long is whole`() = realTime {
        val chunk = content(1_000)
        val tooLong = sse(*Array(100) { delta(chunk) }, "data: [DONE]")
        val events = engine({ respond(bytes(tooLong), HttpStatusCode.OK) }).ask(config, messages).toList()
        assertEquals(AskEvent.Truncated, events.last())
        assertEquals(65_536, events.filterIsInstance<AskEvent.Delta>().sumOf { it.text.length })
        assertFalse(AskEvent.Done in events)
        val exact = sse(*Array(64) { delta(content(1_024)) }, "data: [DONE]")
        val whole = engine({ respond(bytes(exact), HttpStatusCode.OK) }).ask(config, messages).toList()
        assertEquals(AskEvent.Done, whole.last())
        assertEquals(65_536, whole.filterIsInstance<AskEvent.Delta>().sumOf { it.text.length })
    }

    // Timeout closes the mock response while its fixture is writing or flushing.
    private suspend fun trickle(step: suspend () -> Unit) {
        try { while (true) step() } catch (_: ClosedByteChannelException) { }
    }

    @Test
    fun `the fixture writer completes when the reader cancels its channel`() = runTest {
        val body = ByteChannel()
        trickle {
            body.writeStringUtf8("a")
            body.cancel(ClosedByteChannelException())
            body.flush()
        }
    }

    @Test
    fun `a service that trickles bytes is stopped by the total time cap that a trickle does not reset`() = realTime {
        val body = ByteChannel()
        val writer = launch { trickle { delay(40); body.writeStringUtf8(delta("x") + "\n\n"); body.flush() } }
        val started = TimeSource.Monotonic.markNow()
        val events = engine({ respond(body, HttpStatusCode.OK) }, totalTimeoutMs = 500).ask(config, messages).toList()
        writer.cancel()
        assertEquals(AskEvent.Failed(AskFailure(AskError.TIMEOUT)), events.last())
        assertTrue(events.size > 3 && events.dropLast(1).all { it is AskEvent.Delta }, "bytes kept arriving the whole time: $events")
        assertTrue(started.elapsedNow() in 450.milliseconds..5.seconds, "stopped by the cap, not by the end of the data: ${started.elapsedNow()}")
    }

    @Test
    fun `one byte at a time without a line end is stopped by the time cap and never builds a line`() = realTime {
        val body = ByteChannel()
        val writer = launch { trickle { delay(20); body.writeStringUtf8("a"); body.flush() } }
        val events = engine({ respond(body, HttpStatusCode.OK) }, totalTimeoutMs = 400).ask(config, messages).toList()
        writer.cancel()
        assertEquals(listOf<AskEvent>(AskEvent.Failed(AskFailure(AskError.TIMEOUT))), events)
    }

    @Test
    fun `no failure the engine reports and nothing it prints holds the key or the question`() = realTime {
        val echo = "the key was $secret and the question was: Who is Darcy?"
        val outcomes = listOf(
            engine({ respondError(HttpStatusCode.BadRequest, echo) }),
            engine({ respond(echo, HttpStatusCode.OK) }),
            engine({ respond(sse("""data: {"error":{"message":"$echo"}}"""), HttpStatusCode.OK) }),
            engine({ throw RuntimeException(echo) }),
            engine({ respond(bytes("data: " + echo + content(200_000)), HttpStatusCode.OK) }),
        ).flatMap { it.ask(config, messages).toList() }
        val printed = outcomes.joinToString("\n") { it.toString() } + engine({ respond("", HttpStatusCode.OK) }).toString() + config + AskServiceConfig("u", "m", secret, keyUnreadable = true)
        assertFalse(secret in printed)
        assertFalse("Who is Darcy" in printed)
        assertTrue(outcomes.all { it is AskEvent.Failed })
    }

    // ---- Round 3: every status, the byte count, the lookup.

    /** A body that never ends: [piece] again and again until the reader cancels it. [written] counts the bytes that went in. */
    private class EndlessBody(private val piece: String) {
        val channel = ByteChannel()
        @kotlin.concurrent.Volatile var written = 0L
        fun start(scope: CoroutineScope) = scope.launch {
            try { while (true) { channel.writeStringUtf8(piece); channel.flush(); written += piece.length; delay(1) } } catch (_: Throwable) { }
        }
    }

    @Test
    fun `a failing status with an endless body is answered quickly and only a few KiB of it are read`() = realTime {
        val body = EndlessBody(content(16_384))
        val writer = body.start(this)
        val started = TimeSource.Monotonic.markNow()
        val events = engine({ respond(body.channel, HttpStatusCode.BadRequest) }, totalTimeoutMs = 4_000).ask(config, messages).toList()
        writer.cancel()
        assertEquals(listOf<AskEvent>(AskEvent.Failed(AskFailure(AskError.REFUSED))), events)
        assertTrue(started.elapsedNow() < 2.seconds, "the error must not wait for the end of the body: ${started.elapsedNow()}")
        assertTrue(body.written < 1_000_000, "read far more than an error needs: ${body.written}")
    }

    @Test
    fun `a context length error is still read from the first KiB of a long 400 body`() = realTime {
        val long = """{"error":{"message":"maximum context length is 4096 tokens"}}""" + content(3_000_000)
        assertEquals(AskError.TOO_LONG, failure(engine({ respond(bytes(long), HttpStatusCode.BadRequest) })))
    }

    @Test
    fun `an endless stream of blank lines is cut by the byte cap and not the time cap`() = realTime {
        val body = EndlessBody("\n".repeat(65_536))
        val writer = body.start(this)
        val started = TimeSource.Monotonic.markNow()
        val events = engine({ respond(body.channel, HttpStatusCode.OK) }, totalTimeoutMs = 10_000).ask(config, messages).toList()
        writer.cancel()
        assertEquals(listOf<AskEvent>(AskEvent.Failed(AskFailure(AskError.BAD_RESPONSE))), events)
        assertTrue(started.elapsedNow() < 8.seconds, "stopped by the time cap, not the byte cap: ${started.elapsedNow()}")
    }

    @Test
    fun `an ipv6 link local address that needs its zone is refused with the plain error and nothing is sent`() = realTime {
        val seen = mutableListOf<HttpRequestData>()
        val events = askPlain(lan, listOf("fe80:0:0:0:1:2:3:4%wlan0"), seen)
        assertEquals(listOf<AskEvent>(AskEvent.Failed(AskFailure(AskError.INSECURE))), events)
        assertTrue(seen.isEmpty())
    }

    @Test
    fun `a stream with many comment event id and retry lines is a legitimate answer`() = realTime {
        val noise = (1..4_000).flatMap { listOf(": keep-alive " + content(60), "event: message", "id: $it", "retry: 3000", "x-note: " + content(60)) }
        val body = noise.joinToString("\n", postfix = "\n") + "\n" + sse(delta("Hi"), "data: [DONE]") + noise.joinToString("\n")
        assertEquals(listOf(AskEvent.Delta("Hi"), AskEvent.Done), engine({ respond(bytes(body), HttpStatusCode.OK) }).ask(config, messages).toList())
    }

    @Test
    fun `comment lines before and after a plain json body do not count but the body does`() = realTime {
        val comments = (1..3_000).joinToString("\n") { ": " + content(80) }
        val json = """{"choices":[{"message":{"content":"All at once"}}]}"""
        assertEquals(listOf(AskEvent.Delta("All at once"), AskEvent.Done), engine({ respond(bytes(comments + "\n" + json), HttpStatusCode.OK) }).ask(config, messages).toList())
    }
}
