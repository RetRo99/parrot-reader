package com.retro99.database.implementation.di

import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.books.AuthorsDatabase
import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.catalogue.CatalogueAcquisitionsDatabase
import com.retro99.database.api.catalogue.CatalogueBookSourcesDatabase
import com.retro99.database.api.catalogue.CatalogueDocumentsDatabase
import com.retro99.database.api.cloudfiles.CloudFilesDatabase
import com.retro99.database.api.cast.CastDatabase
import com.retro99.database.api.dropbox.DropboxFilesDatabase
import com.retro99.database.api.library.CopyFingerprintDatabase
import com.retro99.database.api.pen.PenStrokeSyncDatabase
import com.retro99.database.api.pen.PenStrokesDatabase
import com.retro99.database.implementation.dao.library.CopyFingerprintSqlDelightDao
import com.retro99.database.implementation.dao.pen.PenStrokesSqlDelightDao
import com.retro99.database.implementation.dao.cast.CastSqlDelightDao
import com.retro99.database.implementation.dao.dropbox.DropboxFilesSqlDelightDao
import com.retro99.database.api.favorites.FavoritesDatabase
import com.retro99.database.api.shelves.SavedItemTagsDatabase
import com.retro99.database.api.shelves.SmartShelvesDatabase
import com.retro99.database.api.shelves.UserShelvesDatabase
import com.retro99.database.implementation.dao.shelves.UserShelvesSqlDelightDao
import com.retro99.database.api.overrides.BookOverridesDatabase
import com.retro99.database.implementation.dao.overrides.BookOverridesSqlDelightDao
import com.retro99.database.api.links.BookLinksDatabase
import com.retro99.database.api.links.LinkedCopyWritesDatabase
import com.retro99.database.api.copy.CopyJobsDatabase
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.library.LibraryAudioTracksDatabase
import com.retro99.database.api.library.LibraryBookMergeDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.library.LibraryImportJournalDatabase
import com.retro99.database.api.library.LibrarySummaryDatabase
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.saved.SavedItemsDatabase
import com.retro99.database.api.readwise.ReadwiseSentDatabase
import com.retro99.database.api.books.BookLengthDatabase
import com.retro99.database.api.books.SyncedReadingDatabase
import com.retro99.database.implementation.dao.books.BookLengthSqlDelightDao
import com.retro99.database.implementation.dao.books.SyncedReadingSqlDelightDao
import com.retro99.database.implementation.dao.readwise.ReadwiseSentSqlDelightDao
import com.retro99.database.api.tts.TtsPreparationJobDatabase
import com.retro99.database.api.tts.PrepareActivityDatabase
import com.retro99.database.api.tts.TtsDeviceVoiceChapterHistoryDatabase
import com.retro99.database.api.tts.TtsAutomaticPreparationDatabase
import com.retro99.database.api.recap.SessionRecapDatabase
import com.retro99.database.api.statistics.ReadingSessionDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncCheckpointDatabase
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.dao.saved.SavedItemsSqlDelightDao
import com.retro99.database.implementation.dao.books.AuthorsDatabaseImpl
import com.retro99.database.implementation.dao.books.AuthorsSqlDelightDao
import com.retro99.database.implementation.dao.catalogue.CatalogueAcquisitionsSqlDelightDao
import com.retro99.database.implementation.dao.catalogue.CatalogueBookSourcesSqlDelightDao
import com.retro99.database.implementation.dao.catalogue.CatalogueDocumentsSqlDelightDao
import com.retro99.database.implementation.dao.cloudfiles.CloudFilesDatabaseImpl
import com.retro99.database.implementation.dao.cloudfiles.CloudFilesSqlDelightDao
import com.retro99.database.implementation.dao.books.BooksDatabaseImpl
import com.retro99.database.implementation.dao.books.BooksSqlDelightDao
import com.retro99.database.implementation.dao.favorites.FavoritesDatabaseImpl
import com.retro99.database.implementation.dao.favorites.FavoritesSqlDelightDao
import com.retro99.database.implementation.dao.links.BookLinksDatabaseImpl
import com.retro99.database.implementation.dao.links.LinkedCopyWritesDatabaseImpl
import com.retro99.database.implementation.dao.copy.CopyJobsSqlDelightDao
import com.retro99.database.implementation.dao.links.BookLinksSqlDelightDao
import com.retro99.database.implementation.dao.library.LibraryBooksDatabaseImpl
import com.retro99.database.implementation.dao.library.LibraryBooksSqlDelightDao
import com.retro99.database.implementation.dao.library.LibrarySummarySqlDelightDao
import com.retro99.database.implementation.dao.library.LibraryImportJournalSqlDelightDao
import com.retro99.database.implementation.dao.reader.ReaderSettingsDatabaseImpl
import com.retro99.database.implementation.dao.reader.ReaderSettingsSqlDelightDao
import com.retro99.database.implementation.dao.recap.SessionRecapSqlDelightDao
import com.retro99.database.implementation.dao.tts.TtsPreparationJobDatabaseImpl
import com.retro99.database.implementation.dao.tts.TtsPreparationJobSqlDelightDao
import com.retro99.database.implementation.dao.tts.PrepareActivityDatabaseImpl
import com.retro99.database.implementation.dao.tts.PrepareActivitySqlDelightDao
import com.retro99.database.implementation.dao.tts.TtsDeviceVoiceChapterHistoryDatabaseImpl
import com.retro99.database.implementation.dao.tts.TtsDeviceVoiceChapterHistorySqlDelightDao
import com.retro99.database.implementation.dao.tts.TtsAutomaticPreparationSqlDelightDao
import com.retro99.database.implementation.dao.tts.TtsAutomaticPreparationDatabaseImpl
import com.retro99.database.implementation.dao.statistics.ReadingSessionDatabaseImpl
import com.retro99.database.implementation.dao.statistics.ReadingSessionSqlDelightDao
import com.retro99.database.implementation.dao.sync.SyncOutboxDatabaseImpl
import com.retro99.database.implementation.dao.sync.SyncOutboxSqlDelightDao
import com.retro99.database.implementation.dao.sync.SyncCheckpointDatabaseImpl
import com.retro99.database.implementation.dao.sync.SyncCheckpointSqlDelightDao
import com.retro99.user.api.UserRegistry
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Configuration
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

/**
 * Database module that provides per-user database access.
 *
 * The DatabaseManager handles switching databases when the active user changes.
 * DAOs are singletons that delegate to DatabaseManager for getting the current database.
 * This ensures all components share the same DAO instance while still supporting user switching.
 */
@Module(
    includes = [
        PlatformDatabaseModule::class,
    ],
)
@Configuration
@ComponentScan("com.retro99.database.implementation")
class DatabaseModule {

    // Note: DatabaseManager is provided via @Single annotation on the class itself

    @Single
    internal fun provideProfileDatabaseSession(
        databaseManager: DatabaseManager,
    ): ProfileDatabaseSession {
        return databaseManager
    }

    @Single
    internal fun provideBooksSqlDelightDao(databaseManager: DatabaseManager): BooksSqlDelightDao {
        return BooksSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideBooksDatabase(booksSqlDelightDao: BooksSqlDelightDao): BooksDatabase {
        return BooksDatabaseImpl(booksSqlDelightDao)
    }

    @Single
    internal fun providePositionDatabase(booksSqlDelightDao: BooksSqlDelightDao): PositionDatabase {
        return BooksDatabaseImpl(booksSqlDelightDao)
    }

    @Single
    internal fun provideSavedItemsDatabase(databaseManager: DatabaseManager): SavedItemsDatabase {
        return SavedItemsSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideBookLengthDatabase(databaseManager: DatabaseManager): BookLengthDatabase {
        return BookLengthSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideSyncedReadingDatabase(databaseManager: DatabaseManager): SyncedReadingDatabase {
        return SyncedReadingSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideReadwiseSentDatabase(databaseManager: DatabaseManager): ReadwiseSentDatabase {
        return ReadwiseSentSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideAuthorsSqlDelightDao(databaseManager: DatabaseManager): AuthorsSqlDelightDao {
        return AuthorsSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideAuthorsDatabase(authorsSqlDelightDao: AuthorsSqlDelightDao): AuthorsDatabase {
        return AuthorsDatabaseImpl(authorsSqlDelightDao)
    }

    @Single
    internal fun provideFavoritesSqlDelightDao(databaseManager: DatabaseManager): FavoritesSqlDelightDao {
        return FavoritesSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideFavoritesDatabase(favoritesSqlDelightDao: FavoritesSqlDelightDao): FavoritesDatabase {
        return FavoritesDatabaseImpl(favoritesSqlDelightDao)
    }

    @Single
    internal fun provideUserShelvesDatabase(databaseManager: DatabaseManager): UserShelvesDatabase {
        return UserShelvesSqlDelightDao(databaseManager)
    }

    // The same DAO: smart shelves and highlight tags share the shelves tables' sync.
    @Single
    internal fun provideSmartShelvesDatabase(shelves: UserShelvesDatabase): SmartShelvesDatabase =
        shelves as UserShelvesSqlDelightDao

    @Single
    internal fun provideSavedItemTagsDatabase(shelves: UserShelvesDatabase): SavedItemTagsDatabase =
        shelves as UserShelvesSqlDelightDao

    @Single
    internal fun provideBookOverridesDatabase(databaseManager: DatabaseManager): BookOverridesDatabase {
        return BookOverridesSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideReadingSessionSqlDelightDao(
        databaseManager: DatabaseManager,
    ): ReadingSessionSqlDelightDao {
        return ReadingSessionSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideReadingSessionDatabase(
        readingSessionSqlDelightDao: ReadingSessionSqlDelightDao,
    ): ReadingSessionDatabase {
        return ReadingSessionDatabaseImpl(readingSessionSqlDelightDao)
    }

    @Single
    internal fun provideLibraryBooksSqlDelightDao(
        databaseManager: DatabaseManager,
    ): LibraryBooksSqlDelightDao {
        return LibraryBooksSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideLibraryBooksDatabaseImpl(
        libraryBooksSqlDelightDao: LibraryBooksSqlDelightDao,
    ): LibraryBooksDatabaseImpl {
        return LibraryBooksDatabaseImpl(libraryBooksSqlDelightDao)
    }

    @Single
    internal fun provideLibraryBooksDatabase(
        impl: LibraryBooksDatabaseImpl,
    ): LibraryBooksDatabase = impl

    @Single
    internal fun provideDeviceFilesDatabase(
        impl: LibraryBooksDatabaseImpl,
    ): DeviceFilesDatabase = impl

    @Single
    internal fun provideLibraryAudioTracksDatabase(
        impl: LibraryBooksDatabaseImpl,
    ): LibraryAudioTracksDatabase = impl

    @Single
    internal fun provideLibraryBookMergeDatabase(
        impl: LibraryBooksDatabaseImpl,
    ): LibraryBookMergeDatabase = impl

    @Single
    internal fun provideLibrarySummaryDatabase(
        databaseManager: DatabaseManager,
    ): LibrarySummaryDatabase = LibrarySummarySqlDelightDao(databaseManager)

    @Single
    internal fun provideBookLinksSqlDelightDao(
        databaseManager: DatabaseManager,
    ): BookLinksSqlDelightDao {
        return BookLinksSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideCopyJobsDatabase(
        databaseManager: DatabaseManager,
    ): CopyJobsDatabase {
        return CopyJobsSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideLinkedCopyWritesDatabase(
        databaseManager: DatabaseManager,
    ): LinkedCopyWritesDatabase {
        return LinkedCopyWritesDatabaseImpl(databaseManager)
    }

    @Single
    internal fun provideBookLinksDatabase(
        bookLinksSqlDelightDao: BookLinksSqlDelightDao,
    ): BookLinksDatabase {
        return BookLinksDatabaseImpl(bookLinksSqlDelightDao)
    }

    @Single
    internal fun provideSyncOutboxSqlDelightDao(
        databaseManager: DatabaseManager,
    ): SyncOutboxSqlDelightDao {
        return SyncOutboxSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideSyncOutboxDatabase(
        syncOutboxSqlDelightDao: SyncOutboxSqlDelightDao,
    ): SyncOutboxDatabase {
        return SyncOutboxDatabaseImpl(syncOutboxSqlDelightDao)
    }

    @Single
    internal fun provideSyncCheckpointSqlDelightDao(
        databaseManager: DatabaseManager,
    ): SyncCheckpointSqlDelightDao {
        return SyncCheckpointSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideSyncCheckpointDatabase(
        syncCheckpointSqlDelightDao: SyncCheckpointSqlDelightDao,
    ): SyncCheckpointDatabase {
        return SyncCheckpointDatabaseImpl(syncCheckpointSqlDelightDao)
    }

    @Single
    internal fun provideCloudFilesSqlDelightDao(
        databaseManager: DatabaseManager,
        userRegistry: UserRegistry,
    ): CloudFilesSqlDelightDao {
        return CloudFilesSqlDelightDao(databaseManager, userRegistry)
    }

    @Single
    internal fun provideCloudFilesDatabase(
        cloudFilesSqlDelightDao: CloudFilesSqlDelightDao,
    ): CloudFilesDatabase {
        return CloudFilesDatabaseImpl(cloudFilesSqlDelightDao)
    }

    @Single
    internal fun provideDropboxFilesDatabase(databaseManager: DatabaseManager): DropboxFilesDatabase =
        DropboxFilesSqlDelightDao(databaseManager)

    // Not DataClearable: pen strokes are ink on a file that stays on the device (those of library books also sync).
    @Single(binds = [PenStrokesDatabase::class, PenStrokeSyncDatabase::class])
    internal fun providePenStrokesDatabase(databaseManager: DatabaseManager): PenStrokesSqlDelightDao =
        PenStrokesSqlDelightDao(databaseManager)
    // Not DataClearable: a fingerprint is a fact about downloaded bytes; it goes with the server's books.
    @Single
    internal fun provideCopyFingerprintDatabase(databaseManager: DatabaseManager): CopyFingerprintDatabase =
        CopyFingerprintSqlDelightDao(databaseManager)

    @Single
    internal fun provideCastDatabase(databaseManager: DatabaseManager): CastDatabase = CastSqlDelightDao(databaseManager)

    // Catalogue tables are not DataClearable: provenance of acquired books outlives sign-out.
    @Single
    internal fun provideCatalogueAcquisitionsDatabase(
        databaseManager: DatabaseManager,
    ): CatalogueAcquisitionsDatabase {
        return CatalogueAcquisitionsSqlDelightDao({ databaseManager.getDatabase() }, databaseManager)
    }

    @Single
    internal fun provideCatalogueBookSourcesDatabase(
        databaseManager: DatabaseManager,
    ): CatalogueBookSourcesDatabase {
        return CatalogueBookSourcesSqlDelightDao({ databaseManager.getDatabase() }, databaseManager)
    }

    // Not DataClearable either: a half-done import must still be settled after sign-out.
    @Single
    internal fun provideLibraryImportJournalDatabase(
        databaseManager: DatabaseManager,
    ): LibraryImportJournalDatabase {
        return LibraryImportJournalSqlDelightDao({ databaseManager.getDatabase() }, databaseManager)
    }

    @Single
    internal fun provideCatalogueDocumentsDatabase(
        databaseManager: DatabaseManager,
    ): CatalogueDocumentsDatabase {
        return CatalogueDocumentsSqlDelightDao({ databaseManager.getDatabase() }, databaseManager)
    }

    @Single
    internal fun provideReaderSettingsSqlDelightDao(
        databaseManager: DatabaseManager,
    ): ReaderSettingsSqlDelightDao {
        return ReaderSettingsSqlDelightDao(databaseManager)
    }

    @Single
    internal fun provideReaderSettingsDatabase(
        readerSettingsSqlDelightDao: ReaderSettingsSqlDelightDao,
    ): ReaderSettingsDatabase {
        return ReaderSettingsDatabaseImpl(readerSettingsSqlDelightDao)
    }

    @Single
    internal fun provideTtsPreparationJobSqlDelightDao(
        databaseManager: DatabaseManager,
    ): TtsPreparationJobSqlDelightDao {
        return TtsPreparationJobSqlDelightDao(databaseManager)
    }

    /** The durable chapter-audio preparation queue; already per-profile, like the database. */
    @Single
    internal fun provideTtsPreparationJobDatabase(
        ttsPreparationJobSqlDelightDao: TtsPreparationJobSqlDelightDao,
    ): TtsPreparationJobDatabase {
        return TtsPreparationJobDatabaseImpl(ttsPreparationJobSqlDelightDao)
    }

    @Single
    internal fun provideTtsDeviceVoiceChapterHistorySqlDelightDao(
        databaseManager: DatabaseManager,
    ): TtsDeviceVoiceChapterHistorySqlDelightDao = TtsDeviceVoiceChapterHistorySqlDelightDao(databaseManager)

    @Single
    internal fun provideTtsDeviceVoiceChapterHistoryDatabase(
        dao: TtsDeviceVoiceChapterHistorySqlDelightDao,
    ): TtsDeviceVoiceChapterHistoryDatabase = TtsDeviceVoiceChapterHistoryDatabaseImpl(dao)

    @Single
    internal fun providePrepareActivitySqlDelightDao(
        databaseManager: DatabaseManager,
    ): PrepareActivitySqlDelightDao = PrepareActivitySqlDelightDao(databaseManager)

    @Single
    internal fun providePrepareActivityDatabase(
        dao: PrepareActivitySqlDelightDao,
    ): PrepareActivityDatabase = PrepareActivityDatabaseImpl(dao)

    @Single
    internal fun provideTtsAutomaticPreparationSqlDelightDao(
        databaseManager: DatabaseManager,
    ): TtsAutomaticPreparationSqlDelightDao = TtsAutomaticPreparationSqlDelightDao(databaseManager)

    @Single
    internal fun provideTtsAutomaticPreparationDatabase(
        dao: TtsAutomaticPreparationSqlDelightDao,
    ): TtsAutomaticPreparationDatabase = TtsAutomaticPreparationDatabaseImpl(dao)

    @Single
    internal fun provideSessionRecapDatabase(
        databaseManager: DatabaseManager,
    ): SessionRecapDatabase {
        return SessionRecapSqlDelightDao(databaseManager)
    }
}
