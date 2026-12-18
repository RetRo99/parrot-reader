package com.retro99.parrot.initializer

import com.retro99.base.server.isCatalogue
import com.retro99.base.server.ServerAddress
import coil3.ComponentRegistry
import coil3.ImageLoader
import com.retro99.database.api.overrides.BookOverridesDatabase
import coil3.SingletonImageLoader
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.retro99.base.AppInitializer
import com.retro99.network.implementation.installServerAccess
import com.retro99.server.api.CatalogueImageModel
import com.retro99.server.api.ServerAccess
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerTokenProvider
import com.retro99.server.api.ServerType
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.request.bearerAuth
import io.ktor.http.Url
import org.koin.core.annotation.Single

private const val CONNECT_TIMEOUT_MS = 30_000L
private const val REQUEST_TIMEOUT_MS = 5 * 60 * 1000L
private const val SOCKET_TIMEOUT_MS = 5 * 60 * 1000L

private class CoilAuthConfig {
    var resolveTokenForUrl: (suspend (Url) -> String?)? = null
}

private val ServerAuthPlugin = createClientPlugin("ServerAuthPlugin", ::CoilAuthConfig) {
    val resolver = pluginConfig.resolveTokenForUrl
    onRequest { request, _ ->
        resolver?.invoke(request.url.build())?.let { token ->
            request.bearerAuth(token)
        }
    }
}

@Single(binds = [AppInitializer::class])
class CoilInitializer(
    private val httpClient: HttpClient,
    private val serverRegistry: ServerRegistry,
    private val serverTokenProvider: ServerTokenProvider,
    internal val catalogueImages: CatalogueImageSource,
    internal val coverOverrides: BookOverridesDatabase,
    private val serverAccess: ServerAccess,
) : AppInitializer {

    override fun initialize() {
        val imageClient = newImageClient()

        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context)
                .components { addComponents(this, imageClient) }
                .build()
        }
    }

    /** Every image source the app loads from; the web adds its own in front of these. */
    fun addComponents(registry: ComponentRegistry.Builder, imageClient: HttpClient = newImageClient()) {
        registry.add(KtorNetworkFetcherFactory(imageClient))
        // Catalogue pictures: their own model type, their own path (plan §10.7).
        registry.add(CatalogueImageKeyer(catalogueImages))
        registry.add(CatalogueImageFetcher.Factory(catalogueImages))
        registry.add(CoverOverrideFetcher.Factory(coverOverrides))
    }

    /**
     * The client behind every address-only image request: library server covers, with their sign-in.
     * Its own client on the app's engine, not the app client's config: that one's JSON
     * ContentNegotiation would make every cover request ask for application/json.
     */
    internal fun newImageClient(): HttpClient = HttpClient(httpClient.engine) {
        install(HttpTimeout) {
            connectTimeoutMillis = CONNECT_TIMEOUT_MS
            requestTimeoutMillis = REQUEST_TIMEOUT_MS
            socketTimeoutMillis = SOCKET_TIMEOUT_MS
        }
        install(ServerAuthPlugin) {
            resolveTokenForUrl = ::resolveTokenForUrl
        }
        // Custom headers and the local address of the server a cover comes from.
        installServerAccess(serverAccess)
    }

    /**
     * The bearer token of the library server on exactly this scheme, host and port, if any. When
     * several share the origin (https://host/abs and https://host/st), the one whose base path
     * holds the URL's path wins, the longest such path first; with none, the first of them.
     * Catalogues are not candidates: their pictures are [CatalogueImageModel] requests and never
     * come through this client, so one sharing a library server's address changes nothing here.
     */
    internal suspend fun resolveTokenForUrl(url: Url): String? {
        val sameOrigin = serverRegistry.getAllServers().filter { server ->
            !server.type.isCatalogue && ServerAddress.sameOrigin(server.baseUrl, url.toString())
        }
        val path = url.encodedPath.trimEnd('/')
        fun basePath(baseUrl: String) = runCatching { Url(baseUrl).encodedPath.trimEnd('/') }.getOrNull()
        val matchingServer = sameOrigin
            .mapNotNull { server -> basePath(server.baseUrl)?.let { server to it } }
            .filter { (_, base) -> path == base || path.startsWith("$base/") }
            .maxByOrNull { (_, base) -> base.length }?.first
            ?: sameOrigin.firstOrNull()
            ?: return null
        return serverTokenProvider.getToken(matchingServer.id)
    }
}
