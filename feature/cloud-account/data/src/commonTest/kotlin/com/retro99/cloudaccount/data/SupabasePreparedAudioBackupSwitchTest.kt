package com.retro99.cloudaccount.data

import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The client reading `set_prepared_audio_backup_off`'s answer as the migration (20261106000000) returns it. */
class SupabasePreparedAudioBackupSwitchTest {
    private val requests = mutableListOf<String>()

    @Test
    fun `an answer with was_off true reads as a lifted hold`() = runTest {
        assertTrue(answer("""{"status":"ok","prepared_audio_backup_off":false,"was_off":true,"cancelled":0}"""))
        assertEquals(listOf("POST /rest/v1/rpc/set_prepared_audio_backup_off"), requests)
    }

    @Test
    fun `an answer with was_off false reads as no hold`() = runTest {
        assertEquals(false, answer("""{"status":"ok","prepared_audio_backup_off":false,"was_off":false,"cancelled":0}"""))
    }

    @Test
    fun `an answer without was_off is taken as a hold`() = runTest {
        assertTrue(answer("""{"status":"ok","prepared_audio_backup_off":false,"cancelled":0}"""))
    }

    private suspend fun TestScope.answer(body: String): Boolean {
        val engine = MockEngine { request ->
            requests += "${request.method.value} ${request.url.encodedPath}"
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = createSupabaseClient("https://example.supabase.co", "test-key") {
            httpEngine = engine
            coroutineDispatcher = StandardTestDispatcher(testScheduler)
            install(Postgrest)
        }
        return try {
            client.setPreparedAudioBackupOff("book-1", off = false)
        } finally {
            client.close()
        }
    }
}
