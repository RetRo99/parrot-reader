package com.retro99.server.kosync

import com.retro99.network.implementation.installServerAccess
import com.retro99.server.api.ServerAccess
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.plugins.HttpTimeout
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Makes the [KosyncApi] for one server address. */
fun interface KosyncApiProvider {
    fun create(baseUrl: String): KosyncApi
}

/**
 * How long one kosync request may take. A home NAS used away from home is a black hole: with 30 s a close held every sync run
 * for that long, per place. Not injected (a default the Koin compiler leaves alone, a constant).
 */
data class KosyncTimeouts(val connectMillis: Long, val requestMillis: Long) {
    companion object {
        val Default = KosyncTimeouts(connectMillis = 5_000L, requestMillis = 10_000L)

        /**
         * In a browser the first request to a new server waits, inside that request, for the person to answer Parrot
         * Connector's "Let Parrot reach this server?" window (connector.mjs); 10 s ended a sign in while it was open (R8).
         */
        val Browser = KosyncTimeouts(connectMillis = 5_000L, requestMillis = 45_000L)
    }
}

/** [KosyncTimeouts.Default] in the apps, [KosyncTimeouts.Browser] on the web. */
internal expect val kosyncPlatformTimeouts: KosyncTimeouts

/**
 * The app's engine (OkHttp, Darwin, or the browser's fetch/Connector) without ContentNegotiation,
 * which would add its own `Accept` value to the one kosync wants.
 */
@Single(binds = [KosyncApiProvider::class])
class DefaultKosyncApiProvider(
    @Provided private val engineFactory: HttpClientEngineFactory<*>,
    @Provided private val serverAccess: ServerAccess,
    private val timeouts: KosyncTimeouts = kosyncPlatformTimeouts,
) : KosyncApiProvider {
    private val client: HttpClient by lazy {
        HttpClient(engineFactory) {
            followRedirects = false
            installServerAccess(serverAccess)
            install(HttpTimeout) {
                connectTimeoutMillis = timeouts.connectMillis
                requestTimeoutMillis = timeouts.requestMillis
                socketTimeoutMillis = timeouts.requestMillis
            }
        }
    }

    override fun create(baseUrl: String): KosyncApi = KosyncApi(client, baseUrl)
}
