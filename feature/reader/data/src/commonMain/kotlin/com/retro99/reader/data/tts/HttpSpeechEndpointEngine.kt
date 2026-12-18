package com.retro99.reader.data.tts

import com.retro99.reader.domain.ask.isIpLiteral
import com.retro99.reader.domain.ask.isLocalAddress
import com.retro99.reader.domain.ask.isLoopbackAddress
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointEngine
import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.reader.domain.tts.endpoint.SpeechResult
import com.retro99.reader.domain.tts.endpoint.SpeechServerKind
import com.retro99.reader.domain.tts.endpoint.SpeechWav
import com.retro99.reader.domain.tts.endpoint.mapSpeechStatus
import com.retro99.base.network.classifyNetworkFailure
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.content.TextContent
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.coroutines.cancellation.CancellationException

/**
 * Asks an OpenAI-compatible speech endpoint (POST .../audio/speech: Kokoro-FastAPI, openedai-speech, OpenAI) for one sentence as WAV,
 * or Xiaomi MiMo (POST .../chat/completions, base64 WAV in the JSON answer) when the setup's kind says so.
 *
 * Same rules as [com.retro99.reader.data.ask.OpenAiAskEngine]: the text and the key go to the one address the reader typed and nowhere
 * else (redirects are not followed, plain http only to this network, checked on what a name resolves to), nothing is logged, the whole
 * exchange has one time cap, and a failure is reduced to a [SpeechFailure] (the server's own message may echo the text, so it is never kept).
 * The answer must be a 16-bit PCM WAV within [maxBytes].
 */
class HttpSpeechEndpointEngine(
    private val httpClient: HttpClient,
    /** Every address a name leads to (text form), empty when it does not resolve; asked before plain http goes to a name. */
    private val resolve: suspend (host: String) -> List<String> = { emptyList() },
    private val totalTimeoutMs: Long = TOTAL_TIMEOUT_MS,
    private val maxBytes: Long = MAX_AUDIO_BYTES,
    /** Whether the phone is on Wi-Fi or Ethernet (LocalNetwork.allowsLocalAddress); plain http to a private address needs it. */
    private val allowsLocalAddress: () -> Boolean = { true },
) : SpeechEndpointEngine {

    override suspend fun speak(config: SpeechEndpointConfig, text: String, speed: Float): SpeechResult {
        val endpoint = config.speechUrl?.let { runCatching { Url(it) }.getOrNull() }
            ?: return SpeechResult.Failed(SpeechFailure.NOT_CONFIGURED)
        return try {
            withTimeout(totalTimeoutMs) {
                val target = target(endpoint)
                if (target.url == null) return@withTimeout SpeechResult.Failed(target.refusal ?: SpeechFailure.INSECURE)
                httpClient.preparePost {
                    url(target.url)
                    target.hostHeader?.let { header(HttpHeaders.Host, it) }
                    header(HttpHeaders.Accept, if (config.kind == SpeechServerKind.MIMO) "application/json" else "audio/wav, audio/*")
                    if (config.apiKey.isNotBlank()) header(HttpHeaders.Authorization, "Bearer ${config.apiKey.trim()}")
                    setBody(TextContent(requestBody(config, text, speed), ContentType.Application.Json))
                    timeout {
                        requestTimeoutMillis = totalTimeoutMs
                        socketTimeoutMillis = SOCKET_TIMEOUT_MS
                    }
                }.execute { response -> read(response, config.kind) }
            }
        } catch (error: TimeoutCancellationException) {
            SpeechResult.Failed(SpeechFailure.TIMEOUT)
        } catch (error: CancellationException) {
            throw error
        } catch (error: HttpRequestTimeoutException) {
            SpeechResult.Failed(SpeechFailure.TIMEOUT)
        } catch (error: Exception) {
            SpeechResult.Failed(if (classifyNetworkFailure(error).isTimeout) SpeechFailure.TIMEOUT else SpeechFailure.NETWORK)
        }
    }

    /** Where the request goes ([url]), or why it must not go there ([refusal]; null means "not this network"). */
    private class Target(val url: Url?, val hostHeader: String?, val refusal: SpeechFailure? = null)

    private val refused = Target(null, null)
    private val needsLocalNetwork = Target(null, null, SpeechFailure.LOCAL_NETWORK_ONLY)

    /**
     * Where the request goes. https goes as typed. Plain http goes only to an address on this device or network (the Ask engine's rule),
     * and, unless that address is this phone itself, only while the phone is on Wi-Fi or Ethernet ([allowsLocalAddress]): on mobile data
     * a private address is some other network's.
     */
    private suspend fun target(url: Url): Target {
        if (url.protocol != URLProtocol.HTTP) return Target(url, null)
        val host = url.host.removeSurrounding("[", "]")
        if (isIpLiteral(host)) {
            if (!isLocalAddress(host)) return refused
            return if (isLoopbackAddress(host) || allowsLocalAddress()) Target(url, null) else needsLocalNetwork
        }
        // The system lookup cannot be interrupted, but the wait for it ends with the call: the answer of an abandoned lookup is dropped.
        val lookup = lookups.async { resolve(host) }
        val addresses = try { lookup.await() } catch (cancelled: CancellationException) { lookup.cancel(); throw cancelled } catch (_: Exception) { emptyList() }
        if (addresses.isEmpty() || addresses.any { '%' in it } || !addresses.all(::isLocalAddress)) return refused
        if (!addresses.all(::isLoopbackAddress) && !allowsLocalAddress()) return needsLocalNetwork
        val first = addresses.first().removeSurrounding("[", "]")
        val pinned = URLBuilder(url).apply { this.host = if (':' in first) "[$first]" else first }.build()
        val port = url.specifiedPort.takeIf { it != 0 && it != url.protocol.defaultPort }
        return Target(pinned, url.host + (port?.let { ":$it" } ?: ""))
    }

    private suspend fun read(response: HttpResponse, kind: SpeechServerKind): SpeechResult {
        val status = response.status.value
        // An error body is never read: it may echo the text.
        if (status !in 200..299) return SpeechResult.Failed(mapSpeechStatus(status))
        // JSON parsing and base64 decoding hold several copies; MiMo needs a smaller audio limit.
        val audioCap = if (kind == SpeechServerKind.MIMO) minOf(maxBytes, MAX_MIMO_AUDIO_BYTES) else maxBytes
        val cap = if (kind == SpeechServerKind.MIMO) (audioCap + 2) / 3 * 4 + JSON_ROOM else audioCap
        val channel = response.bodyAsChannel()
        val body = try { channel.readRemaining(cap + 1).readByteArray() } finally { channel.cancel(null) }
        if (body.size > cap) return SpeechResult.Failed(SpeechFailure.BAD_AUDIO)
        val bytes = if (kind == SpeechServerKind.MIMO) mimoAudio(body) else body
        if (bytes == null || bytes.size > audioCap) return SpeechResult.Failed(SpeechFailure.BAD_AUDIO)
        val wav = SpeechWav.normalize(bytes) ?: return SpeechResult.Failed(SpeechFailure.BAD_AUDIO)
        return SpeechResult.Audio(wav)
    }

    private val lookups = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        /** One sentence, lookup and connect included; a trickle of bytes does not reset it. */
        const val TOTAL_TIMEOUT_MS = 60_000L
        const val SOCKET_TIMEOUT_MS = 45_000L

        /** One sentence of audio: 32 MB is about 11 minutes at 24 kHz. */
        const val MAX_AUDIO_BYTES = 32L * 1024 * 1024

        /** One sentence at 24 kHz: about 175 seconds; JSON/base64 copies stay bounded (about 5 x this at the peak, QA-BUG-0743). */
        const val MAX_MIMO_AUDIO_BYTES = 8L * 1024 * 1024

        /** Room in a MiMo answer for the JSON around the audio. */
        private const val JSON_ROOM = 64L * 1024

        /** The audio in a MiMo answer (choices[0].message.audio.data, base64), or null when there is none or it is not base64. */
        @OptIn(ExperimentalEncodingApi::class)
        internal fun mimoAudio(body: ByteArray): ByteArray? = runCatching {
            val data = Json.parseToJsonElement(body.decodeToString()).jsonObject["choices"]!!.jsonArray[0]
                .jsonObject["message"]!!.jsonObject["audio"]!!.jsonObject["data"]!!.jsonPrimitive.content
            Base64.decode(data)
        }.getOrNull()

        fun requestBody(config: SpeechEndpointConfig, text: String, speed: Float): String =
            if (config.kind == SpeechServerKind.MIMO) mimoBody(config, text) else openAiBody(config, text, speed)

        // shortcut: MiMo has no speed field (its docs steer pace only through a spoken style prompt), so the reader's speed is not sent; add a style message if owners ask.
        private fun mimoBody(config: SpeechEndpointConfig, text: String): String = buildJsonObject {
            put("model", config.model.trim())
            putJsonArray("messages") { addJsonObject { put("role", "assistant"); put("content", text) } }
            putJsonObject("audio") { put("format", "wav"); put("voice", config.voice.trim()) }
        }.toString()

        /** The speed range OpenAI-compatible servers take. */
        private fun openAiBody(config: SpeechEndpointConfig, text: String, speed: Float): String = buildJsonObject {
            put("model", config.model.trim())
            put("input", text)
            put("voice", config.voice.trim())
            put("response_format", "wav")
            put("speed", speed.coerceIn(0.25f, 4f).toDouble())
        }.toString()
    }
}
