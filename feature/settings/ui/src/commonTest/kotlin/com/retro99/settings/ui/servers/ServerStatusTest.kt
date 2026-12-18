package com.retro99.settings.ui.servers

import com.retro99.base.server.ServerAddress
import com.retro99.base.server.ServerType
import com.retro99.server.api.AuthError
import com.retro99.server.api.ServerAuthState
import com.retro99.settings.ui.servers.model.ServerUiModel
import com.retro99.settings.ui.servers.model.ServerWithStatusUiModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ServerStatusTest {

    private fun server(authState: ServerAuthState) = ServerWithStatusUiModel(
        server = ServerUiModel("id", "Storyteller", ServerType.Storyteller, "https://books.retar.si"),
        authState = authState,
    )

    @Test
    fun `Test authenticated server maps to connected`() {
        // Given
        val item = server(ServerAuthState.Authenticated("id", "rok@example.com", 0L))

        // When
        val status = item.toStatus(loginFailed = false)

        // Then
        assertEquals(ServerStatus.Connected("rok@example.com"), status)
    }

    @Test
    fun `Test failed sign in on signed out server maps to password rejected`() {
        // Given
        val item = server(ServerAuthState.NotAuthenticated("id"))

        // When / Then
        assertEquals(ServerStatus.SignedOut, item.toStatus(loginFailed = false))
        assertEquals(ServerStatus.PasswordRejected, item.toStatus(loginFailed = true))
    }

    @Test
    fun `Test expired and failed sessions map to session expired`() {
        // Given
        val expired = server(ServerAuthState.TokenExpired("id", 0L))
        val failed = server(ServerAuthState.AuthenticationFailed("id", AuthError.TokenRefreshFailed, 0L))

        // When / Then
        assertEquals(ServerStatus.SessionExpired, expired.toStatus(loginFailed = false))
        assertEquals(ServerStatus.SessionExpired, failed.toStatus(loginFailed = false))
        assertTrue(ServerStatus.SessionExpired.isProblem)
    }

    @Test
    fun `Test every state but connected offers sign in - expired and failed as a retry`() {
        // QA-BUG-0041: the TokenExpired and AuthenticationFailed cards need the action too.
        val cases = mapOf(
            ServerAuthState.NotAuthenticated("id") to false,
            ServerAuthState.TokenExpired("id", 0L) to true,
            ServerAuthState.AuthenticationFailed("id", AuthError.TokenRefreshFailed, 0L) to true,
            ServerAuthState.AuthenticationFailed("id", AuthError.InvalidCredentials, 0L) to true,
        )

        for ((authState, isRetry) in cases) {
            val status = server(authState).toStatus(loginFailed = false)
            assertTrue(status.offersSignIn(ServerType.Storyteller), "$authState")
            assertTrue(status.offersSignIn(ServerType.Audiobookshelf), "$authState")
            assertFalse(status.offersSignIn(ServerType.ParrotCloud), "$authState")
            assertEquals(isRetry, status.isProblem, "$authState")
        }
        val connected = server(ServerAuthState.Authenticated("id", "reader", 0L)).toStatus(loginFailed = false)
        assertFalse(connected.offersSignIn(ServerType.Storyteller))
    }

    @Test
    fun `Test address helpers`() {
        assertEquals("https://books.retar.si", normalizeServerAddress(" books.retar.si/ "))
        assertEquals("http://10.0.0.2:8080", normalizeServerAddress("http://10.0.0.2:8080/"))
        assertEquals("books.retar.si", ServerAddress.authority("https://books.retar.si/api"))
        assertFalse(ServerAddress.isInsecure("https://a.b"))
        assertTrue(ServerAddress.isInsecure("http://a.b"))
        assertTrue(isValidServerAddress("books.retar.si"))
        assertFalse(isValidServerAddress("  "))
        // Same rule as Login: no host means no address.
        assertFalse(isValidServerAddress(""))
        assertFalse(isValidServerAddress("https://"))
        assertFalse(isValidServerAddress("ftp://books.retar.si"))
    }
}
