package com.retro99.network.implementation

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.auth.Auth
import io.ktor.client.plugins.auth.authProvider
import io.ktor.client.plugins.auth.providers.BearerAuthProvider
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.ktor.client.plugins.auth.providers.bearer
import io.ktor.client.plugins.plugin
import io.ktor.client.statement.request
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import org.koin.core.annotation.Single

/** The app's HTTP client ([HttpClientProvider]) with one server's bearer token on every request. */
@Single
class ServerHttpClientFactory(private val provider: HttpClientProvider) {
    /** [onTokenRejected] gets the token of every request the server answered 401. */
    fun create(tokenProvider: suspend () -> String?, onTokenRejected: suspend (String) -> Unit = {}): HttpClient {
        val client = provider.provide {
            install(Auth) {
                bearer {
                    sendWithoutRequest { true }
                    loadTokens { tokenProvider()?.let { BearerTokens(it, "") } }
                }
            }
            HttpResponseValidator {
                validateResponse { response ->
                    if (response.status == HttpStatusCode.Unauthorized) {
                        response.request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")?.let { onTokenRejected(it) }
                    }
                }
            }
        }
        // The Auth plugin keeps what loadTokens returned for the client's life: a renewed or expired token would never be asked for again.
        val bearer = client.authProvider<BearerAuthProvider>()!!
        client.plugin(HttpSend).intercept { request ->
            bearer.clearToken()
            execute(request)
        }
        return client
    }
}
