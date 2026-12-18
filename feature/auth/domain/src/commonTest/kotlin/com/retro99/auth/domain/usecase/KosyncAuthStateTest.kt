package com.retro99.auth.domain.usecase

import com.retro99.database.api.DatabaseCleaner
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KosyncAuthStateTest {
    private fun source(type: ServerType) = ServerConfig(type.identifier, type.displayName, type, "https://books.example/", 0)

    @Test fun a_kosync_account_alone_is_not_an_authenticated_book_server() = runTest {
        val registry = LogoutRegistry(listOf(source(ServerType.Local), source(ServerType.Kosync)))

        assertFalse(ObserveHasAuthenticatedRemoteServersUseCase(registry)().first())
    }

    @Test fun a_kosync_account_next_to_a_book_server_changes_nothing() = runTest {
        val registry = LogoutRegistry(listOf(source(ServerType.Kosync), source(ServerType.Storyteller)))

        assertTrue(ObserveHasAuthenticatedRemoteServersUseCase(registry)().first())
    }

    @Test fun sign_out_of_everything_signs_out_of_kosync_too() = runTest {
        val registry = LogoutRegistry(listOf(source(ServerType.Kosync), source(ServerType.Storyteller), source(ServerType.Local)))
        val cleaner = object : DatabaseCleaner { override suspend fun clearAllData() {} }

        assertTrue(LogoutUseCase(registry, cleaner, com.retro99.preferences.testing.InMemoryPreferences()).logoutAll().isOk)

        assertEquals(setOf("kosync", "storyteller"), registry.cleared.toSet())
    }
}
