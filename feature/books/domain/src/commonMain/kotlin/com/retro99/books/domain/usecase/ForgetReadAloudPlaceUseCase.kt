package com.retro99.books.domain.usecase

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.ReadAloudPlaceForgetting
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.implementation.usecase.RemoveUserPreferenceUseCase
import com.retro99.server.api.ServerRegistry
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/**
 * Forgets a book's read aloud place (RA-12) and language mode when its files leave this device. The place is
 * kept under the server and book id the reader opened it with, so every server is cleared.
 */
@Factory
class ForgetReadAloudPlaceUseCase(
    @Provided private val removeUserPreference: RemoveUserPreferenceUseCase,
    @Provided private val serverRegistry: ServerRegistry,
    @Provided private val preferences: Preferences,
) {
    /** [bookUuid]: the reader's book id (a library book's uuid, a server book's item id). */
    /** [forgetLanguageMode] false keeps it: a Parrot Cloud book's synced mode stays for the account's other phones. */
    /** [copyIds]: the book's other linked copies, whose language target setTarget wrote too (QA-BUG-0564). */
    suspend operator fun invoke(bookUuid: String, forgetLanguageMode: Boolean = true, copyIds: Collection<String> = emptyList()) {
        // Read aloud of the book stops first, and clears its place again after its last write.
        ReadAloudPlaceForgetting.tell(bookUuid)
        // Language mode is a setting of the book on this device: it goes with the files.
        if (forgetLanguageMode) {
            preferences.remove(PreferencesKey.BookLanguageMode(bookUuid))
            // The target goes with the mode, under every copy setTarget wrote it to, or a leftover copy key brings it back.
            (listOf(bookUuid) + copyIds).distinct().forEach { preferences.remove(PreferencesKey.BookLanguageTarget(it)) }
        }
        val serverIds = listOf(LOCAL_SERVER_ID) + serverRegistry.getAllServers().map { it.id }
        serverIds.distinct().forEach { serverId ->
            removeUserPreference(PreferencesKey.ReadAloudSentencePlace(serverId, bookUuid))
        }
    }
}
