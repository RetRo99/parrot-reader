package com.retro99.network.implementation

import com.retro99.base.network.classifyNetworkFailure
import com.retro99.server.api.ServerAccess
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.plugin
import io.ktor.http.content.OutgoingContent
import io.ktor.http.URLBuilder
import io.ktor.http.takeFrom
import io.ktor.util.AttributeKey
import kotlin.coroutines.cancellation.CancellationException

class ServerAccessConfig {
    var access: ServerAccess? = null
}

/** Names of the headers this plugin added to a request, so a redirect to another origin can drop them again. */
private val AddedHeaders = AttributeKey<List<String>>("ServerAccessAddedHeaders")

/**
 * Applies [ServerAccess] to every request, redirect hops included: headers of the server whose
 * address the request has (never to another origin; a redirect elsewhere drops them again), and
 * the move from a server's main address to its local one while that one answers (the headers are for the
 * main address only, never the local one). A request that could not connect to the local address is sent once more
 * to the main address, with the headers, when its body can be sent again (a POST too: a connection that was never made
 * delivered nothing); never after a timeout or a dropped connection.
 */
val ServerAccessPlugin = createClientPlugin("ServerAccess", ::ServerAccessConfig) {
    val access = pluginConfig.access ?: return@createClientPlugin
    client.plugin(HttpSend).intercept { request ->
        request.attributes.getOrNull(AddedHeaders)?.forEach { request.headers.remove(it) }
        request.attributes.remove(AddedHeaders)
        val routed = access.forRequest(request.url.buildString())
        if (routed.url != request.url.buildString()) request.url.moveTo(routed.url)
        if (routed.headers.isNotEmpty()) {
            routed.headers.forEach { request.headers[it.name] = it.value }
            request.attributes.put(AddedHeaders, routed.headers.map { it.name })
        }
        val localOf = routed.localOf ?: return@intercept execute(request)
        try {
            execute(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failure = classifyNetworkFailure(e)
            if (!failure.isConnectivity && !failure.isTimeout) throw e
            access.localFailed(localOf)
            // Only when nothing can have reached the local device (it could not be connected to): a timeout or a
            // dropped connection may have been after the server acted, so none of those is sent again, whatever the method.
            if (!isConnectFailure(e) || !request.body.canBeSentAgain()) throw e
            request.url.moveTo(routed.mainUrl)
            routed.mainHeaders.forEach { request.headers[it.name] = it.value }
            request.attributes.put(AddedHeaders, routed.mainHeaders.map { it.name })
            execute(request)
        }
    }
}

/** The connection was never made: refused, no route, no such host, or the connect itself timed out. Not a drop after it was made, not a request or socket timeout. */
internal fun isConnectFailure(e: Throwable): Boolean {
    val chain = generateSequence(e) { it.cause }.take(8).toList()
    if (chain.any { it::class.simpleName == "ConnectTimeoutException" }) return true
    val failure = classifyNetworkFailure(e)
    if (!failure.isConnectivity || failure.errorType == "broken_pipe") return false
    val text = chain.joinToString("\n") { it.message.orEmpty() }.lowercase()
    return DROPPED_PHRASES.none { it in text }
}

// "connection reset" and iPhone's -1005 are a connection lost after it was made.
private val DROPPED_PHRASES = listOf("reset", "connection was lost", "code=-1005", "broken pipe")

private fun Any.canBeSentAgain() = this is OutgoingContent.NoContent || this is OutgoingContent.ByteArrayContent

/** Installs [ServerAccessPlugin] with [access]; a client without it sends nothing extra. */
fun HttpClientConfig<*>.installServerAccess(access: ServerAccess) {
    install(ServerAccessPlugin) { this.access = access }
}

/** takeFrom keeps the builder's own query, so it would be there twice. */
private fun URLBuilder.moveTo(url: String) {
    parameters.clear()
    takeFrom(url)
}
