package com.retro99.reader.data.ask

import com.retro99.base.network.classifyNetworkFailure
import com.retro99.base.network.parseRetryAfterMillis
import com.retro99.reader.domain.ask.AskEngine
import com.retro99.reader.domain.ask.AskError
import com.retro99.reader.domain.ask.AskEvent
import com.retro99.reader.domain.ask.AskFailure
import com.retro99.reader.domain.ask.AskMessage
import com.retro99.reader.domain.ask.AskServiceConfig
import com.retro99.reader.domain.ask.isIpLiteral
import com.retro99.reader.domain.ask.isLocalAddress
import com.retro99.reader.domain.ask.mapAskStatus
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.url
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.utils.io.charsets.TooLongLineException
import io.ktor.utils.io.cancel
import io.ktor.utils.io.counted
import io.ktor.utils.io.readRemaining
import io.ktor.utils.io.readUTF8Line
import kotlinx.io.readString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/**
 * Asks an OpenAI-compatible chat endpoint (OpenAI, OpenRouter, Ollama, LM Studio, ...) and streams the answer when the
 * endpoint streams (server-sent events); an endpoint that answers with one JSON body works too.
 *
 * The question, the book text and the key are sent to the one address the reader typed and nowhere else: redirects are
 * not followed (a redirect would carry the key to another host), nothing is logged, and a failure is reduced to an
 * [AskError] (the service's own message may echo the question, so it is never kept).
 */
class OpenAiAskEngine(
    private val httpClient: HttpClient,
    /** Every address a name leads to (text form), empty when it does not resolve; asked before plain http goes to a name. */
    private val resolve: suspend (host: String) -> List<String> = { emptyList() },
    private val clock: Clock = Clock.System,
    private val totalTimeoutMs: Long = TOTAL_TIMEOUT_MS,
) : AskEngine {

    override fun ask(config: AskServiceConfig, messages: List<AskMessage>): Flow<AskEvent> = channelFlow {
        val endpoint = config.endpoint?.let { runCatching { Url(it) }.getOrNull() }
        if (endpoint == null) { send(AskEvent.Failed(AskFailure(AskError.NOT_CONFIGURED))); return@channelFlow }
        try {
            // The whole exchange, lookup and connect included, in one time budget that no trickle of bytes resets.
            withTimeout(totalTimeoutMs) {
                val target = target(endpoint)
                if (target == null) { send(AskEvent.Failed(AskFailure(AskError.INSECURE))); return@withTimeout }
                httpClient.preparePost {
                    url(target.url)
                    target.hostHeader?.let { header(HttpHeaders.Host, it) }
                    header(HttpHeaders.Accept, "text/event-stream, application/json")
                    if (config.apiKey.isNotBlank()) header(HttpHeaders.Authorization, "Bearer ${config.apiKey.trim()}")
                    setBody(TextContent(requestBody(config.model.trim(), messages), ContentType.Application.Json))
                    timeout {
                        requestTimeoutMillis = totalTimeoutMs
                        socketTimeoutMillis = SOCKET_TIMEOUT_MS
                    }
                }.execute { response -> read(response) }
            }
        } catch (error: TimeoutCancellationException) {
            send(AskEvent.Failed(AskFailure(AskError.TIMEOUT)))
        } catch (error: CancellationException) {
            throw error
        } catch (error: HttpRequestTimeoutException) {
            send(AskEvent.Failed(AskFailure(AskError.TIMEOUT)))
        } catch (error: Exception) {
            send(AskEvent.Failed(AskFailure(if (classifyNetworkFailure(error).isTimeout) AskError.TIMEOUT else AskError.NETWORK)))
        }
    }

    private class Target(val url: Url, val hostHeader: String?)

    /**
     * Where the request goes, or null when it must not go there. https goes as typed. Plain http goes only to an address on this device or
     * network, checked on the address itself: a typed address as it is, a name on every address it resolves to, and the request then
     * connects to the first of those (with the typed name as Host), so a second lookup cannot lead somewhere else.
     */
    private suspend fun target(url: Url): Target? {
        if (url.protocol != URLProtocol.HTTP) return Target(url, null)
        val host = url.host.removeSurrounding("[", "]")
        if (isIpLiteral(host)) return if (isLocalAddress(host)) Target(url, null) else null
        // The system lookup cannot be interrupted: it runs on its own and is waited for, so the time cap cuts the wait, not the lookup.
        val addresses = try { lookups.async { resolve(host) }.await() } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { emptyList() }
        // An address that needs its zone (fe80::1%wlan0) cannot be connected to as pinned: refused, with the same plain error.
        if (addresses.isEmpty() || addresses.any { '%' in it } || !addresses.all(::isLocalAddress)) return null
        val first = addresses.first().removeSurrounding("[", "]")
        val pinned = URLBuilder(url).apply { this.host = if (':' in first) "[$first]" else first }.build()
        val port = url.specifiedPort.takeIf { it != 0 && it != url.protocol.defaultPort }
        return Target(pinned, url.host + (port?.let { ":$it" } ?: ""))
    }

    /** Reads the answer under the limits: a line, the plain body and the answer text are each bounded. */
    private suspend fun ProducerScope<AskEvent>.read(response: HttpResponse) {
        val status = response.status.value
        if (status !in 200..299) {
            val retry = parseRetryAfterMillis(response.headers[HttpHeaders.RetryAfter], clock.now().toEpochMilliseconds())?.div(1000)
            val body = if (status == 400) errorBody(response) else ""
            send(AskEvent.Failed(mapAskStatus(status, body, retry)))
            return
        }
        val channel = response.bodyAsChannel().counted()
        val parser = SseAnswerParser()
        var raw = 0L
        while (true) {
            val line = try { channel.readUTF8Line(MAX_LINE) } catch (_: TooLongLineException) {
                send(AskEvent.Failed(AskFailure(AskError.BAD_RESPONSE)))
                return
            } ?: break
            raw = channel.totalBytesRead // bytes as read, line endings and blank lines included
            if (raw > MAX_BODY) { send(AskEvent.Failed(AskFailure(AskError.BAD_RESPONSE))); return }
            for (event in parser.line(line)) {
                send(event)
                if (event !is AskEvent.Delta) return
            }
        }
        parser.finish().forEach { send(it) }
    }

    /** The first [MAX_ERROR_BODY] bytes of an error body, the rest is never read: it is only looked at for "context length". */
    private suspend fun errorBody(response: HttpResponse): String = runCatching {
        val channel = response.bodyAsChannel()
        try { channel.readRemaining(MAX_ERROR_BODY).readString() } finally { channel.cancel(null) }
    }.onFailure { if (it is CancellationException) throw it }.getOrDefault("")

    private val lookups = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        const val MAX_ERROR_BODY = 4L * 1024

        /** The whole answer, however slowly its bytes arrive: a trickle does not reset it. */
        const val TOTAL_TIMEOUT_MS = 120_000L
        const val SOCKET_TIMEOUT_MS = 90_000L

        /** One line of the stream, in bytes; a service that sends more is not sending an answer. */
        const val MAX_LINE = 64 * 1024

        /** The answer text kept: 64 KiB, then the answer is cut off with a note. */
        const val MAX_ANSWER = 64 * 1024

        /** All the bytes read of one answer, however they are cut into lines (JSON around the text, keep-alives). */
        const val MAX_BODY = 8L * 1024 * 1024

        /** No temperature and no token limit: some current models refuse either one. */
        fun requestBody(model: String, messages: List<AskMessage>): String = buildJsonObject {
            put("model", model)
            put("stream", true)
            put("messages", buildJsonArray {
                messages.forEach { add(buildJsonObject { put("role", it.role); put("content", it.content) }) }
            })
        }.toString()
    }
}

/**
 * Reads an answer line by line: "data: {json}" lines of a stream (ending with "data: [DONE]"), or the plain lines of a
 * single JSON body when the service did not stream.
 */
internal class SseAnswerParser {
    private val plain = StringBuilder()
    private var streamed = false
    private var finished = false
    private var answerLength = 0

    fun line(raw: String): List<AskEvent> {
        if (finished) return emptyList()
        val line = raw.trimEnd()
        if (!line.startsWith("data:")) {
            // Only a body that is not a stream is kept; stream fields and comments (": ping", "event: x", "id: 1", "retry: 3000", any other field) are not text.
            if (!streamed && !SSE_FIELD.containsMatchIn(line)) {
                plain.append(line)
                if (plain.length > OpenAiAskEngine.MAX_ANSWER * 2) { finished = true; return listOf(AskEvent.Failed(AskFailure(AskError.BAD_RESPONSE))) }
            }
            return emptyList()
        }
        streamed = true
        val data = line.removePrefix("data:").trim()
        if (data.isEmpty()) return emptyList()
        if (data == "[DONE]") { finished = true; return listOf(AskEvent.Done) }
        val element = runCatching { Json.parseToJsonElement(data) }.getOrNull() as? JsonObject
            ?: return emptyList() // a keep-alive or a part this reader does not know is skipped, not fatal
        return when (val outcome = chunk(element)) {
            is AskEvent.Failed -> { finished = true; listOf(outcome) }
            is AskEvent.Delta -> capped(outcome)
            else -> listOfNotNull(outcome)
        }
    }

    /** The end of the body: a stream that stopped without [DONE] still ends the answer, and one JSON body is read whole. */
    fun finish(): List<AskEvent> {
        if (finished) return emptyList()
        finished = true
        if (streamed) return listOf(AskEvent.Done)
        val body = runCatching { Json.parseToJsonElement(plain.toString()) }.getOrNull() as? JsonObject
            ?: return listOf(AskEvent.Failed(AskFailure(AskError.BAD_RESPONSE)))
        body["error"]?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.let { return listOf(AskEvent.Failed(AskFailure(AskError.REFUSED))) }
        val text = firstChoice(body)?.get("message")?.let { (it as? JsonObject)?.get("content") }?.text()
        return if (text.isNullOrEmpty()) listOf(AskEvent.Failed(AskFailure(AskError.BAD_RESPONSE)))
        else capped(AskEvent.Delta(text)) + if (answerLength > OpenAiAskEngine.MAX_ANSWER) emptyList() else listOf(AskEvent.Done)
    }

    /** The text up to the limit, then a cut-off note instead of the rest. */
    private fun capped(delta: AskEvent.Delta): List<AskEvent> {
        val room = OpenAiAskEngine.MAX_ANSWER - answerLength
        answerLength += delta.text.length
        if (answerLength <= OpenAiAskEngine.MAX_ANSWER) return listOf(delta)
        finished = true
        return listOfNotNull(delta.text.take(room.coerceAtLeast(0)).takeIf { it.isNotEmpty() }?.let { AskEvent.Delta(it) }, AskEvent.Truncated)
    }

    private fun chunk(body: JsonObject): AskEvent? {
        if (body["error"]?.takeIf { it !is kotlinx.serialization.json.JsonNull } != null) return AskEvent.Failed(AskFailure(AskError.REFUSED))
        val choice = firstChoice(body) ?: return null
        val text = (choice["delta"] as? JsonObject)?.get("content")?.text()
        if (!text.isNullOrEmpty()) return AskEvent.Delta(text)
        if (choice["finish_reason"].text() == "content_filter") return AskEvent.Failed(AskFailure(AskError.REFUSED))
        return null
    }

    private fun firstChoice(body: JsonObject): JsonObject? = (body["choices"] as? JsonArray)?.firstOrNull() as? JsonObject

    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private companion object {
        /** A comment (":") or a field line ("name:"); a line of a JSON body starts with a brace, a bracket, a quote or a blank. */
        val SSE_FIELD = Regex("^(:|[A-Za-z][A-Za-z0-9_-]*:)")
    }
}
