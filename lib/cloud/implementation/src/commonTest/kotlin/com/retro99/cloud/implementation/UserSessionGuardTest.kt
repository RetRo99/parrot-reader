package com.retro99.cloud.implementation

import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.auth.user.UserSession
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

class UserSessionGuardTest {
    private val status = MutableStateFlow<SessionStatus>(SessionStatus.Initializing)
    private val sent = mutableListOf<String?>()
    private val markerSeen = mutableListOf<String?>()
    private val http = HttpClient(MockEngine { request ->
        sent += request.headers[HttpHeaders.Authorization]
        markerSeen += request.headers[PUBLIC_REQUEST_HEADER]
        respondOk()
    }) {
        install(userSessionGuard(KEY, timeout = 5.seconds) { status })
    }

    private suspend fun rpc() = http.post("https://x.supabase.co/rest/v1/rpc/pull_sync_changes") { bearerAuth(KEY) }

    @Test
    fun `signed out sends no rpc`() = runTest {
        status.value = SessionStatus.NotAuthenticated()
        assertFailsWith<CloudSessionRequiredException> { rpc() }
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `a session that never loads sends no rpc`() = runTest {
        assertFailsWith<CloudSessionRequiredException> { rpc() }
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `loading or refreshing session waits and sends the user token`() = runTest {
        val call = async { rpc() }
        runCurrent()
        status.value = SessionStatus.RefreshFailure(io.github.jan.supabase.auth.status.RefreshFailureCause.NetworkError(Exception()))
        runCurrent()
        assertEquals(emptyList(), sent)

        status.value = SessionStatus.Authenticated(session("user-jwt"))
        call.await()
        assertEquals(listOf<String?>("Bearer user-jwt"), sent)
    }

    @Test
    fun `auth endpoints and user tokens pass untouched`() = runTest {
        status.value = SessionStatus.NotAuthenticated()
        http.post("https://x.supabase.co/auth/v1/token") { bearerAuth(KEY) }
        http.post("https://x.supabase.co/rest/v1/rpc/x") { bearerAuth("own-jwt") }
        assertEquals(listOf<String?>("Bearer $KEY", "Bearer own-jwt"), sent)
    }

    @Test
    fun `a request marked public goes out signed out with the publishable key and without the marker`() = runTest {
        status.value = SessionStatus.NotAuthenticated()
        http.post("https://x.supabase.co/rest/v1/rpc/get_cloud_signup_open") {
            bearerAuth(KEY)
            headers.append(PUBLIC_REQUEST_HEADER, "1")
        }
        assertEquals(listOf<String?>("Bearer $KEY"), sent)
        assertEquals(listOf<String?>(null), markerSeen)
    }

    @Test
    fun `a public marker opens no other call than the sign-up status check`() = runTest {
        status.value = SessionStatus.NotAuthenticated()
        assertFailsWith<CloudSessionRequiredException> {
            http.post("https://x.supabase.co/rest/v1/rpc/pull_sync_changes") {
                bearerAuth(KEY)
                headers.append(PUBLIC_REQUEST_HEADER, "1")
            }
        }
        assertFailsWith<CloudSessionRequiredException> {
            http.get("https://x.supabase.co/rest/v1/rpc/get_cloud_signup_open") {
                bearerAuth(KEY)
                headers.append(PUBLIC_REQUEST_HEADER, "1")
            }
        }
        assertFailsWith<CloudSessionRequiredException> {
            http.post("https://x.supabase.co/rest/v1/rpc/get_cloud_signup_open_x") {
                bearerAuth(KEY)
                headers.append(PUBLIC_REQUEST_HEADER, "1")
            }
        }
        assertEquals(emptyList(), sent)
    }

    private fun session(token: String) = UserSession(
        accessToken = token,
        refreshToken = "refresh",
        expiresIn = 3600,
        tokenType = "bearer",
    )

    private companion object {
        const val KEY = "sb_publishable_test"
    }
}
