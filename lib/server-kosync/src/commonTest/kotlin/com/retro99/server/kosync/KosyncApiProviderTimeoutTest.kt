package com.retro99.server.kosync

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/** A home NAS used away from home is a black hole: a try must be bounded, or a close holds every later sync run. */
class KosyncApiProviderTimeoutTest {

    private fun hungEngine() = object : HttpClientEngineFactory<HttpClientEngineConfig> {
        override fun create(block: HttpClientEngineConfig.() -> Unit): HttpClientEngine = MockEngine(
            MockEngineConfig().apply { addHandler { delay(10_000); respond("{}") } },
        )
    }

    @Test
    fun `a server that never answers is unreachable after the request bound and not 30 seconds`() = runTest {
        withContext(Dispatchers.Default) {
            val api = DefaultKosyncApiProvider(hungEngine(), com.retro99.server.api.NoServerAccess, KosyncTimeouts(connectMillis = 100, requestMillis = 300)).create("http://nas.home:17200")
            val started = TimeSource.Monotonic.markNow()

            val result = api.healthcheck()

            val failure = assertIs<KosyncResult.Failure>(result)
            assertIs<KosyncError.Unreachable>(failure.error)
            assertTrue(started.elapsedNow().inWholeMilliseconds < 3_000, "took ${started.elapsedNow()}")
        }
    }

    @Test
    fun `the default bounds are 5 seconds to connect and 10 seconds in all`() {
        assertEquals(5_000L, KosyncTimeouts.Default.connectMillis)
        assertEquals(10_000L, KosyncTimeouts.Default.requestMillis)
    }
}
