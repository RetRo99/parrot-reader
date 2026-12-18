package com.retro99.server.audiobookshelf

import com.retro99.server.api.ServerNetworkClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Callers that ask for the same [key] while one request is running share it: the server is asked once and each
 * caller gets that answer (several screens collect the same server's books at once after sign-in). A request that
 * has finished is not kept, so the next call asks again; the shared request does not stop when one caller leaves.
 */
internal class InFlightRequests {
    private val lock = Mutex()
    private val running = HashMap<String, Deferred<*>>()

    @Suppress("UNCHECKED_CAST")
    suspend fun <T> share(key: String, request: suspend () -> T): T {
        val scope = CoroutineScope(currentCoroutineContext().minusKey(Job) + SupervisorJob())
        val shared = lock.withLock {
            // A finished one still waiting to be removed is not joined: ask again.
            running[key]?.takeIf { !it.isCompleted } ?: run {
                lateinit var self: Deferred<T>
                self = scope.async {
                    try {
                        request()
                    } finally {
                        lock.withLock { if (running[key] === self) running.remove(key) }
                    }
                }
                running[key] = self
                self
            }
        }
        return shared.await() as T
    }
}

/**
 * The key for a [label]led request of this client: the server, the address and the headers a request would carry
 * (token and custom headers), so another sign-in, token or header set never gets this one's answer.
 */
internal suspend fun ServerNetworkClient.shareKey(label: String): String {
    val request = downloadRequest("/api/libraries")
    // The whole header text, sorted: kept in memory only while the request runs, never logged.
    val headers = request?.headers?.entries?.sortedBy { it.key }?.joinToString("\n") { "${it.key}=${it.value}" }
    return "$serverId|${request?.url ?: baseUrl}|$headers|$label"
}

/** Shared by the books and the series of every Audiobookshelf server; keys come from [shareKey]. */
internal val audiobookshelfRequests = InFlightRequests()
