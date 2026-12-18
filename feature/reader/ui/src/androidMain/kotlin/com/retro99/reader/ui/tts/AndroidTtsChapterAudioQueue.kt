package com.retro99.reader.ui.tts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import co.touchlab.kermit.Logger
import com.retro99.analytics.api.Analytics
import com.retro99.base.AppInitializer
import com.retro99.books.domain.PreparedChapterClaims
import com.retro99.books.domain.model.BookType
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.tts.PrepareActivityDatabase
import com.retro99.database.api.tts.TtsAutomaticPreparationDatabase
import com.retro99.database.api.tts.TtsDeviceVoiceChapterHistoryDatabase
import com.retro99.database.api.tts.TtsPreparationJobDatabase
import com.retro99.reader.data.source.EbookFileDownloader
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.domain.usecase.SaveReaderSettingsUseCase
import com.retro99.reader.ui.service.EpubPublicationService
import com.retro99.server.api.InstallationDeviceIdentity
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import okio.Path.Companion.toOkioPath
import java.io.File

/** Android's chapter-audio queue: the shared queue with Readium's chapter text and the foreground service. */
@Single(binds = [AppInitializer::class, TtsChapterAudioQueue::class])
class AndroidTtsChapterAudioQueue(
    @Provided context: Context,
    @Provided analytics: Analytics,
    @Provided jobs: TtsPreparationJobDatabase,
    @Provided history: TtsDeviceVoiceChapterHistoryDatabase,
    @Provided automaticPreparation: TtsAutomaticPreparationDatabase,
    @Provided libraryBooks: LibraryBooksDatabase,
    @Provided books: BooksDatabase,
    @Provided deviceFiles: DeviceFilesDatabase,
    @Provided activity: PrepareActivityDatabase,
    @Provided deviceIdentity: InstallationDeviceIdentity,
    backupAccount: PreparedBackupAccount,
    preparation: TtsChapterPreparationJob,
    preparedChapterBackup: TtsPreparedChapterBackup,
    readAloudEngine: TtsReadAloudEngine,
    preparedAudio: TtsPreparedAudioStore,
    synthesizer: TtsSynthesizer,
    modelManager: TtsModelManager,
    @Provided getReaderSettingsUseCase: GetReaderSettingsUseCase,
    @Provided saveReaderSettingsUseCase: SaveReaderSettingsUseCase,
    publicationService: EpubPublicationService,
    ebookFiles: EbookFileDownloader,
    @Provided chapterClaims: PreparedChapterClaims,
    keepAlive: AndroidPreparationKeepAlive,
) : TtsChapterAudioQueue(
    analytics = analytics,
    jobs = jobs,
    history = history,
    automaticPreparation = automaticPreparation,
    libraryBooks = libraryBooks,
    books = books,
    deviceFiles = deviceFiles,
    activity = activity,
    deviceIdentity = deviceIdentity,
    backupAccount = backupAccount,
    preparation = preparation,
    preparedChapterBackup = preparedChapterBackup,
    readAloudEngine = readAloudEngine,
    preparedStore = { preparedAudio.store },
    synthesizer = synthesizer,
    modelManager = modelManager,
    getReaderSettingsUseCase = getReaderSettingsUseCase,
    saveReaderSettingsUseCase = saveReaderSettingsUseCase,
    publicationService = publicationService,
    cachedEbookPath = { bookId ->
        ebookFiles.getCachedEbookPath(bookId, BookType.EBOOK) ?: ebookFiles.getCachedEbookPath(bookId, BookType.READALOUD)
    },
    chapterClaims = chapterClaims,
    chapterText = ::AndroidHeadlessChapterText,
    chapterTitles = { publication -> AndroidHeadlessChapterText(publication).chapterTitles(context) },
    lastRunWhen = ::automaticPreparationLastRunWhen,
    keepAlive = keepAlive,
    stopHold = androidStopHold(context),
)

/** RA-26's hold, kept in a file; unplugging ends it, so the next charge prepares again. */
private fun androidStopHold(context: Context): TtsAutomaticStopHold {
    val hold = TtsAutomaticStopHold(
        file = File(context.filesDir, "tts-automatic-stop").toOkioPath(),
        chargeMark = { runCatching { androidChargeMark(context) }.getOrNull() },
        nowMs = System::currentTimeMillis,
    )
    // Without the receiver the hold still ends at the next check that sees no charger, or the cap.
    runCatching {
        ContextCompat.registerReceiver(
            context.applicationContext,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = hold.release()
            },
            // A frozen (cached) Parrot gets the two broadcasts deferred, and Android keeps
            // only the newest of them (one delivery group), so the unplug alone is often lost.
            // A plug-in only comes after an unplug: either one means a new charge.
            IntentFilter(Intent.ACTION_POWER_DISCONNECTED).apply { addAction(Intent.ACTION_POWER_CONNECTED) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }.onFailure { error -> Logger.withTag("TtsChapterAudioQueue").w(error) { "No unplug receiver" } }
    return hold
}

private fun androidChargeMark(context: Context): TtsChargeMark? {
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
    val plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
    if (plugged < 0) return null
    return TtsChargeMark(sinceBootMs = SystemClock.elapsedRealtime(), plugged = plugged != 0)
}

/** Android's chapter preparation: the shared job, its speed file and free space under `filesDir`. */
@Single(binds = [TtsChapterPreparationJob::class])
class AndroidTtsChapterPreparationJob(
    directory: TtsModelDirectory,
    @Provided analytics: Analytics,
    generator: TtsAudioGenerator,
    prepared: TtsPreparedAudioStore,
    writes: TtsPreparedChapterWriteCoordinator,
    readAloudEngine: TtsReadAloudEngine,
) : TtsChapterPreparationJob(directory, analytics, generator, { prepared.store }, writes, readAloudEngine)
