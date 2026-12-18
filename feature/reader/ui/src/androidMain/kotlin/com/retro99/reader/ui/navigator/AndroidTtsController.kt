package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.tts.NeuralVoicePackage
import android.content.Context
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.retro99.analytics.api.Analytics
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.playback.MediaPlaybackController
import com.retro99.reader.ui.playback.NotificationPermissionHandler
import com.retro99.reader.ui.playback.PermissionDenialState
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.reader.ui.tts.AndroidHeadlessChapterText
import com.retro99.reader.ui.tts.MediaPlaybackWordInterruption
import com.retro99.reader.ui.tts.isMeteredNetwork
import com.retro99.reader.ui.tts.PreparationPauseState
import com.retro99.reader.ui.tts.SupertonicTermsStore
import com.retro99.reader.ui.tts.TtsAudioGenerator
import com.retro99.reader.ui.tts.TtsChapterAudioQueue
import com.retro99.reader.ui.tts.TtsChapterPreparationJob
import com.retro99.reader.ui.tts.TtsModelManager
import com.retro99.reader.ui.tts.TtsPreparedAudioStore
import com.retro99.reader.ui.tts.TtsPreparedChapterBackup
import com.retro99.reader.ui.tts.TtsPreviewPlayer
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSynthesisUnderrunRecord
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.TtsVoicePreparationForegroundService
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.TtsWordAudioSource
import com.retro99.reader.ui.tts.TtsWordPlayer
import com.retro99.reader.ui.tts.preparedChapterRange
import com.retro99.reader.ui.tts.preparedChapterRangeMore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

/** Read aloud on Android: the shared preparing controller, on Readium's chapter text and the notification permission. */
@Scope(ReaderScope::class)
@Scoped(binds = [TtsController::class])
class AndroidTtsController(
    @Provided private val context: Context,
    @Provided analytics: Analytics,
    epubPublication: EpubPublication,
    bookController: BookController,
    engine: TtsReadAloudEngine,
    synthesizer: TtsSynthesizer,
    audioGenerator: TtsAudioGenerator,
    modelManager: TtsModelManager,
    private val notificationPermissionHandler: NotificationPermissionHandler,
    /** Where live playback's waits for synthesis are counted; design decision 3. */
    synthesisUnderruns: TtsSynthesisUnderrunRecord,
    preparationStateHolder: TtsVoicePreparationStateHolder,
    chapterPreparationJob: TtsChapterPreparationJob,
    audioQueue: TtsChapterAudioQueue,
    preparedAudioStore: TtsPreparedAudioStore,
    preparedChapterBackup: TtsPreparedChapterBackup,
    previewPlayer: TtsPreviewPlayer,
    wordPlayer: TtsWordPlayer,
    mediaPlaybackController: MediaPlaybackController,
    supertonicTermsStore: SupertonicTermsStore,
    getReaderSettingsUseCase: GetReaderSettingsUseCase,
    placeStore: ReadAloudPlaceStore,
    pauseState: PreparationPauseState,
) : PreparingReadAloudController(
    analytics = analytics,
    book = placeStore.book(
        serverId = epubPublication.serverId,
        bookUuid = epubPublication.bookUuid,
        title = { epubPublication.publication.metadata.title },
        cover = epubPublication::cover,
        bookType = epubPublication.bookType,
        language = epubPublication.language,
    ),
    epubPublication = epubPublication,
    bookController = bookController,
    engine = engine,
    synthesizer = synthesizer,
    voicePacks = modelManager,
    platform = AndroidReadAloudPlatform(context, notificationPermissionHandler),
    preparationStateHolder = preparationStateHolder,
    previewPlayer = previewPlayer,
    wordAudioSource = TtsWordAudioSource(audioGenerator = audioGenerator, engine = engine),
    wordPlayer = wordPlayer,
    otherWordInterruptions = listOf(MediaPlaybackWordInterruption(mediaPlaybackController)),
    supertonicTermsStore = supertonicTermsStore,
    getReaderSettingsUseCase = getReaderSettingsUseCase,
    synthesisUnderruns = synthesisUnderruns,
    chapterPreparationJob = chapterPreparationJob,
    audioQueue = audioQueue,
    preparedStore = { preparedAudioStore.store },
    preparedChapterBackup = preparedChapterBackup,
    chapterText = AndroidHeadlessChapterText(epubPublication),
    chapterRange = context::preparedChapterRange,
    chapterRangeMore = context::preparedChapterRangeMore,
    pauseState = pauseState,
    ensurePreparationAllowed = notificationPermissionHandler::ensurePermission,
) {

    /**
     * The row offers "Allow notifications" only once a refusal has really happened: before
     * that, pressing Prepare is what raises the system dialog, and a row that asked for the
     * permission first would make the user answer twice. A permission granted later from
     * Settings wins over a stale denial.
     */
    override val areNotificationsAllowed: Flow<Boolean> =
        notificationPermissionHandler.denialState
            .map { denial -> denial == PermissionDenialState.None || notificationPermissionHandler.hasPermission() }
            .distinctUntilChanged()

    override suspend fun requestNotificationPermission() {
        notificationPermissionHandler.ensurePermission()
    }
}

/** Keep-alive, permission and battery saver for read aloud on Android. */
private class AndroidReadAloudPlatform(
    private val context: Context,
    private val notificationPermissionHandler: NotificationPermissionHandler,
) : ReadAloudPlatform {

    override val keepsManuallyPausedPageOnReopen = true

    override suspend fun ensureNotificationPermission(): Boolean =
        notificationPermissionHandler.ensurePermission()

    override fun startVoicePreparation(voiceId: String, updateToLatest: Boolean) {
        ContextCompat.startForegroundService(
            context,
            TtsVoicePreparationForegroundService.createStartIntent(context, voiceId, updateToLatest),
        )
    }

    override fun isMeteredConnection(): Boolean = isMeteredNetwork(context)

    // Only asked while a download runs, so the service is up and this starts nothing new.
    override fun cancelVoicePreparation(voicePackage: NeuralVoicePackage) {
        runCatching { context.startService(TtsVoicePreparationForegroundService.createCancelIntent(context, voicePackage)) }
    }

    /** Warm-up is skipped in battery saver; there is no in-app power-save flag. */
    override fun isPowerSaveMode(): Boolean =
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
}
