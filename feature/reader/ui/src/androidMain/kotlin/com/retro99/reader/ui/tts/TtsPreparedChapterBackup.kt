package com.retro99.reader.ui.tts

import com.retro99.analytics.api.Analytics
import com.retro99.base.AppInitializer
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.PreparedAudioBackupHold
import com.retro99.books.domain.PreparedAudioBackupSwitch
import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.reader.domain.tts.queuedBookOnDevice
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Android's prepared-chapter backup: the shared core, its store, and the hook to preparation. */
@Single(binds = [AppInitializer::class, TtsPreparedChapterBackup::class, PreparedAudioBackupHold::class, com.retro99.books.domain.DropboxPreparedAudioAvailability::class])
class TtsPreparedChapterBackup(
    directory: TtsModelDirectory,
    prepared: TtsPreparedAudioStore,
    preparation: TtsChapterPreparationJob,
    audioCache: TtsAudioCache,
    audioGenerator: TtsAudioGenerator,
    writes: TtsPreparedChapterWriteCoordinator,
    readAloudEngine: TtsReadAloudEngine,
    @Provided getReaderSettingsUseCase: GetReaderSettingsUseCase,
    @Provided transfers: BookFileTransferManager,
    account: PreparedBackupAccount,
    network: PreparedBackupNetwork,
    @Provided analytics: Analytics,
    @Provided libraryBooks: LibraryBooksDatabase,
    @Provided books: BooksDatabase,
    @Provided backupSwitch: PreparedAudioBackupSwitch,
    dropbox: AndroidDropboxPreparedSend,
) : TtsPreparedChapterBackupCore(
    directory = directory,
    preparedStore = { prepared.store },
    audioCache = audioCache,
    audioGenerator = audioGenerator,
    writes = writes,
    readAloudEngine = readAloudEngine,
    getReaderSettingsUseCase = getReaderSettingsUseCase,
    transfers = transfers,
    account = account,
    network = network,
    analytics = analytics,
    bookOnDevice = { id -> queuedBookOnDevice(libraryBooks, books, id.bookId, id.serverId) },
    backupSwitch = backupSwitch,
    dropbox = dropbox.wiring,
) {
    init {
        // The preparation job knows nothing about the cloud; backup attaches
        // itself to it, so preparation is unchanged when backup never exists.
        preparation.onPrepared = ::backUpWhenPrepared
    }
}
