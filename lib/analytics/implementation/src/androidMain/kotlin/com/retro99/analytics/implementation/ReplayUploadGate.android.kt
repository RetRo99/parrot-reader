package com.retro99.analytics.implementation

import com.posthog.PostHogConfig
import com.posthog.PostHogInterface
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSink
import java.net.ProtocolException
import java.time.OffsetDateTime

/**
 * The last gate before the network for session-replay uploads (QA-BUG-1180 round 6, closes QA-BUG-1210 and the post-opt-out leak
 * of QA-BUG-1211). Everything else drops queued frames; this decides at the moment a replay request is about to leave.
 *
 * posthog-kmp 0.8.0 builds the SDK config itself (PostHog.android.kt platformSetup) and offers no OkHttp client, interceptor or proxy,
 * and PostHogApi builds its client once, in its constructor (PostHogApi.kt:51-57, `config.httpClient ?: ...`). So [install] swaps that
 * private final `client` of the live instance, reached through the public `config.remoteConfigHolder` and its private `api`, for a
 * copy of itself with two more interceptors:
 *  - an application interceptor FIRST (before the gzip one, so the body is still plain JSON): on a replay request (path ends with
 *    `config.snapshotEndpoint`) it answers 200 at once, with no connection, while the gate is shut, and also when the batch carries a
 *    frame recorded before the last opt-in (a flush read it before the switch; QA-BUG-1210). The SDK sees success and deletes the
 *    batch: it never retries.
 *  - a network interceptor LAST, which runs once the connection stands: it wraps the body, and the check runs again right before the
 *    first body byte is written; a request that fails it is aborted with a ProtocolException (OkHttp does not retry that one).
 * Analytics requests (/batch, /flags, ...) are never touched. A request whose body bytes are already being written when the gate
 * shuts is on the wire and cannot be recalled.
 */
internal class ReplayUploadGate(private val clock: () -> Long = System::currentTimeMillis) {
    @Volatile
    private var closed = false

    /** Frames whose event timestamp is before this (epoch ms) never leave: the opt-in set it, and the opt-out dropped them. */
    @Volatile
    private var blockBefore = 0L

    /** Shut at the very start of an opt-out, before PostHog's own. */
    @Synchronized
    fun close() {
        closed = true
        closedAtNanos = System.nanoTime()
    }

    /** An opt-in: replay may leave again, but not what was recorded before this moment. blockBefore first, so a reader of `closed` sees it. */
    @Synchronized
    fun open() {
        if (!closed) return // already open (applyConsent(true) repeats on every "on"): blockBefore stays, queued consented frames keep going
        blockBefore = clock()
        closed = false
    }

    internal fun isClosed() = closed

    /** Observation points for the tests: when the gate last shut (System.nanoTime), and a call at each moment a replay request passes the wire check. */
    @Volatile
    internal var closedAtNanos = 0L

    @Volatile
    internal var onWirePass: () -> Unit = {}

    /** [oldestFrameMs] is the oldest frame time in the request, null when it could not be read: an open gate then lets it go (the Early interceptor warns once). */
    fun blocks(oldestFrameMs: Long?): Boolean {
        if (closed) return true
        return oldestFrameMs != null && oldestFrameMs < blockBefore
    }

    internal val warnedNoTimestamp = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Puts the gate into [posthog]'s HTTP client, once per gate. False (and a warning) if the SDK's private fields cannot be reached. */
    fun install(posthog: PostHogInterface, log: (String) -> Unit = {}, warn: (String) -> Unit = log): Boolean = try {
        val config = posthog.getConfig<PostHogConfig>() ?: error("the SDK has no config")
        val holder = config.remoteConfigHolder ?: error("the SDK has no remote config holder")
        val api = field(holder, "api").get(holder)!!
        val clientField = field(api, "client")
        synchronized(api) {
            val client = clientField.get(api) as OkHttpClient
            if (client.interceptors.none { it is Early && it.gate === this }) {
                val optedOut = { posthog.isOptOut() } // also true while the SDK is closed
                val builder = client.newBuilder()
                builder.interceptors().add(0, Early(this, config.snapshotEndpoint, optedOut, log))
                builder.addNetworkInterceptor(Wire(this, optedOut, log))
                clientField.set(api, builder.build())
            }
        }
        log("replay upload gate: installed in ${posthog.javaClass.name}@${Integer.toHexString(System.identityHashCode(posthog))}")
        true
    } catch (e: Throwable) {
        runCatching { warn("replay upload gate: could not be installed ($e), replay uploads are only held back by the queue drop") }
        false
    }

    private fun field(target: Any, name: String) = target.javaClass.getDeclaredField(name).apply { isAccessible = true }

    /** The oldest frame time a replay request carries, carried on the request to the network interceptor. */
    private class Oldest(val ms: Long?)

    private class Early(val gate: ReplayUploadGate, val path: String, val optedOut: () -> Boolean, val log: (String) -> Unit) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val body = request.body
            if (body == null || !request.url.encodedPath.endsWith(path)) return chain.proceed(request)
            if (gate.isClosed() || optedOut()) return answered(request, "usage sharing is off")
            val bytes = Buffer().also { body.writeTo(it) }.readByteString()
            val oldest = oldestFrameMs(bytes.utf8())
            if (oldest == null && gate.warnedNoTimestamp.compareAndSet(false, true)) {
                runCatching { log("replay upload gate: WARNING a replay request has no readable event timestamp, sent unchecked (once per process)") }
            }
            if (optedOut() || gate.blocks(oldest)) return answered(request, "frames from before the opt-out")
            val plain = object : RequestBody() {
                override fun contentType(): MediaType? = body.contentType()
                override fun contentLength() = bytes.size.toLong()
                override fun writeTo(sink: BufferedSink) {
                    sink.write(bytes)
                }
            }
            return chain.proceed(request.newBuilder().method(request.method, plain).tag(Oldest::class.java, Oldest(oldest)).build())
        }

        private fun answered(request: okhttp3.Request, why: String): Response {
            runCatching { log("replay upload gate: a replay request was answered locally and not sent ($why)") }
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body("".toResponseBody()).build()
        }
    }

    private class Wire(val gate: ReplayUploadGate, val optedOut: () -> Boolean, val log: (String) -> Unit) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val oldest = request.tag(Oldest::class.java) ?: return chain.proceed(request)
            val body = request.body ?: return chain.proceed(request)
            val checked = object : RequestBody() {
                override fun contentType(): MediaType? = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun writeTo(sink: BufferedSink) {
                    if (optedOut() || gate.blocks(oldest.ms)) {
                        runCatching { log("replay upload gate: a replay request was aborted at the wire, before its first body byte") }
                        throw ProtocolException("replay upload aborted: usage sharing is off") // not retried by OkHttp
                    }
                    gate.onWirePass()
                    body.writeTo(sink)
                }
            }
            return chain.proceed(request.newBuilder().method(request.method, checked).build())
        }
    }
}

/**
 * The oldest event-level timestamp (ISO 8601 string on each event of the body: a bare array, or under `batch`), not rrweb's numeric ones
 * nor any string nested in an event's payload; null if none reads. A depth scan, not a JSON parse: it runs on every replay request in
 * front of the wire check, and the opt-out race leaves microseconds (a full parse cut the stress test's wire checks from 62 to 5).
 */
internal fun oldestFrameMs(json: String): Long? {
    val eventDepth = if (json.trimStart().startsWith("[")) 2 else 3
    var depth = 0
    var oldest: Long? = null
    var i = 0
    while (i < json.length) {
        when (json[i]) {
            '{', '[' -> depth++
            '}', ']' -> depth--
            '"' -> {
                var j = i + 1
                while (j < json.length && json[j] != '"') j += if (json[j] == '\\') 2 else 1
                if (depth == eventDepth && json.startsWith(":\"", j + 1) && json.substring(i + 1, j) == "timestamp") {
                    val end = json.indexOf('"', j + 3)
                    if (end > 0) {
                        val ms = runCatching { OffsetDateTime.parse(json.substring(j + 3, end)).toInstant().toEpochMilli() }.getOrNull()
                        if (ms != null && (oldest == null || ms < oldest)) oldest = ms
                    }
                }
                i = j
            }
        }
        i++
    }
    return oldest
}
