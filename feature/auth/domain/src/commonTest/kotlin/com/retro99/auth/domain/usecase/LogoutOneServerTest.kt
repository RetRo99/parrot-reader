package com.retro99.auth.domain.usecase

import com.retro99.database.api.DatabaseCleaner
import com.retro99.server.api.ServerConfig
import com.retro99.base.server.ServerType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LogoutOneServerTest {
    @Test
    fun `signing out of one server clears only its data and then its sign-in`() = runTest {
        val events = mutableListOf<String>()
        val registry = LogoutRegistry(listOf(ServerConfig("abs", "ABS", ServerType.Audiobookshelf, "https://abs.example/", 0)))
        val cleaner = object : DatabaseCleaner {
            override suspend fun clearAllData() { events += "all" }
            override suspend fun clearDataForServer(serverId: String) { events += "server:$serverId:${registry.cleared.size}" }
        }

        assertTrue(LogoutUseCase(registry, cleaner, com.retro99.preferences.testing.InMemoryPreferences())("abs").isOk)

        assertEquals(listOf("server:abs:0"), events, "cleared while the sign-in still existed")
        assertEquals(listOf("abs"), registry.cleared)
    }
}
