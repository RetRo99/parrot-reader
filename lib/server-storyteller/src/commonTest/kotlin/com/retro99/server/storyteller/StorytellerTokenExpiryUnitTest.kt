package com.retro99.server.storyteller

import com.github.michaelbull.result.get
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * QA-BUG-1216. Storyteller's token route (applications/web/src/auth/auth.ts, createUserToken)
 * returns `expires_in: session.expires.valueOf() * 1000 - Date.now()`: a MILLISECOND count (and
 * in practice about 1000 times too long). Parrot adds it to its millisecond clock unchanged.
 * A session lasting 30 days (2,592,000,000 ms) must not count as expired at sign-in.
 */
class StorytellerTokenExpiryUnitTest {
    private object NoAnalytics : Analytics {
        @Deprecated("test", level = DeprecationLevel.HIDDEN)
        override fun logException(throwable: Throwable, message: String?) = Unit
        override fun logEvent(event: AnalyticsEvent) = Unit
        override fun setUserId(userId: String?) = Unit
    }

    private suspend fun loginWith(expiresIn: Long) = StorytellerAuthenticator(
        HttpClient(MockEngine {
            respond(
                """{"access_token":"t","expires_in":$expiresIn,"token_type":"bearer"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } },
        NoAnalytics,
    ).login("http://storyteller.test", "u", "p").get()!!

    // What the server really sends is about 1000 times the session length: no clock expiry can be trusted past a year.
    @Test
    fun anExpiresInOverAYearIsNotTrustedAsAnExpiry() = runTest {
        assertNull(loginWith(expiresIn = 2_592_000_000_000L).expiresAt)
    }

    @Test
    fun anExpiresInUnderAYearStillSetsTheExpiry() = runTest {
        assertTrue(loginWith(expiresIn = 3_600_000L).expiresAt != null)
    }

    @Test
    fun expiresInIsReadAsMillisecondsSoAFreshTokenIsNotExpired() = runTest {
        val client = HttpClient(MockEngine {
            respond(
                """{"access_token":"t","expires_in":2592000000,"token_type":"bearer"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        val before = Clock.System.now().toEpochMilliseconds()
        val credentials = StorytellerAuthenticator(client, NoAnalytics).login("http://storyteller.test", "u", "p").get()!!
        assertTrue(credentials.expiresAt!! >= before + 2_592_000_000L - 1_000L, "expiresAt ${credentials.expiresAt}")
    }
}
