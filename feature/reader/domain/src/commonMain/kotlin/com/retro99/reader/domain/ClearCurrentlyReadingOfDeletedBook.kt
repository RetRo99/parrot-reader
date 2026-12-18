package com.retro99.reader.domain

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.DeletedBookListener
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/**
 * Where "Continue reading" learns that its book left this device. The launch path never clears the entry
 * itself (QA-BUG-0526): a book missing at that moment may only be late, after a restore or a sync.
 */
@Factory(binds = [DeletedBookListener::class])
class ClearCurrentlyReadingOfDeletedBook(
    @Provided private val readerSettingsRepository: ReaderSettingsRepository,
) : DeletedBookListener {
    override fun onDeletedFromDevice(bookUuid: String) {
        val current = readerSettingsRepository.getCurrentlyReading() ?: return
        // Only this device's copy left: a book opened from a server stays reachable there.
        if (current.serverId == LOCAL_SERVER_ID && current.bookUuid == bookUuid) readerSettingsRepository.clearCurrentlyReading()
    }
}
