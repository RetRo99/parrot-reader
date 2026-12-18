package com.retro99.auth.domain.usecase

import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerType
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A profile whose only server is a KOReader sync account has no books and no library: it still gets the welcome screen. */
class KosyncOnboardingTest {
    private fun source(type: ServerType) = ServerConfig(type.identifier, type.displayName, type, "https://books.example/", 0)

    @Test fun a_kosync_account_alone_is_not_a_configured_setup() {
        assertFalse(hasConfiguredRemoteSetup(listOf(source(ServerType.Kosync))))
        assertFalse(hasConfiguredRemoteSetup(listOf(source(ServerType.Local), source(ServerType.Kosync))))
    }

    @Test fun a_kosync_account_alone_is_not_an_authenticated_setup() {
        assertFalse(hasAuthenticatedRemoteSetup(listOf(source(ServerType.Kosync))))
        assertFalse(hasAuthenticatedRemoteSetup(listOf(source(ServerType.Local), source(ServerType.Kosync))))
    }

    @Test fun a_kosync_only_profile_stays_on_welcome() {
        val servers = listOf(source(ServerType.Kosync))
        assertFalse(
            shouldBypassWelcome(
                hasSkippedLogin = false,
                hasImportedBooks = false,
                hasConfiguredRemoteServer = hasConfiguredRemoteSetup(servers),
                hasAuthenticatedRemoteServer = hasAuthenticatedRemoteSetup(servers),
            ),
        )
    }

    @Test fun a_book_server_or_a_catalogue_next_to_kosync_still_counts() {
        for (other in listOf(ServerType.Storyteller, ServerType.Audiobookshelf, ServerType.Dropbox, ServerType.ParrotCloud, ServerType.Opds)) {
            assertTrue(hasConfiguredRemoteSetup(listOf(source(ServerType.Kosync), source(other))), other.name)
        }
        for (other in listOf(ServerType.Storyteller, ServerType.Audiobookshelf, ServerType.Dropbox, ServerType.ParrotCloud)) {
            assertTrue(hasAuthenticatedRemoteSetup(listOf(source(ServerType.Kosync), source(other))), other.name)
        }
    }
}
