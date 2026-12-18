package com.retro99.books.domain.usecase

import com.github.michaelbull.result.onSuccess
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.DeletedBookListener
import com.retro99.books.domain.DeviceLibraryRepository
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.implementation.usecase.RemoveUserPreferenceUseCase
import com.retro99.server.api.ServerRegistry
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/** Deletes a library book and its files from this device. Parrot Cloud keeps its copy. */
@Factory
class DeleteBookFromDeviceUseCase(
    @Provided private val deviceLibraryRepository: DeviceLibraryRepository,
    @Provided removeUserPreference: RemoveUserPreferenceUseCase,
    @Provided serverRegistry: ServerRegistry,
    @Provided private val preferences: Preferences,
    @Provided private val deletedBookListener: DeletedBookListener,
) {
    private val forgetReadAloudPlace = ForgetReadAloudPlaceUseCase(removeUserPreference, serverRegistry, preferences)

    /** [bookUuid]: the id the reader opened the book with, which keys its read aloud place. */
    suspend operator fun invoke(libraryBookId: String, bookUuid: String): CompletableResult {
        // Asked before the library row goes. A Parrot Cloud book's synced choices stay: removing one here would be sent
        // as "turned off" and take the setting from the account's other phones once the book is back.
        val inParrotCloud = deviceLibraryRepository.isInParrotCloud(libraryBookId)
        return deviceLibraryRepository.deleteBookFromDevice(libraryBookId).onSuccess {
            // The read aloud place goes with the book (RA-12), under whichever server the reader opened it.
            forgetReadAloudPlace(bookUuid, forgetLanguageMode = !inParrotCloud, copyIds = listOf(libraryBookId))
            // Single delete, bulk delete and the book page all end here: Continue reading must not point at a deleted book.
            deletedBookListener.onDeletedFromDevice(bookUuid)
        }
    }
}
