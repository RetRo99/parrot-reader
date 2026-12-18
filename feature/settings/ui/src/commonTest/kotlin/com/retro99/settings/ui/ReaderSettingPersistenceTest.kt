package com.retro99.settings.ui

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.analytics.api.ReaderAnalyticsEvent
import com.retro99.analytics.api.SettingChanged
import com.retro99.analytics.api.SettingScope
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.ReaderFontImportManager
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.domain.model.PrepareAutoOnNotice
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.usecase.GetCustomReaderFontsUseCase
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.domain.usecase.ImportCustomReaderFontUseCase
import com.retro99.reader.domain.usecase.RemoveCustomReaderFontUseCase
import com.retro99.reader.domain.usecase.SaveReaderSettingsUseCase
import com.retro99.reader.domain.write.LinkedCopyPropagationSetting
import com.retro99.settings.ui.model.ReaderThemeUiModel
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderSettingPersistenceTest {

    @Test
    fun `prepare upcoming while charging is off by default and persists locally`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = FakeReaderSettingsRepository()
            val viewModel = createViewModel(repository, RecordingAnalytics())
            advanceUntilIdle()
            assertFalse(viewModel.currentViewState().readerSettings.prepareUpcomingWhileCharging)

            viewModel.onIntent(SettingsIntent.OnPrepareUpcomingWhileChargingChanged(true))
            advanceUntilIdle()
            val reloaded = createViewModel(repository, RecordingAnalytics())
            advanceUntilIdle()
            assertTrue(reloaded.currentViewState().readerSettings.prepareUpcomingWhileCharging)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `flipping the charging switch by hand marks it chosen and settles a pending notice`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = FakeReaderSettingsRepository(
                ReaderSettingsDomainModel(
                    deviceVoiceListenedHere = true,
                    prepareUpcomingWhileCharging = true,
                    prepareAutoOnNotice = PrepareAutoOnNotice.PENDING,
                ),
            )
            val viewModel = createViewModel(repository, RecordingAnalytics())
            advanceUntilIdle()
            assertTrue(viewModel.currentViewState().prepareUpcomingWhileCharging)

            viewModel.onIntent(SettingsIntent.OnPrepareUpcomingWhileChargingChanged(false))
            advanceUntilIdle()

            val saved = repository.savedSettings
            assertFalse(saved.prepareUpcomingWhileCharging)
            assertTrue(saved.prepareUpcomingWhileChargingChosen)
            assertEquals(PrepareAutoOnNotice.SHOWN, saved.prepareAutoOnNotice)
            assertTrue(saved.deviceVoiceListenedHere)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `saving another setting keeps this phone's prepare keys`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val stored = ReaderSettingsDomainModel(
                prepareUpcomingWhileChargingChosen = true,
                deviceVoiceListenedHere = true,
                hasListenedWithDeviceVoice = true,
                prepareAutoOnNotice = PrepareAutoOnNotice.PENDING,
            )
            val repository = FakeReaderSettingsRepository(stored)
            val viewModel = createViewModel(repository, RecordingAnalytics())
            advanceUntilIdle()

            viewModel.onIntent(SettingsIntent.OnHideSearchAheadChanged(false))
            advanceUntilIdle()

            assertEquals(stored.copy(hideSearchResultsAhead = false), repository.savedSettings)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `save audio while listening is on by default and uses the reader settings save path`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = FakeReaderSettingsRepository()
            val viewModel = createViewModel(repository, RecordingAnalytics())
            advanceUntilIdle()
            assertTrue(viewModel.currentViewState().readerSettings.saveAudioWhileListening)

            viewModel.onIntent(SettingsIntent.OnSaveAudioWhileListeningChanged(false))
            advanceUntilIdle()
            assertFalse(viewModel.currentViewState().readerSettings.saveAudioWhileListening)
            val reloaded = createViewModel(repository, RecordingAnalytics())
            advanceUntilIdle()
            assertFalse(reloaded.currentViewState().readerSettings.saveAudioWhileListening)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun failedSaveRollsBackAndRetryIsReportedAsRetry() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = FakeReaderSettingsRepository().apply {
                failNextSave = true
            }
            val analytics = RecordingAnalytics()
            val viewModel = createViewModel(repository, analytics)
            advanceUntilIdle()

            viewModel.onIntent(SettingsIntent.OnThemeChanged(ReaderThemeUiModel.SEPIA))
            advanceUntilIdle()

            assertEquals(ReaderThemeUiModel.SYSTEM, viewModel.currentViewState().theme)
            assertNotNull(viewModel.currentViewState().settingSaveFailureRequestId)
            assertNull(viewModel.currentViewState().undoReaderSettings)
            assertTrue(analytics.events.any { it is ReaderAnalyticsEvent.ReaderSettingSaveFailed && !it.isRetry })
            // An attempt is never a change: nothing is sent until the save is stored.
            assertFalse(analytics.events.any { it is SettingChanged })
            assertEquals(1, analytics.exceptions.size)
            assertEquals(2, analytics.breadcrumbs.count { it.operation == "reader_setting_save" })

            viewModel.onIntent(SettingsIntent.OnRetrySettingsSave)
            advanceUntilIdle()

            assertEquals(ReaderThemeUiModel.SEPIA, viewModel.currentViewState().theme)
            assertNull(viewModel.currentViewState().settingSaveFailureRequestId)
            val saved = analytics.events.filterIsInstance<SettingChanged>().single()
            assertEquals(SettingScope.Reader, saved.scope)
            assertEquals("theme", saved.settingName)
            assertTrue(saved.isRetry)
            assertFalse(saved.isUndo)
            assertEquals(1, analytics.exceptions.size)
            assertEquals(4, analytics.breadcrumbs.count { it.operation == "reader_setting_save" })
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun undoAfterSecondChangeRevertsOnlyTheMostRecentSetting() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = FakeReaderSettingsRepository()
            val analytics = RecordingAnalytics()
            val viewModel = createViewModel(repository, analytics)
            advanceUntilIdle()

            viewModel.onIntent(SettingsIntent.OnThemeChanged(ReaderThemeUiModel.SEPIA))
            advanceUntilIdle()
            viewModel.onIntent(SettingsIntent.OnFontSizeChanged(1.15))
            advanceUntilIdle()

            assertEquals(ReaderThemeUiModel.SEPIA, viewModel.currentViewState().theme)
            assertEquals(1.15, viewModel.currentViewState().fontSize)
            viewModel.onIntent(SettingsIntent.OnUndoSettingsChange)
            advanceUntilIdle()

            assertEquals(ReaderThemeUiModel.SEPIA, viewModel.currentViewState().theme)
            assertEquals(1.0, viewModel.currentViewState().fontSize)
            val changes = analytics.events.filterIsInstance<SettingChanged>()
            assertEquals(listOf("theme", "font_size", "font_size"), changes.map { it.settingName })
            assertEquals(listOf(false, false, true), changes.map { it.isUndo })
            // The undo carries no value: it only says the last change was taken back.
            assertNull(changes.last().newValue)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `removing the chosen added font deletes it and falls back to the default font`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = FakeReaderSettingsRepository(ReaderSettingsDomainModel(fontFamily = FONT_A.cssFamily), listOf(FONT_A, FONT_B))
            val fontManager = RecordingFontManager()
            val viewModel = createViewModel(repository, RecordingAnalytics(), fontManager)
            advanceUntilIdle()
            assertEquals(FONT_A.cssFamily, viewModel.currentViewState().fontFamily.cssValue)

            viewModel.onIntent(SettingsIntent.OnCustomFontRemoved(viewModel.currentViewState().fontFamily))
            advanceUntilIdle()

            assertEquals(listOf(FONT_B), repository.savedFonts)
            assertEquals(listOf(FONT_A), fontManager.removed)
            assertEquals("default", repository.savedSettings.fontFamily)
            assertEquals(listOf(FONT_B.cssFamily), viewModel.currentViewState().customFonts.map { it.cssValue })
            assertEquals("default", viewModel.currentViewState().fontFamily.cssValue)
        } finally {
            Dispatchers.resetMain()
        }
    }

    /** QA-BUG-0063: a change made before the saved settings arrive would save defaults over them. */
    @Test
    fun aChangeBeforeTheSavedSettingsLoadIsNotSaved() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = FakeReaderSettingsRepository(ReaderSettingsDomainModel(fontSize = 1.3))
            repository.loaded.value = false
            val viewModel = createViewModel(repository, RecordingAnalytics())
            advanceUntilIdle()

            viewModel.onIntent(SettingsIntent.OnThemeChanged(ReaderThemeUiModel.SEPIA))
            advanceUntilIdle()
            assertEquals(0, repository.saves)

            repository.loaded.value = true
            advanceUntilIdle()
            assertEquals(1.3, viewModel.currentViewState().fontSize)
            viewModel.onIntent(SettingsIntent.OnThemeChanged(ReaderThemeUiModel.SEPIA))
            advanceUntilIdle()
            assertEquals(1, repository.saves)
            assertEquals(1.3, viewModel.currentViewState().fontSize)
            assertEquals(ReaderThemeUiModel.SEPIA, viewModel.currentViewState().theme)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `removing an added font that is not chosen keeps the chosen font`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = FakeReaderSettingsRepository(ReaderSettingsDomainModel(fontFamily = FONT_A.cssFamily), listOf(FONT_A, FONT_B))
            val fontManager = RecordingFontManager()
            val viewModel = createViewModel(repository, RecordingAnalytics(), fontManager)
            advanceUntilIdle()

            val fontB = viewModel.currentViewState().customFonts.single { it.cssValue == FONT_B.cssFamily }
            viewModel.onIntent(SettingsIntent.OnCustomFontRemoved(fontB))
            advanceUntilIdle()

            assertEquals(listOf(FONT_A), repository.savedFonts)
            assertEquals(listOf(FONT_B), fontManager.removed)
            assertEquals(FONT_A.cssFamily, repository.savedSettings.fontFamily)
            assertEquals(FONT_A.cssFamily, viewModel.currentViewState().fontFamily.cssValue)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private class RecordingFontManager : ReaderFontImportManager {
        val removed = mutableListOf<CustomReaderFontDomainModel>()
        override suspend fun importFont(platformFile: PlatformFile): AppResult<CustomReaderFontDomainModel> =
            Err(AppError.UnknownError(IllegalStateException("unused")))
        override suspend fun removeFont(font: CustomReaderFontDomainModel) {
            removed += font
        }
    }

    private fun createViewModel(
        repository: FakeReaderSettingsRepository,
        analytics: RecordingAnalytics,
        fontManager: ReaderFontImportManager = RecordingFontManager(),
    ) = SettingsViewModel(
        getReaderSettingsUseCase = GetReaderSettingsUseCase(repository),
        saveReaderSettingsUseCase = SaveReaderSettingsUseCase(repository),
        getCustomReaderFontsUseCase = GetCustomReaderFontsUseCase(repository),
        importCustomReaderFontUseCase = ImportCustomReaderFontUseCase(fontManager, repository),
        removeCustomReaderFontUseCase = RemoveCustomReaderFontUseCase(fontManager, repository),
        analytics = analytics,
        linkedCopyPropagationSetting = object : LinkedCopyPropagationSetting {
            override fun observeEnabled() = flowOf(true)
            override suspend fun isEnabled() = true
            override suspend fun setEnabled(enabled: Boolean) = Unit
        },
    )

    private class FakeReaderSettingsRepository(
        initial: ReaderSettingsDomainModel = ReaderSettingsDomainModel(),
        fonts: List<CustomReaderFontDomainModel> = emptyList(),
    ) : ReaderSettingsRepository {
        private val settings = MutableStateFlow(initial)
        /** False holds back every emission, as a profile's database that is still opening. */
        val loaded = MutableStateFlow(true)
        var saves = 0
        private val customFonts = MutableStateFlow(fonts)
        val savedFonts get() = customFonts.value
        val savedSettings get() = settings.value
        var failNextSave = false

        override suspend fun prepareEbook(
            bookUuid: String,
            ebookFilePath: String,
            bookType: BookType,
        ): AppResult<String> = error("unused")

        override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> =
            combine(loaded.filter { it }, settings) { _, settings -> settings }

        override suspend fun saveReaderSettings(settings: ReaderSettingsDomainModel): CompletableResult {
            if (failNextSave) {
                failNextSave = false
                return Err(AppError.DatabaseError(IllegalStateException("fixture")))
            }
            saves += 1
            this.settings.value = settings
            return Ok(Unit)
        }

        override fun getCustomFonts(): Flow<List<CustomReaderFontDomainModel>> = customFonts

        override suspend fun saveCustomFonts(fonts: List<CustomReaderFontDomainModel>): CompletableResult {
            customFonts.value = fonts
            return Ok(Unit)
        }

        override suspend fun isEbookCached(bookUuid: String, bookType: BookType): Boolean = false
        override suspend fun deleteEbookCache(bookUuid: String, bookType: BookType): Boolean = false
        override fun getCurrentlyReading(): CurrentlyReadingDomainModel? = null
        override fun observeCurrentlyReading(): Flow<CurrentlyReadingDomainModel?> = flowOf(null)
        override fun setCurrentlyReading(currentlyReading: CurrentlyReadingDomainModel) = Unit
        override fun clearCurrentlyReading() = Unit
    }

    private companion object {
        val FONT_A = CustomReaderFontDomainModel("a", "Alpha", "UserFont-alpha-a", "/fonts/a.ttf", "Alpha.ttf")
        val FONT_B = CustomReaderFontDomainModel("b", "Beta", "UserFont-beta-b", "/fonts/b.ttf", "Beta.ttf")
    }
}
