package com.retro99.reader.data.source

import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.model.BookType
import com.retro99.database.api.DatabaseExecutor
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.database.api.reader.toReaderSettingsMutation
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.observeObject
import com.retro99.preferences.api.putObject
import com.retro99.preferences.implementation.usecase.GetUserPreferenceUseCase
import com.retro99.preferences.implementation.usecase.ObserveUserPreferenceUseCase
import com.retro99.preferences.implementation.usecase.RemoveUserPreferenceUseCase
import com.retro99.preferences.implementation.usecase.SaveUserPreferenceUseCase
import com.retro99.reader.data.model.CurrentlyReadingLocalModel
import com.retro99.reader.data.model.CustomReaderFontLocalModel
import com.retro99.reader.data.model.PositionLocalModel
import com.retro99.reader.data.model.ReaderSettingsJsonCodec
import com.retro99.reader.data.model.ReaderSettingsLocalModel
import com.retro99.reader.data.model.keepingOneWayFlags
import com.retro99.reader.data.model.toDomain
import com.retro99.reader.data.model.toLocal
import com.retro99.reader.data.model.toLocalModel
import com.retro99.reader.domain.ReaderPlaybackSpeed
import com.retro99.reader.domain.ReaderPlaybackSpeedRepository
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.concurrent.Volatile

/**
 * Implementation of [ReaderLocalSource].
 * Handles reading progress, settings, and file caching.
 *
 * Note: Publication opening/closing is handled by [EpubReaderController] in the UI layer.
 */
@Single(binds = [ReaderLocalSource::class, ReaderPlaybackSpeedRepository::class])
class ReaderLocalDataSource(
    @Provided private val preferences: Preferences,
    @Provided private val fileDownloader: EbookFileDownloader,
    @Provided private val positionDatabase: PositionDatabase,
    @Provided private val readerSettingsDatabase: ReaderSettingsDatabase,
    @Provided private val databaseExecutor: DatabaseExecutor,
    @Provided private val getUserPreferenceUseCase: GetUserPreferenceUseCase,
    @Provided private val observeUserPreferenceUseCase: ObserveUserPreferenceUseCase,
    @Provided private val saveUserPreferenceUseCase: SaveUserPreferenceUseCase,
    @Provided private val removeUserPreferenceUseCase: RemoveUserPreferenceUseCase,
) : ReaderLocalSource, ReaderPlaybackSpeedRepository {

    private val legacySettingsMigrationMutex = Mutex()

    @Volatile
    private var legacySettingsMigrated = false

    override suspend fun getReadingProgress(
        bookUuid: String,
    ): AppResult<PositionLocalModel?> {
        return databaseExecutor.executeDatabaseOperation {
            positionDatabase.getPositionByBookUuid(bookUuid)?.toLocalModel()
        }
    }

    override suspend fun saveReadingProgress(
        progress: PositionLocalModel,
    ): CompletableResult {
        return databaseExecutor.executeDatabaseOperation {
            val storedPosition = positionDatabase.getPositionByBookUuid(progress.bookUuid)
            positionDatabase.upsertPosition(
                progress.copy(remoteRevision = storedPosition?.remoteRevision),
            )
        }
    }

    override fun getReaderSettings(): Flow<ReaderSettingsLocalModel> {
        return flow {
            migrateLegacyReaderSettings()
            emitAll(
                readerSettingsDatabase.observeAll()
                    .map { entries ->
                        val repairs = ReaderSettingsJsonCodec.readingSpeedRepairs(entries)
                        if (repairs.isNotEmpty()) databaseExecutor.executeDatabaseOperation(reportException = false) {
                            readerSettingsDatabase.upsertSettingsWithMutations(repairs.map { it.toReaderSettingsMutation() })
                        }
                        ReaderSettingsJsonCodec.decode(entries)
                    },
            )
        }
    }

    override suspend fun saveReaderSettings(
        settings: ReaderSettingsLocalModel,
    ): CompletableResult {
        migrateLegacyReaderSettings()
        return databaseExecutor.executeDatabaseOperation(reportException = false) {
            val stored = readerSettingsDatabase.getAll()
            val changedSettings = ReaderSettingsJsonCodec.encodeDiff(
                settings = settings.keepingOneWayFlags(ReaderSettingsJsonCodec.decode(stored)),
                stored = stored,
            )
            if (changedSettings.isNotEmpty()) {
                readerSettingsDatabase.upsertSettingsWithMutations(
                    changedSettings.map { entity -> entity.toReaderSettingsMutation() },
                )
            }
        }
    }

    override suspend fun savePlaybackSpeed(setting: ReaderPlaybackSpeed, speed: Float): CompletableResult {
        migrateLegacyReaderSettings()
        return databaseExecutor.executeDatabaseOperation(reportException = false) {
            val changed = ReaderSettingsJsonCodec.encodePlaybackSpeed(setting, speed, readerSettingsDatabase.getAll())
            if (changed != null) {
                readerSettingsDatabase.upsertSettingsWithMutations(listOf(changed.toReaderSettingsMutation()))
            }
        }
    }

    override fun getCustomFonts(): Flow<List<CustomReaderFontLocalModel>> {
        return preferences.observeObject<List<CustomReaderFontLocalModel>>(PreferencesKey.ReaderCustomFonts)
            .map { fonts -> fonts ?: emptyList() }
    }

    override suspend fun saveCustomFonts(fonts: List<CustomReaderFontLocalModel>): CompletableResult {
        preferences.putObject(PreferencesKey.ReaderCustomFonts, fonts)
        return Ok(Unit)
    }

    override suspend fun isEbookCached(bookUuid: String, bookType: BookType): Boolean {
        return fileDownloader.isEbookCached(bookUuid, bookType)
    }

    // Off the caller's thread: on Android this can unpack an old one-file audiobook download.
    override suspend fun getCachedEbookPath(bookUuid: String, bookType: BookType): String? =
        withContext(Dispatchers.Default) { fileDownloader.getCachedEbookPath(bookUuid, bookType) }

    override suspend fun deleteEbookCache(bookUuid: String, bookType: BookType): Boolean {
        return fileDownloader.deleteEbookCache(bookUuid, bookType)
    }

    override fun getCurrentlyReading(): CurrentlyReadingDomainModel? {
        return getUserPreferenceUseCase<CurrentlyReadingLocalModel>(PreferencesKey.CurrentlyReading)?.toDomain()
    }

    override fun observeCurrentlyReading(): Flow<CurrentlyReadingDomainModel?> {
        return observeUserPreferenceUseCase<CurrentlyReadingLocalModel>(PreferencesKey.CurrentlyReading)
            .map { localModel -> localModel?.toDomain() }
    }

    override fun setCurrentlyReading(currentlyReading: CurrentlyReadingDomainModel) {
        saveUserPreferenceUseCase(PreferencesKey.CurrentlyReading, currentlyReading.toLocal())
        removeUserPreferenceUseCase(PreferencesKey.CurrentlyReadingCleared)
    }

    override fun clearCurrentlyReading() {
        removeUserPreferenceUseCase(PreferencesKey.CurrentlyReading)
        saveUserPreferenceUseCase(PreferencesKey.CurrentlyReadingCleared, true)
    }

    override fun observeCurrentlyReadingCleared(): Flow<Boolean> =
        observeUserPreferenceUseCase<Boolean>(PreferencesKey.CurrentlyReadingCleared).map { it == true }


    private suspend fun migrateLegacyReaderSettings() {
        if (legacySettingsMigrated) {
            return
        }
        legacySettingsMigrationMutex.withLock {
            if (legacySettingsMigrated) {
                return
            }
            val legacySettings = preferences.getObject<ReaderSettingsLocalModel>(PreferencesKey.ReaderSettings)
            val userScopedSettings = getUserPreferenceUseCase<ReaderSettingsLocalModel>(PreferencesKey.ReaderSettings)

            if (readerSettingsDatabase.getAll().isEmpty()) {
                val settings = userScopedSettings ?: legacySettings
                if (settings != null) {
                    readerSettingsDatabase.upsertSettings(ReaderSettingsJsonCodec.encodeAll(settings))
                }
            }

            if (legacySettings != null) {
                preferences.remove(PreferencesKey.ReaderSettings)
            }
            if (userScopedSettings != null) {
                removeUserPreferenceUseCase(PreferencesKey.ReaderSettings)
            }
            legacySettingsMigrated = true
        }
    }
}
