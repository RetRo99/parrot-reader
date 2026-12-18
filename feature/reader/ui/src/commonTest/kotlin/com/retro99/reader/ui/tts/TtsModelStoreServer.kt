package com.retro99.reader.ui.tts

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlin.concurrent.Volatile
import okio.ByteString.Companion.toByteString

/**
 * A voice pack host for [TtsModelStoreTest], on ktor's MockEngine so it runs on every
 * platform: it serves a manifest and a few small assets with their real SHA-256 values,
 * honours `Range` the way GitHub's asset CDN does, and can be told to answer slowly or to
 * cut an answer short so a download has to be resumed. Every request it sees is recorded,
 * so a test can assert on the resume offset.
 *
 * Its [client] is built the way production builds one — the trusted-redirect rule and
 * HttpTimeout included — so the addresses stay the real GitHub ones.
 */
internal class TtsModelStoreServer {

    data class Request(val path: String, val range: String?)

    private val lock = SynchronizedObject()
    private val assets = mutableMapOf<String, ByteArray>()

    /** One-shot: the named asset's next answer stops after this many bytes. */
    private val truncateAfter = mutableMapOf<String, Int>()

    /** Lasting: every answer for the named asset stops after this many bytes. */
    private val truncateAlways = mutableMapOf<String, Int>()

    /** Milliseconds of pause before each 64 KB block of the named asset. */
    private val throttle = mutableMapOf<String, Long>()

    private val recorded = mutableListOf<Request>()

    /** Address prefixes that answer with a redirect to the paired address. */
    private val redirects = mutableMapOf<String, String>()

    val requests: List<Request> get() = synchronized(lock) { recorded.toList() }

    @Volatile
    var manifestBody: String = ""

    @Volatile
    var manifestDelayMs: Long = 0L

    val client: HttpClient = HttpClient(MockEngine { request -> handle(request) }) {
        followRedirects = false
        install(HttpTimeout)
    }.followingOnlyTrustedRedirects()

    fun stop() {
        client.close()
    }

    fun putAsset(version: String, name: String, bytes: ByteArray) {
        synchronized(lock) { assets["$version/$name"] = bytes }
    }

    fun truncateNextAnswer(version: String, name: String, afterBytes: Int) {
        synchronized(lock) { truncateAfter["$version/$name"] = afterBytes }
    }

    fun truncateEveryAnswer(version: String, name: String, afterBytes: Int) {
        synchronized(lock) { truncateAlways["$version/$name"] = afterBytes }
    }

    fun serveEveryAnswerWhole() {
        synchronized(lock) {
            truncateAlways.clear()
            truncateAfter.clear()
        }
    }

    fun throttle(version: String, name: String, millisPerBlock: Long) {
        synchronized(lock) { throttle["$version/$name"] = millisPerBlock }
    }

    fun redirect(from: String, to: String) {
        synchronized(lock) { redirects[from] = to }
    }

    fun requestsFor(version: String, name: String): List<Request> =
        requests.filter { request -> request.path == "$version/$name" }

    fun assetUrl(version: String, name: String): String =
        TtsModelManifestValidator.TRUSTED_URL_PREFIX + "$version/$name"

    /** Answered after [manifestDelayMs]; any other address that is not an asset is a 404. */
    val manifestAddress: String = "https://github.com/RetRo99/tts-models/releases/latest/download/manifest.json"

    /** An address on a trusted host that accepts and never answers in time, like a captive portal. */
    val silentAddress: String = "https://github.com/RetRo99/tts-models/silent/manifest.json"

    private suspend fun MockRequestHandleScope.handle(request: HttpRequestData): HttpResponseData {
        val url = request.url.toString()
        val path = url.removePrefix(TtsModelManifestValidator.TRUSTED_URL_PREFIX)
        val range = request.headers[HttpHeaders.Range]
        synchronized(lock) { recorded += Request(path, range) }
        synchronized(lock) { redirects[url] }?.let { location ->
            return respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, location))
        }
        if (url == silentAddress) {
            delay(SILENT_MS)
            return respond("", HttpStatusCode.GatewayTimeout)
        }
        if (url == manifestAddress) {
            if (manifestDelayMs > 0L) delay(manifestDelayMs)
            return respond(manifestBody, HttpStatusCode.OK)
        }
        val bytes = synchronized(lock) { assets[path] }
            ?: return respond("", HttpStatusCode.NotFound)
        val offset = range
            ?.let { header -> RANGE.find(header)?.groupValues?.get(1)?.toIntOrNull() }
            ?: 0
        if (offset > bytes.size) return respond("", HttpStatusCode(416, "Range Not Satisfiable"))
        val body = bytes.copyOfRange(offset, bytes.size)
        val (limit, pausePerBlock) = synchronized(lock) {
            (truncateAfter.remove(path) ?: truncateAlways[path] ?: body.size).coerceAtMost(body.size) to
                (throttle[path] ?: 0L)
        }
        val content = CoroutineScope(Dispatchers.IO).writer {
            var written = 0
            while (written < limit) {
                val count = minOf(BLOCK, limit - written)
                if (pausePerBlock > 0L) delay(pausePerBlock)
                channel.writeFully(body, written, written + count)
                channel.flush()
                written += count
            }
        }.channel
        return if (offset > 0) {
            respond(
                content,
                HttpStatusCode.PartialContent,
                headersOf(HttpHeaders.ContentRange, "bytes $offset-${bytes.size - 1}/${bytes.size}"),
            )
        } else {
            respond(content, HttpStatusCode.OK)
        }
    }

    companion object {
        private const val BLOCK = 64 * 1024
        private const val SILENT_MS = 15_000L
        private val RANGE = Regex("bytes=([0-9]+)-")

        fun sha256(bytes: ByteArray): String = bytes.toByteString().sha256().hex()
    }
}
