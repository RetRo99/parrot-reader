package com.retro99.opds.implementation.transport

import com.retro99.base.network.parseRetryAfterMillis
import com.retro99.base.network.classifyNetworkFailure
import com.retro99.base.server.isLocalNetworkHost
import com.retro99.opds.api.*
import com.retro99.opds.api.model.OpdsBudgets
import com.retro99.opds.implementation.url.Rfc3986ReferenceResolver
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.*
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import kotlin.io.encoding.Base64
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import retro99.network.api.SuppressBrowserReachabilityNotice
import retro99.network.api.SuppressBrowserReachabilityNoticeAttribute
import kotlin.time.Clock

/**
 * What the person set for a catalogue's server, resolved for one request address: [url] moved to the
 * local address while that one answers ([movedToLocal]), and the custom [headers] of the address's server.
 * [localFailed] says the local address did not answer, so the next request is asked again.
 */
class OpdsRouted(
    val url: String,
    val headers: List<Pair<String, String>> = emptyList(),
    val movedToLocal: Boolean = false,
    /** What the main address gets when the move to the local one is undone ([headers] are empty for the local one). */
    val mainHeaders: List<Pair<String, String>> = headers,
    val localFailed: () -> Unit = {},
)

/** One isolated client per source, owning its engine. No auth/cookie/logging plugins or shared default headers. */
class KtorOpdsTransport(
    private val engine: HttpClientEngine,
    private val catalogueRoot: String,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val log: (String) -> Unit = {},
    /** The catalogue's local address, when it has one: trusted only for a request the routing moved there ([OpdsRouted.movedToLocal]). */
    localRoot: String? = null,
    private val routing: suspend (url: String) -> OpdsRouted = { OpdsRouted(it) },
) : OpdsTransport {
    private val resolver = Rfc3986ReferenceResolver()
    private val mainOrigin = origin(Url(catalogueRoot))
    private val localOrigin = localRoot?.let { origin(Url(it)) }
    // The local address is the catalogue's own only while the local-address rules (Wi-Fi or Ethernet, a LAN host) send the request there.
    private fun trusted(url: Url, moved: Boolean) = origin(url) == mainOrigin || moved && origin(url) == localOrigin
    private val catalogueIsLocal = isLocalNetworkHost(Url(catalogueRoot).host)
    private val client = HttpClient(engine) {
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) { requestTimeoutMillis = 30_000; connectTimeoutMillis = 15_000; socketTimeoutMillis = 30_000 }
    }
    override fun close() { client.close(); engine.close() }

    override suspend fun fetch(request: OpdsRequest): OpdsFetchResult =
        run(request, streaming = false, wrap = { it }) { response, status, current, privateNetwork, failure ->
            if (response.headers[HttpHeaders.ContentLength]?.toLongOrNull()?.let { it > request.maxResponseBytes } == true) {
                failure(OpdsTransportError.Code.RESPONSE_TOO_LARGE, status)
            } else {
                val channel = response.bodyAsChannel()
                val chunks = mutableListOf<ByteArray>()
                val buffer = ByteArray(8192)
                var count = 0
                var exceeded = false
                try { while (true) {
                    // One-byte overflow probe at the boundary; never retain excess bytes.
                    val read = channel.readAvailable(buffer, 0, minOf(buffer.size.toLong(), request.maxResponseBytes - count + 1).toInt())
                    if (read < 0) { channel.closedCause?.let { throw it }; break } // a body that failed mid-way can read as a plain end
                    if (read == 0) continue
                    if (count.toLong() + read > request.maxResponseBytes) { exceeded = true; channel.cancel(null); break }
                    chunks += buffer.copyOf(read)
                    count += read
                } } finally { channel.cancel(null) }
                if (exceeded) failure(OpdsTransportError.Code.RESPONSE_TOO_LARGE, status) else {
                    val body = ByteArray(count)
                    var offset = 0
                    chunks.forEach { it.copyInto(body, offset); offset += it.size }
                    OpdsFetchResult.Response(status, response.headers.entries().associate { it.key.lowercase() to it.value }, body, current, crossOriginPrivateNetwork = privateNetwork)
                }
            }
        }

    /**
     * Streams the body to [sink] in chunks; the file is never held in memory. Redirects, origin
     * checks and credentials follow exactly the rules of [fetch].
     */
    override suspend fun download(request: OpdsRequest, sink: OpdsDownloadSink, maxBytes: Long): OpdsDownloadResult =
        run<OpdsDownloadResult>(request, streaming = true, wrap = { OpdsDownloadResult.Failure(it.error, it.crossOriginPrivateNetwork) }) { response, status, current, privateNetwork, failure ->
            fun failed(code: OpdsTransportError.Code): OpdsDownloadResult = failure(code, status).let { OpdsDownloadResult.Failure(it.error, it.crossOriginPrivateNetwork) }
            val declared = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()?.takeIf { it >= 0 }
            if (declared != null && declared > maxBytes) {
                val tooLarge = failure(OpdsTransportError.Code.RESPONSE_TOO_LARGE, status)
                return@run OpdsDownloadResult.Failure(tooLarge.error.copy(declaredLength = declared), tooLarge.crossOriginPrivateNetwork)
            }
            // A failing sink (disk full, file gone) is the caller's error, not a network one.
            var sinkFailure: Throwable? = null
            suspend fun toSink(block: suspend () -> Unit): Boolean = try { block(); true }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { sinkFailure = error; false }
            if (!toSink { sink.start(declared) }) return@run OpdsDownloadResult.SinkFailure(sinkFailure!!)
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
            var count = 0L
            var exceeded = false
            var overrun = false
            try { while (true) {
                val read = channel.readAvailable(buffer, 0, buffer.size)
                if (read < 0) { channel.closedCause?.let { throw it }; break } // a body that failed mid-way can read as a plain end
                if (read == 0) continue
                if (count + read > maxBytes) { exceeded = true; break }
                // More than was declared is not the file that was offered: stop, write none of it.
                if (declared != null && count + read > declared) { overrun = true; break }
                if (!toSink { sink.write(buffer, read) }) break
                count += read
            } } finally { channel.cancel(null) }
            sinkFailure?.let { return@run OpdsDownloadResult.SinkFailure(it) }
            if (exceeded) return@run failed(OpdsTransportError.Code.RESPONSE_TOO_LARGE)
            if (overrun || declared != null && count != declared) return@run failed(OpdsTransportError.Code.LENGTH_MISMATCH)
            OpdsDownloadResult.Complete(status, count, declared, current, response.headers[HttpHeaders.ContentType], privateNetwork)
        }

    private suspend fun <R> run(
        request: OpdsRequest,
        streaming: Boolean,
        wrap: (OpdsFetchResult.Failure) -> R,
        body: suspend (response: HttpResponse, status: Int, current: String, privateNetwork: Boolean, failure: (OpdsTransportError.Code, Int?) -> OpdsFetchResult.Failure) -> R,
    ): R {
        val rootContext = request.isCatalogueRoot ?: (request.url == catalogueRoot)
        var privateNetwork = false
        fun failure(code: OpdsTransportError.Code, status: Int? = null, retry: Long? = null, blocked: Boolean = false) =
            OpdsFetchResult.Failure(OpdsTransportError(code, status, retryAfterMillis = retry, isCatalogueRoot = rootContext, blockedByBrowser = blocked), privateNetwork)
        var current = request.url
        var redirects = 0
        var leftOrigin = false
        var verb = request.method
        var requestBody = request.body
        var skipLocal = false
        var mainHeaders: List<Pair<String, String>> = emptyList()
        val visited = mutableSetOf<String>()
        try {
            while (true) {
                // `current` stays the address as the catalogue names it; `wire` is where the request goes.
                var routed = if (skipLocal) OpdsRouted(current, mainHeaders) else routing(current)
                if (routed.movedToLocal) mainHeaders = routed.mainHeaders
                // A password is never sent over plain http, even to a local address the person typed.
                if (routed.movedToLocal && request.credentials is OpdsCredentials.Basic && routed.url.startsWith("http:", true)) routed = OpdsRouted(current, routed.mainHeaders)
                val wire = routed.url
                val moved = routed.movedToLocal
                // Password-over-HTTP is more specific than the anonymous cleartext policy.
                val invalid = validate(wire, request.allowCleartext || moved || redirects == 0 && request.credentials is OpdsCredentials.Basic)
                if (invalid != null) return wrap(failure(invalid))
                val url = Url(wire)
                val trusted = trusted(url, moved)
                if (!trusted) leftOrigin = true
                current = (if (moved) Url(current) else url).toString().substringBefore('#')
                val localHttpPassword = request.passwordOverLocalHttp && url.protocol.name == "http" && isLocalNetworkHost(url.host)
                if (request.credentials is OpdsCredentials.Basic && url.protocol.name == "http" && redirects == 0 && !localHttpPassword) return wrap(failure(OpdsTransportError.Code.PASSWORD_OVER_HTTP))
                if (!visited.add(current)) return wrap(failure(OpdsTransportError.Code.REDIRECT_LOOP))
                if (!trusted && isLocalNetworkHost(url.host)) {
                    if (request.refuseLocalNetworkFromPublic && !catalogueIsLocal) return wrap(failure(OpdsTransportError.Code.LOCAL_NETWORK_NOT_ALLOWED))
                    privateNetwork = true
                }
                log("opds.request")
                val suppressNotice = currentCoroutineContext()[SuppressBrowserReachabilityNotice] != null
                val step: Step<R> = try { client.prepareRequest(wire) {
                    if (suppressNotice) attributes.put(SuppressBrowserReachabilityNoticeAttribute, Unit)
                    method = HttpMethod.parse(verb)
                    requestBody?.let { setBody(io.ktor.http.content.TextContent(it, ContentType.parse("application/xml; charset=utf-8"))) }
                    // A whole-request deadline would cut off a large file; the socket timeout still applies.
                    if (streaming) timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
                    headers.append(HttpHeaders.Accept, request.acceptMediaTypes.joinToString(", "))
                    if (!leftOrigin && trusted && (url.protocol.name == "https" || localHttpPassword) && request.credentials is OpdsCredentials.Basic) {
                        val credential = request.credentials as OpdsCredentials.Basic
                        headers.append(HttpHeaders.Authorization, "Basic ${Base64.Default.encode("${credential.username}:${credential.password}".encodeToByteArray())}")
                    }
                    // The person's headers go only to the catalogue's own addresses, never to wherever a link or redirect leads.
                    if (!leftOrigin && trusted) {
                        request.extraHeaders.forEach { (name, value) -> headers[name] = value }
                        routed.headers.forEach { (name, value) -> headers[name] = value }
                    }
                    if (redirects == 0) request.cacheValidators.orEmpty().forEach { (name, value) ->
                        if (name.equals(HttpHeaders.IfNoneMatch, true) || name.equals(HttpHeaders.IfModifiedSince, true)) headers.append(name, value)
                    }
                }.execute { response ->
                    val status = response.status.value
                    if (status in REDIRECT_STATUSES) {
                        val location = response.headers[HttpHeaders.Location]
                        if (location == null) Step.Done(wrap(failure(OpdsTransportError.Code.REDIRECT_MISSING_LOCATION, status))) else Step.Redirect(location, status)
                    } else if (status >= 400) {
                        val code = when (status) {
                            401 -> if (hasBasic(response.headers.getAll(HttpHeaders.WWWAuthenticate).orEmpty())) OpdsTransportError.Code.SIGN_IN_NEEDED else OpdsTransportError.Code.SIGN_IN_METHOD_UNSUPPORTED
                            403 -> OpdsTransportError.Code.FORBIDDEN
                            404 -> OpdsTransportError.Code.NOT_FOUND
                            429 -> OpdsTransportError.Code.RATE_LIMITED
                            503 -> OpdsTransportError.Code.SERVICE_UNAVAILABLE
                            in 400..499 -> OpdsTransportError.Code.CLIENT_ERROR
                            else -> OpdsTransportError.Code.SERVER_ERROR
                        }
                        Step.Done(wrap(failure(code, status, if (status == 429 || status == 503) retryAfter(response.headers[HttpHeaders.RetryAfter]) else null)))
                    } else {
                        val current = current
                        Step.Done(body(response, status, current, privateNetwork) { code, at -> failure(code, at) })
                    }
                }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    // The local address did not answer after all: ask again next time, and try the main one now.
                    if (!moved) throw error
                    routed.localFailed()
                    skipLocal = true
                    visited.remove(current)
                    continue
                }
                when (step) {
                    is Step.Done -> { log("opds.complete"); return step.result }
                    is Step.Redirect -> {
                        if (redirects >= OpdsBudgets.MAX_REDIRECTS) return wrap(failure(OpdsTransportError.Code.REDIRECT_LIMIT))
                        val target = resolver.resolve(current, step.location)
                        if (url.protocol.name == "https" && target.startsWith("http:", true)) return wrap(failure(OpdsTransportError.Code.REDIRECT_SCHEME_DOWNGRADE))
                        // A 303 means "now GET it": the listing's own method and body do not go along.
                        if (step.status == 303) { verb = "GET"; requestBody = null }
                        current = target
                        redirects++
                        log("opds.redirect")
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log("opds.failure")
            val code = networkError(error)
            val blocked = code == OpdsTransportError.Code.UNREACHABLE && isBlockedByBrowser(failureChainText(error), browserFactsFor(current))
            return wrap(failure(code, blocked = blocked))
        }
    }

    private fun validate(value: String, allowHttp: Boolean): OpdsTransportError.Code? {
        val scheme = value.substringBefore(':', "").lowercase()
        if (scheme.isEmpty()) return OpdsTransportError.Code.MALFORMED_URL
        if (scheme !in setOf("https", "http")) return OpdsTransportError.Code.UNSUPPORTED_SCHEME
        if (!value.startsWith("$scheme://", true) || value.any { it.isWhitespace() || it.code < 32 }) return OpdsTransportError.Code.MALFORMED_URL
        val authority = value.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        if ('@' in authority) return OpdsTransportError.Code.MALFORMED_URL
        // The URL parser fills in "localhost" for a missing host and reads past an unclosed bracket.
        if (authority.substringBefore(':').isEmpty() || authority.startsWith('[') != (']' in authority)) return OpdsTransportError.Code.MALFORMED_URL
        val url = try { Url(value) } catch (_: Exception) { return OpdsTransportError.Code.MALFORMED_URL }
        if (url.host.isEmpty() || '%' in url.host || url.user != null || url.password != null) return OpdsTransportError.Code.MALFORMED_URL
        if (scheme == "http" && !allowHttp) return OpdsTransportError.Code.CLEARTEXT_NOT_ALLOWED
        return null
    }

    private fun origin(url: Url) = Triple(url.protocol.name.lowercase(), url.host.lowercase(), url.port)

    private fun hasBasic(headers: List<String>): Boolean = headers.any { header ->
        var quoted = false
        var escaped = false
        val outside = buildString { for (c in header) {
            if (quoted) { if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false; append(' ') }
            else if (c == '"') { quoted = true; append(' ') } else append(c)
        } }
        Regex("(?:^|,)\\s*Basic(?:\\s+|$)", RegexOption.IGNORE_CASE).containsMatchIn(outside)
    }

    private fun retryAfter(value: String?): Long? =
        parseRetryAfterMillis(value, nowMillis())

    private fun failureChainText(error: Throwable): String = generateSequence(error) { it.cause }.take(6).joinToString("\n") { it.message.orEmpty() }

    private fun networkError(error: Throwable): OpdsTransportError.Code {
        val failure = classifyNetworkFailure(error)
        return when {
            failure.isTimeout -> OpdsTransportError.Code.TIMEOUT
            failure.errorType == "ssl_error" -> OpdsTransportError.Code.TLS_UNTRUSTED
            else -> OpdsTransportError.Code.UNREACHABLE
        }
    }

    private sealed interface Step<out R> {
        data class Redirect(val location: String, val status: Int) : Step<Nothing>
        data class Done<R>(val result: R) : Step<R>
    }
    private companion object {
        val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
        const val DOWNLOAD_BUFFER_BYTES = 64 * 1024
    }
}
