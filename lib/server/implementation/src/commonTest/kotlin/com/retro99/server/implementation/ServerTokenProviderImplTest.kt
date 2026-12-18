package com.retro99.server.implementation

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerAuthenticator
import com.retro99.server.api.ServerAuthenticatorFactory
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerType
import com.retro99.server.api.ServerValidationResult
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

class ServerTokenProviderImplTest {
    private val now get() = Clock.System.now().toEpochMilliseconds()

    private class FakeAuthenticator(var renewed: AppResult<ServerCredentials>) : ServerAuthenticator {
        override val serverType = ServerType.Storyteller
        var refreshCalls = 0
        var lastRefreshToken: String? = null
        val delays = mutableMapOf<String, Long>()
        var failure: Exception? = null
        override suspend fun login(baseUrl: String, username: String, password: String): AppResult<ServerCredentials> = error("unused")
        override suspend fun refreshToken(baseUrl: String, refreshToken: String): AppResult<ServerCredentials> {
            refreshCalls++
            lastRefreshToken = refreshToken
            delay(delays[refreshToken] ?: 100)
            failure?.let { throw it }
            return renewed
        }
        override suspend fun validateServer(baseUrl: String): AppResult<ServerValidationResult> = error("unused")
    }

    private class Rig(val authenticator: FakeAuthenticator) {
        val registry = registryWithOwnStores(InMemoryPreferences(), RegistryUser("profile-a"))
        val provider = ServerTokenProviderImpl(registry, object : ServerAuthenticatorFactory {
            override fun create(serverType: ServerType) = authenticator
        })
        suspend fun signIn(expiresAt: Long?, refreshToken: String? = "refresh-1", url: String = "https://story.example"): String {
            val server = registry.addServer("Story", ServerType.Storyteller, url)
            registry.saveCredentials(ServerCredentials(server.id, "reader", "old-token", refreshToken, expiresAt))
            return server.id
        }
    }

    private fun renewal(expiresAt: Long) =
        Ok(ServerCredentials("", "reader", "new-token", "refresh-2", expiresAt))

    @Test fun an_expired_token_is_renewed_and_the_new_one_is_returned_and_saved() = runTest {
        val rig = Rig(FakeAuthenticator(renewal(expiresAt = now + 3_600_000)))
        val id = rig.signIn(expiresAt = now - 1_000)
        assertEquals("new-token", rig.provider.getToken(id))
        assertEquals("refresh-1", rig.authenticator.lastRefreshToken)
        assertEquals("new-token", rig.registry.getCredentials(id)?.accessToken)
        assertEquals("refresh-2", rig.registry.getCredentials(id)?.refreshToken)
        assertEquals("reader", rig.registry.getCredentials(id)?.username)
        assertEquals("new-token", rig.provider.getToken(id))
        assertEquals(1, rig.authenticator.refreshCalls)
    }

    @Test fun a_token_that_has_not_expired_is_used_as_is() = runTest {
        val rig = Rig(FakeAuthenticator(renewal(expiresAt = now + 3_600_000)))
        val id = rig.signIn(expiresAt = now + 60_000)
        assertEquals("old-token", rig.provider.getToken(id))
        assertEquals(0, rig.authenticator.refreshCalls)
    }

    @Test fun a_token_with_no_expiry_is_used_as_is() = runTest {
        val rig = Rig(FakeAuthenticator(renewal(expiresAt = now + 3_600_000)))
        val id = rig.signIn(expiresAt = null, refreshToken = null)
        assertEquals("old-token", rig.provider.getToken(id))
        assertEquals(0, rig.authenticator.refreshCalls)
    }

    @Test fun a_failed_renewal_gives_no_token_and_leaves_the_sign_in_again_state() = runTest {
        val rig = Rig(FakeAuthenticator(Err(AppError.AuthError("refused"))))
        val id = rig.signIn(expiresAt = now - 1_000)
        assertNull(rig.provider.getToken(id))
        assertEquals(1, rig.authenticator.refreshCalls)
        assertEquals("old-token", rig.registry.getCredentials(id)?.accessToken)
        assertTrue(rig.registry.observeAuthState(id).first() is ServerAuthState.TokenExpired)
    }

    @Test fun an_expired_token_with_nothing_to_renew_it_with_gives_no_token() = runTest {
        val rig = Rig(FakeAuthenticator(renewal(expiresAt = now + 3_600_000)))
        val id = rig.signIn(expiresAt = now - 1_000, refreshToken = null)
        assertNull(rig.provider.getToken(id))
        assertEquals(0, rig.authenticator.refreshCalls)
    }

    @Test fun two_requests_at_once_after_expiry_renew_once() = runTest {
        val rig = Rig(FakeAuthenticator(renewal(expiresAt = now + 3_600_000)))
        val id = rig.signIn(expiresAt = now - 1_000)
        val tokens = listOf(async { rig.provider.getToken(id) }, async { rig.provider.getToken(id) }).awaitAll()
        assertEquals(listOf("new-token", "new-token"), tokens)
        assertEquals(1, rig.authenticator.refreshCalls)
    }

    // QA-BUG-1217: the card must flip when the clock passes expiresAt, not only when credentials change.
    // (Round 3: with no refresh token; a stored refresh token renews silently, see the_auth_state_stays_signed_in_at_expiry...)
    @Test fun the_auth_state_flips_to_expired_when_the_token_expires() = runTest {
        val rig = Rig(FakeAuthenticator(renewal(expiresAt = now + 3_600_000)))
        val id = rig.signIn(expiresAt = now + 60_000, refreshToken = null)
        val seen = mutableListOf<ServerAuthState>()
        backgroundScope.launch { rig.registry.observeAuthState(id).toList(seen) }
        runCurrent()
        assertTrue(seen.last() is ServerAuthState.Authenticated)
        advanceTimeBy(61_000)
        runCurrent()
        assertTrue(seen.last() is ServerAuthState.TokenExpired, "last state was ${seen.last()}")
    }

    // Finding 3 (round 3): one server's slow renewal must not hold up another server's.
    @Test fun a_slow_renewal_on_one_server_does_not_block_another_server() = runTest {
        val rig = Rig(FakeAuthenticator(renewal(expiresAt = now + 3_600_000)))
        rig.authenticator.delays["slow"] = 60_000
        val a = rig.signIn(expiresAt = now - 1_000, refreshToken = "slow", url = "https://a.example")
        val b = rig.signIn(expiresAt = now - 1_000, refreshToken = "fast", url = "https://b.example")
        val slow = async { rig.provider.getToken(a) }
        runCurrent()
        val fast = async { rig.provider.getToken(b) }
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(fast.isCompleted, "the second server waited for the first server's renewal")
        assertTrue(!slow.isCompleted)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals("new-token", slow.await())
    }

    // Finding 4: only a rejection means signed out; a network or 5xx failure keeps the state.
    @Test fun a_network_failure_during_renewal_keeps_the_sign_in_and_the_refresh_token() = runTest {
        val rig = Rig(FakeAuthenticator(Err(AppError.NetworkError(Exception("offline"), isConnectivity = true))))
        val id = rig.signIn(expiresAt = now - 1_000)
        assertEquals("old-token", rig.provider.getToken(id))
        assertEquals("refresh-1", rig.registry.getCredentials(id)?.refreshToken)
        assertTrue(rig.registry.observeAuthState(id).first() is ServerAuthState.Authenticated)
    }

    @Test fun a_5xx_during_renewal_keeps_the_sign_in_and_the_refresh_token() = runTest {
        val rig = Rig(FakeAuthenticator(Err(AppError.ApiError(503, "down"))))
        val id = rig.signIn(expiresAt = now - 1_000)
        assertEquals("old-token", rig.provider.getToken(id))
        assertEquals("refresh-1", rig.registry.getCredentials(id)?.refreshToken)
        assertTrue(rig.registry.observeAuthState(id).first() is ServerAuthState.Authenticated)
    }

    @Test fun a_renewal_that_throws_keeps_the_sign_in() = runTest {
        val rig = Rig(FakeAuthenticator(renewal(expiresAt = now + 3_600_000)))
        rig.authenticator.failure = Exception("reset")
        val id = rig.signIn(expiresAt = now - 1_000)
        assertEquals("old-token", rig.provider.getToken(id))
        assertEquals("refresh-1", rig.registry.getCredentials(id)?.refreshToken)
    }

    @Test fun a_rejected_refresh_token_is_dropped_so_the_server_shows_sign_in_again() = runTest {
        val rig = Rig(FakeAuthenticator(Err(AppError.ApiError(400, "invalid_grant"))))
        val id = rig.signIn(expiresAt = now - 1_000)
        assertNull(rig.provider.getToken(id))
        assertNull(rig.registry.getCredentials(id)?.refreshToken)
        assertTrue(rig.registry.observeAuthState(id).first() is ServerAuthState.TokenExpired)
    }

    // Finding 5: with a refresh token getToken renews silently, so the card must not say "sign in again".
    @Test fun the_auth_state_stays_signed_in_at_expiry_when_a_refresh_token_is_stored() = runTest {
        val rig = Rig(FakeAuthenticator(renewal(expiresAt = now + 3_600_000)))
        val id = rig.signIn(expiresAt = now + 60_000)
        val seen = mutableListOf<ServerAuthState>()
        backgroundScope.launch { rig.registry.observeAuthState(id).toList(seen) }
        runCurrent()
        advanceTimeBy(61_000)
        runCurrent()
        assertTrue(seen.all { it is ServerAuthState.Authenticated }, "states were $seen")
    }

    @Test fun an_already_expired_token_with_a_refresh_token_shows_signed_in() = runTest {
        val rig = Rig(FakeAuthenticator(renewal(expiresAt = now + 3_600_000)))
        val id = rig.signIn(expiresAt = now - 1_000)
        assertTrue(rig.registry.observeAuthState(id).first() is ServerAuthState.Authenticated)
    }

    // Finding 1: a 401 to a request that carried the token ends the sign-in (Storyteller's expires_in is useless).
    @Test fun a_rejected_token_with_no_refresh_token_shows_sign_in_again_and_gives_no_token() = runTest {
        val rig = Rig(FakeAuthenticator(renewal(expiresAt = now + 3_600_000)))
        val id = rig.signIn(expiresAt = now + 2_592_000_000_000, refreshToken = null)
        rig.provider.rejectToken(id, "old-token")
        assertTrue(rig.registry.observeAuthState(id).first() is ServerAuthState.TokenExpired)
        assertNull(rig.provider.getToken(id))
    }

    @Test fun a_rejected_token_with_a_refresh_token_is_renewed_on_the_next_request() = runTest {
        val rig = Rig(FakeAuthenticator(renewal(expiresAt = now + 3_600_000)))
        val id = rig.signIn(expiresAt = now + 60_000)
        rig.provider.rejectToken(id, "old-token")
        assertEquals("new-token", rig.provider.getToken(id))
    }

    @Test fun a_401_for_a_token_that_was_already_replaced_changes_nothing() = runTest {
        val rig = Rig(FakeAuthenticator(renewal(expiresAt = now + 3_600_000)))
        val id = rig.signIn(expiresAt = now + 60_000, refreshToken = null)
        rig.provider.rejectToken(id, "an-older-token")
        assertEquals("old-token", rig.provider.getToken(id))
        assertTrue(rig.registry.observeAuthState(id).first() is ServerAuthState.Authenticated)
    }
}
