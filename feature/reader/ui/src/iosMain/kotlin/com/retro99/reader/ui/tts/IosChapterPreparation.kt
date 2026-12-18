package com.retro99.reader.ui.tts

import com.github.michaelbull.result.Ok
import com.retro99.analytics.api.Analytics
import com.retro99.base.AppInitializer
import com.retro99.base.result.AppResult
import com.retro99.books.domain.PreparedChapterClaims
import com.retro99.books.domain.model.BookType
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.tts.PrepareActivityDatabase
import com.retro99.database.api.tts.TtsAutomaticPreparationDatabase
import com.retro99.database.api.tts.TtsDeviceVoiceChapterHistoryDatabase
import com.retro99.database.api.tts.TtsPreparationJobDatabase
import com.retro99.epub.api.EpubContentsFinder
import com.retro99.epub.api.EpubSpineReader
import com.retro99.reader.data.source.EbookFileDownloader
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.domain.usecase.SaveReaderSettingsUseCase
import com.retro99.reader.ui.bridge.EpubReaderBridgeRegistry
import com.retro99.reader.ui.navigator.EpubFileChapterText
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.reader.ui.service.EpubPublicationService
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.translations.StringRes
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.dateWithTimeIntervalSince1970
import resources.translations.reader_contents_section

/** iPhone's chapter preparation: the shared job, its speed file and free space under Application Support. */
@Single(binds = [TtsChapterPreparationJob::class])
class IosTtsChapterPreparationJob(
    directory: TtsModelDirectory,
    @Provided analytics: Analytics,
    generator: TtsAudioGenerator,
    prepared: TtsPreparedAudioStore,
    writes: TtsPreparedChapterWriteCoordinator,
    readAloudEngine: TtsReadAloudEngine,
) : TtsChapterPreparationJob(
    directory, analytics, generator, { prepared.store }, writes, readAloudEngine,
    beforeSentence = { voiceId ->
        awaitOwnNeuralEngine(voiceId, readAloudEngine.isSessionRunning) { readAloudEngine.liveVoiceId }
    },
)

/**
 * iPhone keeps one neural engine loaded (R10), so a chapter prepared with Kokoro while live
 * reading uses Supertonic (or the reverse) would reload a model on every sentence. Preparing
 * waits until that reading session ends; the system voice and the same engine never wait.
 * shortcut: re-checked only when the session starts or stops, so a mid-session switch to this
 * engine waits until the session ends; watch the live voice too if that matters.
 */
internal suspend fun awaitOwnNeuralEngine(
    voiceId: String?,
    sessionRunning: StateFlow<Boolean>,
    liveVoiceId: () -> String?,
) {
    val mine = voiceId.neuralVoicePackage() ?: return
    sessionRunning.first { running -> !running || liveVoiceId().neuralVoicePackage().let { it == null || it == mine } }
}

/**
 * iPhone's chapter-audio queue: the shared queue, reading chapters straight from the EPUB file
 * (iPhone's Readium is Swift and belongs to the reader on screen), kept alive by [IosPreparationKeepAlive].
 */
@Single(binds = [AppInitializer::class, TtsChapterAudioQueue::class])
class IosTtsChapterAudioQueue(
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
    preparedChapterBackup: IosTtsPreparedChapterBackup,
    readAloudEngine: TtsReadAloudEngine,
    preparedAudio: TtsPreparedAudioStore,
    synthesizer: TtsSynthesizer,
    modelManager: TtsModelManager,
    @Provided getReaderSettingsUseCase: GetReaderSettingsUseCase,
    @Provided saveReaderSettingsUseCase: SaveReaderSettingsUseCase,
    ebookFiles: EbookFileDownloader,
    @Provided spineReader: EpubSpineReader,
    @Provided contentsFinder: EpubContentsFinder,
    @Provided chapterClaims: PreparedChapterClaims,
    keepAlive: IosPreparationKeepAlive,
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
    publicationService = HeadlessPublicationService,
    cachedEbookPath = { bookId ->
        ebookFiles.getCachedEbookPath(bookId, BookType.EBOOK) ?: ebookFiles.getCachedEbookPath(bookId, BookType.READALOUD)
    },
    chapterClaims = chapterClaims,
    chapterText = { publication ->
        // shortcut: the queue's chapterHrefs() is not suspending, so the spine is read here, on the queue's IO scope.
        EpubFileChapterText(publication.filePath.orEmpty(), spineReader).also { text -> runBlocking { text.load() } }
    },
    // RA-19: named from the file's own Contents, as a chapter asked for by hand is.
    chapterTitles = { publication ->
        // shortcut: chapterTitles() is not suspending either, so it is read here, on the queue's IO scope.
        runBlocking {
            val words = ChapterRangeWords.load()
            EpubFileChapterText(publication.filePath.orEmpty(), spineReader).chapterTitles(words::range, words::more, contentsFinder) { number -> getString(StringRes.reader_contents_section, number) }
        }
    },
    lastRunWhen = ::iosLastRunWhen,
    keepAlive = keepAlive,
)

/**
 * A publication for the queue that never opens the reader's Swift Readium: the iPhone's one
 * bridge holds the book on screen, and opening another book there would close it under the
 * reader. Only [EpubPublication.filePath] is read (by [EpubFileChapterText]).
 */
private object HeadlessPublicationService : EpubPublicationService {
    override suspend fun openPublication(
        filePath: String,
        serverId: String,
        bookUuid: String,
        bookType: BookType,
    ): AppResult<EpubPublication> {
        val bridge = EpubReaderBridgeRegistry.getBridge() ?: error("EPUB reader bridge not registered")
        return Ok(EpubPublication(bridge, serverId, bookUuid, bookType, filePath))
    }
}

/** The device's own medium date and short time, as Android's status row shows it. */
private fun iosLastRunWhen(completedAtMs: Long): String = NSDateFormatter().apply {
    dateStyle = NSDateFormatterMediumStyle
    timeStyle = NSDateFormatterShortStyle
}.stringFromDate(NSDate.dateWithTimeIntervalSince1970(completedAtMs / 1000.0))
