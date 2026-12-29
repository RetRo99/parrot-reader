package com.retro99.network.implementation

import com.retro99.analytics.api.NetworkAnalyticsEvent
import com.retro99.analytics.testing.RecordingAnalytics
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.util.reflect.typeInfo
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class NetworkFailureThrottleTest {
    private var now = 0L
    private val throttle = NetworkFailureThrottle(windowMs = 60_000) { now }

    @Test
    fun theFirstFailureOfAKindGoesOutWithNothingSuppressed() {
        assertEquals(0, throttle.admit("books.example|connection_failed"))
    }

    @Test
    fun theRestOfTheMinuteIsCountedNotSent() {
        throttle.admit("a")
        now = 59_999
        repeat(30) { assertNull(throttle.admit("a")) }
    }

    @Test
    fun theNextMinuteTellsHowManyWereHeldBack() {
        throttle.admit("a")
        repeat(30) { throttle.admit("a") }
        now = 60_000
        assertEquals(30, throttle.admit("a"))
        assertNull(throttle.admit("a"))
        now = 120_000
        assertEquals(1, throttle.admit("a"))
        now = 180_000
        assertEquals(0, throttle.admit("a"))
    }

    @Test
    fun otherKindsAndOtherServersHaveTheirOwnMinute() {
        throttle.admit("a.example|connection_failed")
        assertEquals(0, throttle.admit("a.example|socket_timeout"))
        assertEquals(0, throttle.admit("b.example|connection_failed"))
    }

    @Test
    fun onlyTheNewest64KindsAreRemembered() {
        repeat(70) { throttle.admit("server$it|connection_failed") }
        // The oldest were dropped to keep the table small, so they count as new again.
        assertEquals(0, throttle.admit("server0|connection_failed"))
        // The newest are still held back.
        assertNull(throttle.admit("server69|connection_failed"))
    }

    @Test
    fun anOfflineClientSendsOneEventForThirtyFailedRequests() = runTest {
        val analytics = RecordingAnalytics()
        val offline = HttpClient(MockEngine { throw RuntimeException("Unable to resolve host books.example") })
        val client = KtorNetworkClient(offline, { "https://books.example" }, analytics, NetworkFailureThrottle { now })

        repeat(30) { client.getWithTypeInfo<String>("/api/v2/books", typeInfo<String>()) }

        val sent = analytics.events.filterIsInstance<NetworkAnalyticsEvent.NetworkRequestFailed>()
        assertEquals(1, sent.size)
        assertEquals("dns_resolution_failed", sent.single().errorType)
        assertNull(sent.single().parameters["suppressed_count"])

        now = 61.seconds.inWholeMilliseconds
        client.getWithTypeInfo<String>("/api/v2/books", typeInfo<String>())
        val next = analytics.events.filterIsInstance<NetworkAnalyticsEvent.NetworkRequestFailed>().last()
        assertEquals(29L, next.parameters["suppressed_count"])
    }

    @Test
    fun serverErrorAnswersAreThrottledLikeConnectionFailures() = runTest {
        val analytics = RecordingAnalytics()
        val online = HttpClient(MockEngine { respond("boom", HttpStatusCode.InternalServerError) })
        val client = KtorNetworkClient(online, { "https://books.example" }, analytics, NetworkFailureThrottle { now })
        fun sent() = analytics.events.filterIsInstance<NetworkAnalyticsEvent.NetworkRequestFailed>()

        repeat(30) { client.getWithTypeInfo<String>("/api/me/progress/li_$it", typeInfo<String>()) }
        assertEquals(1, sent().size)
        assertEquals(500, sent().single().parameters["status_code"])

        // Another status is another kind: it has its own minute.
        val notFound = KtorNetworkClient(
            HttpClient(MockEngine { respond("nope", HttpStatusCode.NotFound) }), { "https://books.example" }, analytics, NetworkFailureThrottle { now },
        )
        notFound.getWithTypeInfo<String>("/api/v2/missing", typeInfo<String>())
        assertEquals(2, sent().size)

        now = 61.seconds.inWholeMilliseconds
        client.getWithTypeInfo<String>("/api/me/progress/li_x", typeInfo<String>())
        assertEquals(29L, sent().last().parameters["suppressed_count"])
    }

    private suspend fun failedEvents(path: String, status: HttpStatusCode, post: Boolean = false): Int {
        val analytics = RecordingAnalytics()
        val client = KtorNetworkClient(
            HttpClient(MockEngine { respond("nope", status) }), { "https://books.example" }, analytics, NetworkFailureThrottle { now },
        )
        if (post) client.postWithTypeInfo<String>(path, typeInfo<String>(), null) else client.getWithTypeInfo<String>(path, typeInfo<String>())
        return analytics.events.filterIsInstance<NetworkAnalyticsEvent.NetworkRequestFailed>().size
    }

    @Test
    fun noProgressYetOnAudiobookshelfSendsNothing() = runTest {
        assertEquals(0, failedEvents("/api/me/progress/li_abc", HttpStatusCode.NotFound))
    }

    @Test
    fun noPositionYetOnStorytellerSendsNothing() = runTest {
        assertEquals(0, failedEvents("/api/v2/books/1234/positions", HttpStatusCode.NotFound))
    }

    @Test
    fun anyOther404StillSends() = runTest {
        assertEquals(1, failedEvents("/api/v2/books/1234", HttpStatusCode.NotFound))
        assertEquals(1, failedEvents("/api/v2/books/1234/positions", HttpStatusCode.NotFound, post = true))
        assertEquals(1, failedEvents("/api/me/progress/li_abc", HttpStatusCode.InternalServerError))
    }

    @Test
    fun aConnectionFailureStillSendsThrottled() = runTest {
        val analytics = RecordingAnalytics()
        val down = HttpClient(MockEngine { throw RuntimeException("Connection refused") })
        val client = KtorNetworkClient(down, { "https://books.example" }, analytics, NetworkFailureThrottle { now })
        repeat(3) { client.getWithTypeInfo<String>("/api/me/progress/li_abc", typeInfo<String>()) }
        assertEquals(1, analytics.events.filterIsInstance<NetworkAnalyticsEvent.NetworkRequestFailed>().size)
    }
}
