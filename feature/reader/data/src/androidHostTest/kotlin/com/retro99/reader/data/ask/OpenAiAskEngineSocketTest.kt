package com.retro99.reader.data.ask

import com.retro99.reader.domain.ask.AskEvent
import com.retro99.reader.domain.ask.AskMessage
import com.retro99.reader.domain.ask.AskServiceConfig
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import com.retro99.reader.domain.ask.AskError
import com.retro99.reader.domain.ask.AskFailure

/** The engine the Android app uses, over a real socket: plain http to a name connects to the address that was checked, with the typed name as Host. */
class OpenAiAskEngineSocketTest {
    @Test
    fun `plain http to a name connects to the checked address and sends the typed name as Host`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        var host: String? = null
        server.createContext("/") { exchange ->
            host = exchange.requestHeaders.getFirst("Host")
            val body = "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]\n\n".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val port = server.address.port
            val engine = OpenAiAskEngine(HttpClient(OkHttp) { followRedirects = false }, resolve = { listOf("127.0.0.1") })
            // The name does not exist: only the pinned address can have been connected to.
            val events = engine.ask(AskServiceConfig("http://ollama.example.test:$port/v1", "m", "k"), listOf(AskMessage("user", "q"))).toList()
            assertEquals(listOf(AskEvent.Delta("ok"), AskEvent.Done), events)
            assertEquals("ollama.example.test:$port", host)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `a name lookup that blocks is stopped by the total time cap and nothing is sent`() = runBlocking {
        val started = TimeSource.Monotonic.markNow()
        val engine = OpenAiAskEngine(HttpClient(OkHttp) { followRedirects = false }, resolve = { Thread.sleep(6_000); listOf("192.168.1.5") }, totalTimeoutMs = 300)
        val events = engine.ask(AskServiceConfig("http://books.lan:8080/v1", "m", "k"), listOf(AskMessage("user", "q"))).toList()
        assertEquals(listOf<AskEvent>(AskEvent.Failed(AskFailure(AskError.TIMEOUT))), events)
        assertTrue(started.elapsedNow() < 3.seconds, "the cap must hold while the system looks a name up: ${started.elapsedNow()}")
    }
}
