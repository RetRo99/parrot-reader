@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class, io.ktor.utils.io.InternalAPI::class)

package com.retro99.network.implementation

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.js.Js
import io.ktor.client.engine.js.JsClientEngineConfig
import io.ktor.client.fetch.RequestInit
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.js.Promise
import retro99.network.api.DownloadTap
import retro99.network.api.SuppressBrowserReachabilityNoticeAttribute
import org.w3c.fetch.Response
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

// Ktor's browser engine, telling the page when a request got no answer (server-notice.mjs shows
// the web's message for a user's server or catalogue). Requests and answers are not touched;
// a failed fetch is thrown as an IOException (below). Every request goes through connector.mjs,
// which sends those for servers approved in Parrot Connector through the extension.
actual fun getHttpEngine(): HttpClientEngineFactory<*> = NoticeEngineFactory

private object NoticeEngineFactory : HttpClientEngineFactory<JsClientEngineConfig> {
    override fun create(block: JsClientEngineConfig.() -> Unit): HttpClientEngine = NoticeEngine(
        Js.create {
            block()
            fetch = { url, init -> jsConnectorFetch(url, init) }
        },
    )
}

// Ktor's browser engine drops Content-Length from every answer, as fetch may have unzipped the
// body. An answer that says it is not zipped keeps the length under LENGTH_HEADER, for a
// download's percent (withLength).
private fun jsConnectorFetch(url: String, init: RequestInit?): Promise<Response> = js(
    """(globalThis.parrotConnector ? globalThis.parrotConnector.fetch(url, init) : globalThis.fetch(url, init)).then(r => {
        const length = r.headers.get('content-length');
        if (length === null || r.headers.has('content-encoding')) return r;
        const headers = new Headers(r.headers);
        headers.set('x-parrot-length', length);
        Object.defineProperty(r, 'headers', { value: headers });
        return r;
    })""",
)

private const val LENGTH_HEADER = "x-parrot-length"

private class NoticeEngine(private val inner: HttpClientEngine) : HttpClientEngine by inner {
    // The interface's own install, so its pipeline calls this execute and not the inner one's.
    override fun install(client: HttpClient) = super<HttpClientEngine>.install(client)

    override suspend fun execute(data: HttpRequestData): HttpResponseData = try {
        inner.execute(withShortAccept(data)).withLength(data)
    } catch (e: Throwable) {
        if (e is CancellationException) throw e
        val failure = generateSequence(e) { it.cause }.take(5).joinToString(" <- ") { "${it::class.simpleName}: ${it.message}" }
        val notice = if (data.attributes.contains(SuppressBrowserReachabilityNoticeAttribute)) null else {
            jsNotice(failure, data.url.toString(), data.headers[HttpHeaders.Accept].orEmpty(), data.headers.contains("apikey"), data.method.value)
        }
        // Ktor's browser engine fails a fetch with a kotlin.Error ("Fail to fetch"), which the
        // shared code (written for OkHttp and Darwin, which throw IOException) does not catch:
        // the call never ends and its screen keeps spinning. As an IOException it is handled as
        // the network failure it is, with the notice's words where a screen shows its message.
        throw if (e is Exception) e else IOException(notice ?: e.message, e)
    }
}

// Only a streamed download gets its Content-Length back: Ktor checks a saved body against it, and
// a cross-origin answer can hide its Content-Encoding, so an unzipped body would not match.
private fun HttpResponseData.withLength(request: HttpRequestData): HttpResponseData {
    val length = headers[LENGTH_HEADER] ?: return this
    if (!request.attributes.contains(StreamedDownload)) return this
    val restored = Headers.build {
        appendAll(headers)
        set(HttpHeaders.ContentLength, length)
    }
    return HttpResponseData(statusCode, requestTime, restored, version, body, callContext)
}

// A browser preflights any Accept over 128 bytes, and many servers (Gutenberg) refuse that
// preflight; server-notice.mjs shortAccept keeps the leading media types that fit.
private fun withShortAccept(data: HttpRequestData): HttpRequestData {
    val accept = data.headers[HttpHeaders.Accept] ?: return data
    val short = jsShortAccept(accept)
    if (short == accept) return data
    val headers = Headers.build {
        appendAll(data.headers)
        if (short.isEmpty()) remove(HttpHeaders.Accept) else set(HttpHeaders.Accept, short)
    }
    return HttpRequestData(data.url, data.method, headers, data.body, data.executionContext, data.attributes)
}

private fun jsShortAccept(accept: String): String = js("globalThis.parrotShortAccept?.(accept) ?? accept")

// The message when the notice was shown, else null.
private fun jsNotice(failure: String, url: String, accept: String, cloud: Boolean, method: String): String? =
    js("globalThis.parrotServerNotice?.(failure, url, accept, cloud, method) ?? null")

// A server book's "file" on web is a staged download in the browser's book store (book-import.mjs,
// the same store a Parrot Cloud download is written to). The answer comes in pieces; each piece
// is put into the wasm memory and copied out in one JavaScript call, as WebBookFiles.kt does.
private fun jsStage(memory: JsAny, path: String, offset: Double, address: Int, size: Int) {
    js("globalThis.parrotBooks.stage(path, offset, new Int8Array(memory.buffer, address, size).slice())")
}

private const val PIECE_BYTES = 1 shl 20

internal actual suspend fun writeChannelToFile(channel: ByteReadChannel, destinationPath: String, tap: DownloadTap?) =
    writeChannelToFileWithProgress(channel, destinationPath, null, { _, _ -> }, tap)

internal actual suspend fun writeChannelToFileWithProgress(
    channel: ByteReadChannel,
    destinationPath: String,
    totalBytes: Long?,
    onProgress: suspend (bytesWritten: Long, totalBytes: Long?) -> Unit,
    tap: DownloadTap?,
) {
    val buffer = ByteArray(PIECE_BYTES)
    tap?.begin()
    var written = 0L
    var ended = false
    while (!ended) {
        var filled = 0
        while (filled < buffer.size) {
            val read = channel.readAvailable(buffer, filled, buffer.size - filled)
            if (read == -1) { ended = true; break }
            filled += read
        }
        if (filled == 0) break
        withScopedMemoryAllocator { allocator ->
            val memory = allocator.allocate(filled)
            for (i in 0 until filled) (memory + i).storeByte(buffer[i])
            jsStage(wasmMemory, destinationPath, written.toDouble(), memory.address.toInt(), filled)
        }
        tap?.write(buffer, filled)
        written += filled
        // A hidden Content-Encoding makes the total the zipped size; past it, the total is unknown.
        onProgress(written, totalBytes?.takeIf { it >= written })
    }
}
