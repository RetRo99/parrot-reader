package com.retro99.network.implementation

import com.retro99.base.server.isCatalogue
import com.retro99.base.server.ServerAddress
import com.retro99.server.api.PendingServerAccess
import com.retro99.server.api.RequestAccess
import com.retro99.server.api.ServerAccess
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.api.isLanAddress
import com.retro99.server.api.isLanHost
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readRemaining
import kotlinx.io.readString
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.isSuccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.coroutines.coroutineContext

/** [ServerAccess] over the saved servers: see the interface. */
@Single(binds = [ServerAccess::class])
class ServerAccessImpl(
    @Provided private val engine: HttpClientEngineFactory<*>,
    // Lazy: the registry's own wiring reaches HTTP clients, which hold this.
    @Provided private val registry: Lazy<ServerRegistry>,
    @Provided private val network: LocalNetwork,
    /** How long a broken network watch waits before it starts again; a test passes a short one. */
    private val monitorPause: suspend (Long) -> Unit = { delay(it) },
) : ServerAccess {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Its own bare client: probes must not go through the plugin that asks the chooser, and they carry
    // no headers and no credentials (the local address is not trusted with them).
    private val probeClient: HttpClient by lazy {
        HttpClient(engine) {
            followRedirects = false
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = PROBE_TIMEOUT_MS
                requestTimeoutMillis = PROBE_TIMEOUT_MS
                socketTimeoutMillis = PROBE_TIMEOUT_MS
            }
        }
    }

    private val chooser = LocalAddressChooser(probe = { id, local -> probeLocal(id, local) })

    // After the chooser: a watch that breaks at once forgets through it from another thread, before the constructor ends.
    init {
        scope.launch { watchNetwork(network.changes, { chooser.forgetAll() }, monitorPause) }
    }

    /** Every saved server, whatever it has set (one with nothing set still owns its own addresses), and the one being added. */
    private suspend fun all(): List<ServerConfig> {
        val saved = registry.value.observeAllServers().first()
        val element = coroutineContext[PendingServerAccess] ?: return saved
        val pending = element.config
        // The chooser's answers about this server are dropped when the add ends.
        if (element.onFinished == null) element.onFinished = { chooser.forget(pending.id) }
        return listOf(pending) + saved.filterNot { it.type == pending.type && ServerAddress.sameServer(it.baseUrl, pending.baseUrl) }
    }

    override suspend fun forRequest(url: String): RequestAccess {
        val server = bestMatch(all(), url) ?: return RequestAccess(url)
        val local = server.localAddress
        // Only the main address of this server: a request already on the local address carries no headers.
        if (local != null && ServerAddress.sameOrigin(server.baseUrl, url) && usable(local) && chooser.useLocal(server.id, local)) {
            return RequestAccess(rebase(url, server.baseUrl, local), emptyList(), localOf = server.id, mainUrl = url, mainHeaders = server.headers)
        }
        return RequestAccess(url, server.headers)
    }

    /** A LAN address, on a network that may use one. */
    private fun usable(local: String) = isLanAddress(local) && network.allowsLocalAddress()

    override fun localFailed(serverId: String) {
        scope.launch { chooser.failed(serverId) }
    }

    private suspend fun probeLocal(serverId: String, local: String): Boolean {
        val server = all().firstOrNull { it.id == serverId } ?: return false
        if (!resolvesPrivately(local)) return false
        val (path, accept) = when (server.type) {
            ServerType.Audiobookshelf -> "/ping" to null
            ServerType.Storyteller -> "/api/v2/info" to null
            ServerType.Kosync -> "/healthcheck" to KOSYNC_ACCEPT
            else -> "" to null
        }
        val response = probeClient.get(if (path.isEmpty()) local else ServerAddress.serverUrl(local, path)) {
            accept?.let { header(HttpHeaders.Accept, it) }
        }
        // A catalogue behind a sign-in answers 401: it is there.
        if (server.type.isCatalogue) return response.status.isSuccess() || response.status.value == 401
        if (!response.status.isSuccess()) return false
        return sameAnswerAsMain(server, path, accept, response.probeBody())
    }

    /**
     * On a foreign Wi-Fi any private host that answers the probe path would pass (QA-BUG-0370): the main address is
     * asked the same, and the local one counts only when its answer is the same. Only a main address that cannot be
     * connected to at all cannot be compared (the main address would not work either): the local one then stands on
     * its own answer. Any answer from the main address that is not a success is no reason to trust the local one.
     */
    private suspend fun sameAnswerAsMain(server: ServerConfig, path: String, accept: String?, localBody: String): Boolean {
        val main = try {
            val response = probeClient.get(ServerAddress.serverUrl(server.baseUrl, path)) {
                accept?.let { header(HttpHeaders.Accept, it) }
                server.headers.forEach { header(it.name, it.value) }
            }
            if (!response.status.isSuccess()) return false
            response.probeBody()
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            return isConnectFailure(e)
        }
        return main.trim() == localBody.trim()
    }

    /**
     * An address given as a name (`nas.local`, `evil.com.lan`) is a LAN address only if it resolves, and every address
     * it resolves to is a private one; asked before the name is first used. An IP address was already checked.
     */
    private suspend fun resolvesPrivately(local: String): Boolean {
        val host = try { Url(local).host } catch (_: Exception) { return false }
        if (':' in host || host.all { it in '0'..'9' || it == '.' }) return true
        val addresses = try {
            // A resolver that never answers must not hold every request to this server (the slot waits on the probe).
            kotlinx.coroutines.withTimeoutOrNull(PROBE_TIMEOUT_MS) { network.resolve(host) } ?: return false
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        return addresses.isNotEmpty() && addresses.all { isLanHost(it.substringBefore('%')) }
    }

    companion object {
        const val PROBE_TIMEOUT_MS = 1_500L
        private const val KOSYNC_ACCEPT = "application/vnd.koreader.v1+json"
    }
}

/**
 * The server (of [servers]: every saved one, not only those with settings) that owns [url]: same scheme, host and
 * port as its main address, and [url]'s path under its base path (the longest base wins). Several on one origin
 * (https://host/abs and https://host/opds) and an address under none of them: none owns it, so no server's headers
 * go to another's. A server that is the only one of any kind on the origin owns the rest of it (a catalogue's
 * download links).
 */
internal fun bestMatch(servers: List<ServerConfig>, url: String): ServerConfig? {
    val sameOrigin = servers.filter { ServerAddress.sameOrigin(it.baseUrl, url) }
    val raw = runCatching { Url(url).encodedPath }.getOrNull() ?: return sameOrigin.singleOrNull()
    // An encoded slash or backslash could be read as a separator by the server: ambiguous between servers.
    if (sameOrigin.size > 1 && Regex("%2f|%5c|\\\\", RegexOption.IGNORE_CASE).containsMatchIn(raw)) return null
    val path = withoutDotSegments(raw.replace(Regex("%2e", RegexOption.IGNORE_CASE), ".")).trimEnd('/')
    fun basePath(s: ServerConfig) = runCatching { Url(s.baseUrl).encodedPath.trimEnd('/') }.getOrDefault("")
    return sameOrigin.filter { s -> basePath(s).let { path == it || path.startsWith("$it/") } }
        .maxByOrNull { basePath(it).length } ?: sameOrigin.singleOrNull()
}

/** [path] with "." and ".." segments resolved the way HTTP engines resolve them before sending (RFC 3986 5.2.4). */
internal fun withoutDotSegments(path: String): String {
    val out = ArrayList<String>()
    for (segment in path.split('/')) when (segment) {
        "." -> Unit
        ".." -> if (out.size > 1) out.removeAt(out.lastIndex)
        else -> out += segment
    }
    return out.joinToString("/")
}

/** [url] on [from]'s address, moved to the same place on [to]'s: the part after [from]'s path is kept. */
internal fun rebase(url: String, from: String, to: String): String {
    val rest = if (url.startsWith(from, ignoreCase = true)) {
        url.substring(from.length)
    } else {
        // Same origin, outside the base path: only the origin changes.
        val afterScheme = url.indexOf("://") + 3
        val pathStart = url.indexOfAny(charArrayOf('/', '?', '#'), afterScheme).takeIf { it >= 0 } ?: url.length
        url.substring(pathStart)
    }
    return to.trimEnd('/') + rest
}

private const val MONITOR_RESTART_MS = 500L
private const val MONITOR_RESTART_MAX_MS = 30_000L
/** A watch that ran this long before breaking was healthy: its restart starts at the short pause again. */
internal const val MONITOR_STABLE_MS = 60_000L

/**
 * Forgets what was asked about local addresses on every change of [changes]. Watching is best effort: when it breaks,
 * what was asked meanwhile is forgotten and it starts again after a pause that doubles up to a limit; one that emits
 * and then throws at once keeps growing it, only a watch that held for [MONITOR_STABLE_MS] resets it (QA-BUG-0369).
 */
internal suspend fun watchNetwork(
    changes: kotlinx.coroutines.flow.Flow<Unit>,
    forget: suspend () -> Unit,
    pauseFor: suspend (Long) -> Unit = { delay(it) },
    now: () -> Long = ::monotonicMillis,
) {
    var pause = MONITOR_RESTART_MS
    while (true) {
        val startedAt = now()
        try {
            changes.collect { forget() }
            return
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        forget()
        if (now() - startedAt >= MONITOR_STABLE_MS) pause = MONITOR_RESTART_MS
        pauseFor(pause)
        pause = minOf(pause * 2, MONITOR_RESTART_MAX_MS)
    }
}

private val monotonicStart = kotlin.time.TimeSource.Monotonic.markNow()
private fun monotonicMillis() = monotonicStart.elapsedNow().inWholeMilliseconds

/** What a probe reads of an answer: the first [PROBE_BODY_MAX] bytes, so a host streaming a large body costs nothing. */
internal const val PROBE_BODY_MAX = 64L * 1024

private suspend fun HttpResponse.probeBody(): String = bodyAsChannel().readRemaining(PROBE_BODY_MAX).readString()
