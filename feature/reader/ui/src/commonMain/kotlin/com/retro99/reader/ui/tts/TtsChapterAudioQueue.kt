package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import com.retro99.database.api.tts.TtsAutomaticPreparationDatabase
import com.retro99.database.api.tts.TtsAutomaticPreparationSkip
import com.retro99.database.api.tts.TtsAutomaticPreparationSummary
import com.retro99.database.api.tts.TtsDeviceVoiceChapterHistoryDatabase
import com.retro99.database.api.tts.PrepareActivityDatabase
import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.analytics.api.Analytics
import com.retro99.base.AppInitializer
import com.retro99.books.domain.PreparedChapterClaims
import com.retro99.books.domain.model.BookType
import com.retro99.server.api.prepareDeviceKind
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.tts.TtsPreparationJobDatabase
import com.retro99.reader.domain.tts.AutomaticPreparationStatus
import com.retro99.reader.domain.tts.queuedBookOnDevice
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.domain.usecase.SaveReaderSettingsUseCase
import com.retro99.reader.ui.reader.ChapterAudioQueueEntry
import com.retro99.reader.ui.reader.automaticPreparationPauses
import com.retro99.reader.ui.reader.chapterAudioQueueEntries
import com.retro99.reader.ui.reader.withAutomaticPause
import com.retro99.reader.ui.reader.normaliseTocHref
import com.retro99.reader.ui.navigator.HEADLESS_EXTRACTION_VERSION
import com.retro99.reader.ui.navigator.HeadlessChapterTrust
import com.retro99.reader.ui.navigator.headlessChapterTrust
import com.retro99.reader.ui.service.EpubPublicationService
import com.retro99.reader.ui.navigator.ChapterTextSource
import com.retro99.reader.ui.publication.EpubPublication
import com.github.michaelbull.result.get
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import org.koin.core.component.get
import org.koin.mp.KoinPlatform

internal fun automaticPreparationMustSkip(
    state: PreparedChapterState,
    preparedAutomatically: Boolean,
): Boolean = state is PreparedChapterState.OtherSettings && (state.complete || !preparedAutomatically)

/**
 * RA-62: a queued chapter's book language. A manual job takes the open reader's, as its
 * texts do, so its keys match live playback even when no book file is cached; the file is
 * read only when the reader has none. A stored job reads its own book file.
 */
internal suspend fun preparationBookLanguage(
    manual: Boolean,
    readerLanguage: () -> String?,
    fileLanguage: suspend () -> String?,
): String? = (if (manual) readerLanguage() else null) ?: fileLanguage()

/**
 * The chapter-audio queue, app-wide: it outlives the reader screen, as the one preparation
 * already does.
 *
 * Nothing here keeps the process alive. The queue is on disk, so an app kill leaves it
 * intact and [start] picks it up when the app is next opened, which is all phase B
 * promises; WorkManager is phase C.
 *
 * A job's chapter text is read from a local book file and nothing else. A queued chapter
 * never pulls a book over the network: a job is work the user asked for, not a reason to
 * spend their data.
 *
 * Open so each platform's Koin single supplies what only it has: how a book's chapters are
 * read without a reader, how a date is shown, and what keeps preparation alive.
 */
open class TtsChapterAudioQueue internal constructor(
    private val analytics: Analytics,
    private val jobs: TtsPreparationJobDatabase,
    private val history: TtsDeviceVoiceChapterHistoryDatabase,
    private val automaticPreparation: TtsAutomaticPreparationDatabase,
    private val libraryBooks: LibraryBooksDatabase,
    /** Server books' rows, for RA-42's app-start sweep: their uuids are not library books. */
    private val books: BooksDatabase,
    private val deviceFiles: DeviceFilesDatabase,
    private val activity: PrepareActivityDatabase,
    private val deviceIdentity: InstallationDeviceIdentity,
    private val backupAccount: PreparedBackupAccount,
    private val preparation: TtsChapterPreparationJob,
    private val preparedChapterBackup: TtsPreparedChapterBackupCore,
    private val readAloudEngine: TtsReadAloudEngine,
    /** Android: `TtsPreparedAudioStore.store`, which the shared expect class does not name. */
    private val preparedStore: () -> TtsPreparedStore,
    private val synthesizer: TtsSynthesizer,
    private val modelManager: TtsModelManager,
    private val getReaderSettingsUseCase: GetReaderSettingsUseCase,
    private val saveReaderSettingsUseCase: SaveReaderSettingsUseCase,
    private val publicationService: EpubPublicationService,
    /** The reader's cached copy of a book (ebook, else read-along), or null. */
    private val cachedEbookPath: (bookId: String) -> String?,
    private val chapterClaims: PreparedChapterClaims,
    /** A book's chapters without a reader on screen (Android: `AndroidHeadlessChapterText`). */
    private val chapterText: (EpubPublication) -> ChapterTextSource,
    /** Each chapter file's name from Contents, in the platform's words for a range. */
    private val chapterTitles: (EpubPublication) -> Map<String, String?>,
    /** When automatic preparation last ran, as the status row shows it. */
    private val lastRunWhen: (Long) -> String,
    keepAlive: PreparationKeepAlive,
    /** RA-26: Stop or Clear keeps automatic preparation out for the rest of this charge. */
    internal val stopHold: TtsAutomaticStopHold =
        TtsAutomaticStopHold(file = null, chargeMark = { null }, nowMs = { Clock.System.now().toEpochMilliseconds() }),
) : AppInitializer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val supertonicTermsStore: SupertonicTermsStore by lazy {
        KoinPlatform.getKoin().get()
    }

    /**
     * Whether the voice a job was frozen with can still be used. Set by the reader's
     * controller, which is the only thing that knows about installed packs and accepted
     * terms. With nothing set the gates are open and a job stands or falls on its book.
     */
    internal var voiceGate: (suspend (TtsPreparationJob) -> Pair<Boolean, Boolean>)? = null

    /**
     * The reader's own sentences for the chapter it has loaded, when it has this one
     * loaded. Set by the controller while a book is open.
     *
     * Preferred over reading the file, and not as an optimisation: for the chapter on
     * screen the reader's list *is* the answer the keys were made from, so there is nothing
     * to be in parity with. The file is read only for a chapter nobody has open — a job
     * resuming after a kill, which is the case the parity gate was about.
     */
    internal var readerChapterTexts: (suspend (TtsPreparationJob) -> List<String>?)? = null

    /**
     * Whether a reader session has this job's **book** open, whatever chapter is on screen.
     * Set by the controller while a book is open.
     *
     * Kept apart from [readerChapterTexts] because they answer different questions. That one
     * says "I can give you this chapter's sentences", which a session can only say about the
     * chapter it has loaded; this one says "the book is on this device", which it can say
     * about every chapter of it. Judging the book by the first dropped all three of "Prepare
     * next 3"'s chapters as book_deleted while the book was open in front of the user.
     */
    internal var readerHasBookOpen: ((TtsPreparationJob) -> Boolean)? = null

    /** RA-62: the open book's language when this job is of that book, else null. Set by the controller. */
    internal var readerBookLanguage: ((TtsPreparationJob) -> String?)? = null

    /** Claims across phones for automatic work (prepare-smart Part 4a). */
    private val claims = TtsAutomaticChapterClaims(
        port = chapterClaims,
        deviceId = { deviceIdentity.getOrCreate().id },
        deviceKind = { deviceIdentity.prepareDeviceKind() },
        canBackUp = { job -> preparedChapterBackup.canBackUp(job.preparedId(), job.preparedSettings().forBook(language(job))) },
        // shortcut: the claim key leaves out the book language (this lambda cannot read the book file), so a
        // French chapter's claim is released by expiry rather than after its backup; give it the language if that matters.
        relativePath = { job ->
            TtsPreparedChapterArchive().relativePath(job.identity.chapterHref, job.preparedSettings())
        },
        expiryScope = scope,
    ).also { claims ->
        preparedChapterBackup.onBackupEnded = { bookId, path -> scope.launch { claims.releaseAfterBackup(bookId, path) } }
    }

    /**
     * Automatic job ids another phone is preparing now, each with the holder's "phone" or
     * "tablet" (null when unknown). For the held queue row (Part 4b).
     */
    internal val heldAutomaticJobs: StateFlow<Map<String, String?>> = claims.held

    private val runner = TtsPreparationQueueRunner(
        jobs = jobs,
        executor = preparation.asQueueExecutor(),
        scope = scope,
        world = ::world,
        texts = ::texts,
        language = ::language,
        prepareFromCloud = ::prepareFromCloud,
        onDropped = ::logDropped,
        onAutomaticComplete = ::recordAutomaticCompletion,
        automaticCheckpoint = ::automaticCheckpoint,
        newJobId = @OptIn(ExperimentalUuidApi::class) { Uuid.random().toString() },
        claims = claims,
        stopHold = stopHold,
        bookExists = { bookId, serverId -> queuedBookOnDevice(libraryBooks, books, bookId, serverId) },
        onManualAsked = { request ->
            preparedChapterBackup.liftHoldWhenAsked(request.identity.bookId, request.identity.serverId.orEmpty())
        },
    )

    /** The queue as the sheet and the Settings row need it, in the order it runs. */
    internal val entries: Flow<List<ChapterAudioQueueEntry>> =
        combine(
            runner.queue,
            preparedChapterBackup.cloudPreparationProgress,
            preparation.state.automaticPreparationPauses(AUTO_PAUSE_SHOWN_MS),
            heldAutomaticJobs,
        ) { queue, progress, pause, held ->
            val titles = mutableMapOf<String, String?>()
            val isDownloading = { job: TtsPreparationJob ->
                progress?.id == PreparedChapterId(job.identity.bookId, job.identity.serverId, job.identity.chapterHref)
            }
            chapterAudioQueueEntries(queue, isDownloading, held) { bookId ->
                titles.getOrPut(bookId) { runCatching { libraryBooks.getLibraryBookById(bookId)?.title }.getOrNull() }
            }.withAutomaticPause(pause)
        }

    internal val jobsFlow: Flow<List<TtsPreparationJob>> = runner.queue
    internal val storageBlockedJob: Flow<TtsPreparationJob?> = runner.storageBlockedJob

    internal suspend fun retryStorageBlockedJob(jobId: String, identity: TtsPreparationJobIdentity): Boolean =
        runner.retryStorageBlockedJob(jobId, identity)

    /**
     * True while automatic work could start. It turns true again when the last chapter asked
     * for by hand is done, which is when the Worker stopped for it has to be started again.
     */
    val automaticWorkWaiting: Flow<Boolean> = runner.queue.map(::automaticPreparationWaits)

    val listeningHistoryChanges: Flow<Unit> = flow {
        history.observeAll().collect { emit(Unit) }
    }

    internal val automaticPreparationStatus: Flow<AutomaticPreparationStatus?> = flow {
        emitAll(automaticPreparation.observeSummary().map { summary -> summary?.toUiStatus() })
    }

    internal val runningChapterHref: Flow<String?> = preparation.state.map { state ->
        (state as? TtsChapterPreparationState.Running)?.chapterHref
    }

    /**
     * Whether the queue still holds anything at all. The keep-alive watches this as well as
     * the preparation state: a job that has been queued but not yet claimed is work, and a
     * service that stopped for it being "not running" was killed by Android for never
     * posting its notification.
     */
    val hasQueuedWork: Flow<Boolean> = runner.queue.map { queue ->
        queue.any { job -> job.origin == TtsPreparationJobOrigin.MANUAL }
    }

    private val keepAliveWatch = PreparationKeepAliveWatch(keepAlive, preparation.state, hasQueuedWork, scope)

    /**
     * Called once at app start. A claim marked running belongs to a process that is gone,
     * so it goes back to the queue rather than blocking it; then whatever is in the queue
     * carries on. This is what makes the queue survive an app kill without WorkManager,
     * which is phase C.
     */
    override fun initialize() {
        // RA-42: the one sweep of rows whose book left the device, once per process.
        runner.start(sweep = true)
        watchDeviceVoiceListening()
        keepAliveWatch.startIfQueued()
    }

    private var listeningWatch: Job? = null
    private val listeningLock = SynchronizedObject()

    /** One-time check for earlier listeners, then waits for the first device-voice sentence here. */
    private fun watchDeviceVoiceListening(): Unit = synchronized(listeningLock) {
        if (listeningWatch?.isActive == true) return
        listeningWatch = scope.launch {
            try {
                recordDeviceVoiceListenedHere(
                    settings = getReaderSettingsUseCase(),
                    save = { settings -> saveReaderSettingsUseCase(settings) },
                    historyRows = history.observeAll(),
                    earlierEvidence = { preparedStore().hasChapterSavedWhileListening() },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // Tried again on the next resume(), e.g. once a profile is active.
                Logger.withTag(TAG).w(error) { "Could not check device-voice listening" }
            }
        }
    }

    /**
     * Asks the queue to carry on. Called again when a reader session opens, because the app
     * can have started before a profile was active and so before there was a queue to read.
     */
    fun resume() {
        runner.start()
        watchDeviceVoiceListening()
        keepAliveWatch.startIfQueued()
    }

    /** iPhone: iOS stopped the app's work; the running chapter goes back to the queue, kept (design D2). */
    fun pauseForBackground() = runner.pause()

    /** iPhone: the app is back, or a BG task runs; the queue carries on. */
    fun resumeFromBackground() = runner.unpause()

    /** The row's Cancel while iOS has its chapter paused: the chapter is first in the queue, not running. */
    fun cancelPaused() {
        scope.launch {
            runCatching {
                runner.queue.first().firstOrNull { job -> job.origin == TtsPreparationJobOrigin.MANUAL }
                    ?.let { job -> remove(job.jobId) }
            }
        }
    }

    /** A Worker's one bounded turn; the runner and executor keep it in the Worker's scope. */
    suspend fun prepareAutomaticSlice(deadlineMillis: Long): TtsAutomaticSliceResult =
        runner.runAutomaticSlice(deadlineMillis)

    /** Whether a slice would find automatic work it may start: some waits and nothing manual is ahead. */
    suspend fun automaticWorkWaits(): Boolean = runner.automaticWorkWaits()

    suspend fun disableAutomatic() = runner.disableAutomatic()

    /** Finds eligible local chapters without opening a reader or moving reading position. */
    suspend fun refreshAutomaticQueue(deadlineMillis: Long = Long.MAX_VALUE) {
        val readerSettings = getReaderSettingsUseCase().first()
        if (!readerSettings.prepareUpcomingWhileCharging) return
        if (stopHold.holds()) return
        val now = Clock.System.now().toEpochMilliseconds()
        val selectionDeadline = minOf(deadlineMillis, now + AUTO_SELECTION_MAX_MS)
        val signedIn = backupAccount.snapshot() != null
        val recent = chooseActiveBooks(
            rows = activity.forSelection(now),
            nowMillis = now,
            ownDeviceId = deviceIdentity.getOrCreate().id,
            signedIn = signedIn,
            hasListenedWithDeviceVoice = listenedWithDeviceVoice(readerSettings, signedIn),
        )
        val savedSkips = automaticPreparation.observeSkips().first()
        val localBooks = mutableListOf<TtsAutomaticBook>()
        val templates = mutableMapOf<String, TtsPreparationJob>()
        val titlesByBook = mutableMapOf<String, Map<String, String?>>()
        val ineligibleByBook = mutableMapOf<String, MutableSet<String>>()
        val queued = jobs.queue().map { row -> row.toJob() }

        for (checkpoint in recent) {
            // Books without a local file do not use a slot; the first three that have one do.
            if (localBooks.size >= TTS_AUTOMATIC_MAX_BOOKS) break
            if (Clock.System.now().toEpochMilliseconds() >= selectionDeadline) break
            val identity = automaticJobIdentity(
                checkpoint.bookId, checkpoint.serverId.ifEmpty { null }, checkpoint.chapterHref, readerSettings,
            ) { voiceId -> runCatching { synthesizer.activeModelVersion(voiceId) }.getOrNull() }
            if (!automaticPreparationAllowed(identity.voiceId)) continue
            val voiceKind = automaticVoiceKind(identity.voiceId)
            val systemVoice = if (voiceKind == TtsPreparationVoiceKind.SYSTEM) {
                synthesizer.resolveSystemVoiceIdentity(identity.voiceId)
            } else {
                null
            }
            val template = automaticTemplate(identity, voiceKind, systemVoice)
            val availability = checkAutomaticVoice(
                template,
                synthesizer::resolveSystemVoiceIdentity,
                hasInstalledPack = { job ->
                    val installed = when (job.identity.voiceId.neuralVoicePackage()) {
                        NeuralVoicePackage.KOKORO -> modelManager.isKokoroModelDownloaded()
                        NeuralVoicePackage.SUPERTONIC -> modelManager.isSupertonicModelDownloaded()
                        NeuralVoicePackage.PIPER_SL_ARTUR -> modelManager.isPiperArturModelDownloaded()
                        // Nothing to download: the voice is there while the typed-in server is set up.
                        NeuralVoicePackage.ENDPOINT -> synthesizer.availableVoices().any { it.id == job.identity.voiceId }
                        null -> false
                    }
                    installed && job.identity.modelVersion == synthesizer.activeModelVersion(job.identity.voiceId)
                },
                hasAcceptedTerms = supertonicTermsStore::hasAcceptedCurrentTerms,
            )
            if (!availability.hasVoice || !availability.hasAcceptedTerms || !availability.systemVoiceMatches) {
                val reason = when {
                    !availability.systemVoiceMatches -> TtsPreparationDropReason.SYSTEM_VOICE_CHANGED
                    !availability.hasVoice -> TtsPreparationDropReason.VOICE_PACK_MISSING
                    else -> TtsPreparationDropReason.TERMS_NOT_ACCEPTED
                }
                Logger.withTag(TAG).i { "Automatic candidate skipped: ${reason.analyticsValue}" }
                continue
            }
            val path = cachedBookPath(template) ?: continue
            if (Clock.System.now().toEpochMilliseconds() >= selectionDeadline) break
            val publication = try {
                publicationService.openPublication(
                    filePath = path,
                    serverId = checkpoint.serverId,
                    bookUuid = checkpoint.bookId,
                    bookType = BookType.EBOOK,
                ).get()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: continue
            val reader = chapterText(publication)
            val hrefs = reader.chapterHrefs()
            if (Clock.System.now().toEpochMilliseconds() >= selectionDeadline) break
            if (hrefs.none { href -> normaliseTocHref(href) == normaliseTocHref(checkpoint.chapterHref) }) continue
            titlesByBook[checkpoint.bookId] = chapterTitles(publication)
            val settings = template.identity.toPreparedSettings().forBook(publication.language)
            val ineligible = preparedStore().readyChapterHrefs(
                checkpoint.bookId, checkpoint.serverId.ifEmpty { null }, hrefs, settings,
            ).toMutableSet()
            hrefs.forEach { href ->
                val id = PreparedChapterId(checkpoint.bookId, checkpoint.serverId.ifEmpty { null }, href)
                val localState = preparedStore().state(id, settings)
                if (localState is PreparedChapterState.OtherSettings &&
                    automaticPreparationMustSkip(localState, preparedStore().isPreparedAutomatically(id))
                ) ineligible += href
            }
            applyAutomaticSkips(savedSkips, checkpoint, automaticPreparation, ineligible)
            ineligible += handQueuedChapterHrefs(queued, checkpoint)
            templates[checkpoint.bookId] = template
            localBooks += TtsAutomaticBook(checkpoint.bookId, hrefs, ineligible)
            ineligibleByBook[checkpoint.bookId] = ineligible
        }

        val requests = mutableListOf<TtsPreparationRequest>()
        val tried = mutableSetOf<Pair<String, String>>()
        val selectedPerBook = mutableMapOf<String, Int>()
        val systemVoiceUnavailableBooks = mutableSetOf<String>()
        var choiceLogged = false
        while (Clock.System.now().toEpochMilliseconds() < selectionDeadline) {
            val candidates = chooseAutomaticChapterCandidates(
                activeBooks = recent,
                books = localBooks.map { book -> book.copy(ineligibleHrefs = ineligibleByBook[book.bookId].orEmpty()) },
                nowMillis = now,
                systemVoiceIdentity = null,
            )
            if (!choiceLogged) {
                choiceLogged = true
                Logger.withTag(TAG).i { "automatic choice: " + candidates.distinctBy { it.bookId }.joinToString { "${it.bookId} ahead=${it.ahead}" } }
            }
            val fresh = candidates.filter { candidate ->
                (candidate.bookId to candidate.href) !in tried && (selectedPerBook[candidate.bookId] ?: 0) < candidate.ahead
            }
            if (fresh.isEmpty()) break
            for (candidate in fresh) {
                if (Clock.System.now().toEpochMilliseconds() >= selectionDeadline) break
                tried += candidate.bookId to candidate.href
                val template = templates[candidate.bookId] ?: continue
                if (candidate.bookId in systemVoiceUnavailableBooks) continue
                val candidateJob = template.copy(
                    identity = template.identity.copy(chapterHref = candidate.href),
                    chapterTitle = titlesByBook[candidate.bookId]?.get(candidate.href),
                )
                if (texts(candidateJob).isEmpty()) {
                    ineligibleByBook[candidate.bookId]?.add(candidate.href)
                    Logger.withTag(TAG).i { "Automatic candidate skipped: ${TtsPreparationDropReason.CHAPTER_TEXT_UNAVAILABLE.analyticsValue}" }
                    continue
                }
                val systemVoice = if (template.voiceKind == TtsPreparationVoiceKind.SYSTEM) {
                    synthesizer.resolveSystemVoiceIdentity(template.identity.voiceId) ?: run {
                        systemVoiceUnavailableBooks += candidate.bookId
                        Logger.withTag(TAG).i { "Automatic candidate skipped: ${TtsPreparationDropReason.SYSTEM_VOICE_CHANGED.analyticsValue}" }
                        continue
                    }
                } else {
                    null
                }
                requests += TtsPreparationRequest(
                    identity = candidateJob.identity,
                    chapterTitle = candidateJob.chapterTitle,
                    voiceKind = template.voiceKind,
                    startSentenceIndex = 0,
                    origin = TtsPreparationJobOrigin.AUTOMATIC,
                    systemVoiceIdentity = systemVoice,
                )
                selectedPerBook[candidate.bookId] = (selectedPerBook[candidate.bookId] ?: 0) + 1
            }
        }

        val desired = requests.mapTo(hashSetOf()) { request -> request.identity }
        jobs.queue().map { row -> row.toJob() }
            .filter { job -> job.origin == TtsPreparationJobOrigin.AUTOMATIC && job.identity !in desired }
            .forEach { job -> runner.remove(job.jobId) }
        for (request in requests) {
            if (runner.request(request) == TtsPreparationQueueAdmission.QUEUE_FULL) break
        }
    }

    /** M4B: a book's chapters read without a reader; null when the book is not on this phone or cannot be opened. */
    internal suspend fun openBookText(bookId: String, serverId: String?): M4bBookText? {
        val path = preparationBookFilePath(
            runCatching { cachedEbookPath(bookId) }.getOrNull(),
            runCatching { deviceFiles.getDeviceFiles(bookId) }.getOrDefault(emptyList()),
        ) ?: return null
        val publication = runCatching {
            publicationService.openPublication(path, serverId.orEmpty(), bookId, BookType.EBOOK).get()
        }.getOrNull() ?: return null
        val reader = chapterText(publication)
        return M4bBookText(
            hrefs = reader.chapterHrefs(),
            titles = chapterTitles(publication),
            language = publication.language,
            texts = { href -> reader.sentenceTexts(normaliseTocHref(href)) },
        )
    }

    /** M4B: the voice, rate and pitch the reader has selected, as chapter audio is prepared for them. */
    internal suspend fun m4bVoice(language: String?): Pair<PreparedVoiceSettings, String?> {
        val settings = getReaderSettingsUseCase().first()
        val prepared = automaticJobIdentity("", null, "", settings) { voiceId -> runCatching { synthesizer.activeModelVersion(voiceId) }.getOrNull() }
            .toPreparedSettings().forBook(language)
        return prepared to (synthesizer.availableVoices().firstOrNull { it.id == settings.ttsVoiceId } ?: synthesizer.defaultVoice())?.name
    }

    /** M4B: takes the manual jobs the audiobook job queued for [hrefs] out of the queue and stops the one running. */
    internal suspend fun m4bCancel(bookId: String, hrefs: Set<String>) {
        jobs.queue().map { row -> row.toJob() }
            .filter { job -> job.origin == TtsPreparationJobOrigin.MANUAL && job.identity.bookId == bookId && job.identity.chapterHref in hrefs }
            .forEach { job -> runner.remove(job.jobId) }
        if ((preparation.state.value as? TtsChapterPreparationState.Running)?.bookId == bookId) preparation.cancel()
    }

    /** M4B: whether a read-aloud voice can speak right now (one is installed and chosen or defaulted). */
    internal fun m4bVoiceReady(): Boolean = synthesizer.availableVoices().isNotEmpty()

    internal fun m4bSpeed() = preparation.measuredSpeed()

    internal fun m4bState(id: PreparedChapterId, settings: PreparedVoiceSettings) = preparedStore().state(id, settings)

    /** M4B: the chapter's sentence files in reading order once it is ready; null when it is not. */
    internal fun m4bFiles(id: PreparedChapterId, settings: PreparedVoiceSettings): List<PreparedSentenceAudio>? {
        if (preparedStore().state(id, settings) !is PreparedChapterState.Ready) return null
        val manifest = preparedStore().playableChapter(id) ?: return null
        return manifest.sentences.map { entry -> preparedStore().lookup(id, entry.key) ?: return null }
    }

    /**
     * M4B: queues the chapter as a manual job in the selected voice and waits until its audio is ready. False
     * when the job went away without the audio (text missing, voice gone): that chapter has no audio.
     */
    internal suspend fun prepareForM4b(bookId: String, serverId: String?, href: String, title: String?, language: String?): Boolean {
        val settings = getReaderSettingsUseCase().first()
        val identity = automaticJobIdentity(bookId, serverId, href, settings) { voiceId -> runCatching { synthesizer.activeModelVersion(voiceId) }.getOrNull() }
        val prepared = identity.toPreparedSettings().forBook(language)
        val id = PreparedChapterId(bookId, serverId, href)
        if (preparedStore().state(id, prepared) is PreparedChapterState.Ready) return true
        val voiceKind = automaticVoiceKind(identity.voiceId)
        val systemVoice = if (voiceKind == TtsPreparationVoiceKind.SYSTEM) synthesizer.resolveSystemVoiceIdentity(identity.voiceId) else null
        request(TtsPreparationRequest(identity, title, voiceKind, 0, TtsPreparationJobOrigin.MANUAL, systemVoice))
        while (true) {
            kotlinx.coroutines.delay(M4B_POLL_MS)
            if (preparedStore().state(id, prepared) is PreparedChapterState.Ready) return true
            if (jobs.queue().none { row -> row.toJob().identity == identity }) {
                return preparedStore().state(id, prepared) is PreparedChapterState.Ready
            }
        }
    }

    internal suspend fun request(request: TtsPreparationRequest): TtsPreparationQueueAdmission =
        if (request.origin == TtsPreparationJobOrigin.MANUAL) {
            automaticPreparation.clearSuppression(
                request.identity.bookId, request.identity.serverId, request.identity.chapterHref,
            )
            runner.request(request).also { admission ->
                // The keep-alive only keeps the process alive and shows the progress; the work
                // runs in the app-wide job, and the queue decides which chapter that is.
                if (admission == TtsPreparationQueueAdmission.QUEUED) keepAliveWatch.start()
            }
        } else {
            runner.request(request)
        }

    private suspend fun prepareFromCloud(job: TtsPreparationJob, texts: List<String>): Boolean {
        val id = PreparedChapterId(job.identity.bookId, job.identity.serverId, job.identity.chapterHref)
        val language = language(job)
        val settings = PreparedVoiceSettings(
            voiceId = job.identity.voiceId,
            modelVersion = job.identity.modelVersion,
            rate = job.identity.rateHundredths / 100f,
            pitch = job.identity.pitchHundredths / 100f,
        ).forBook(language)
        if (job.origin == TtsPreparationJobOrigin.AUTOMATIC &&
            preparedStore().state(id, settings) is PreparedChapterState.Partial &&
            !preparedStore().isPreparedAutomatically(id)
        ) return false
        val (checkpointHref, distance) = if (job.origin == TtsPreparationJobOrigin.AUTOMATIC) {
            automaticCheckpoint(job)
        } else {
            job.identity.chapterHref to 0
        }
        return preparedChapterBackup.prepareFromCloud(
            id = id,
            settings = settings,
            keys = texts.map { text -> preparation.key(text, settings, language) },
            automatic = job.origin == TtsPreparationJobOrigin.AUTOMATIC,
            distanceFromCheckpoint = distance,
            checkpointHref = checkpointHref,
        ) {
            val active = preparation.state.value as? TtsChapterPreparationState.Running
            val voiceStillMatches = job.origin != TtsPreparationJobOrigin.AUTOMATIC ||
                preparationJobDrop(job, world(job)) == null
            voiceStillMatches && jobs.get(job.jobId) != null &&
                (active == null || !active.isFor(id.bookId, id.chapterHref)) &&
                !readAloudEngine.isChapterActive(id)
        }
    }

    /** The ×: takes the row out and never holds automatic preparation (RA-26). */
    suspend fun remove(jobId: String): Boolean {
        val job = jobs.get(jobId)?.toJob() ?: return false
        suppressRemovedAutomatic(job)
        return runner.remove(jobId)
    }

    /** The running row's Stop: takes it out and holds automatic preparation (RA-26). */
    suspend fun stop(jobId: String) {
        val job = jobs.get(jobId)?.toJob() ?: return
        suppressRemovedAutomatic(job)
        runner.stop(jobId)
    }

    /** The reader's Stop: holds automatic preparation when it stops a running row. */
    fun cancelActive() {
        scope.launch {
            runCatching { stopRunningPreparation(jobs, ::suppressRemovedAutomatic, runner::stop) }
        }
    }

    /**
     * RA-26: the preparing notification's Cancel is the queue's Stop, so it holds automatic
     * preparation too. A preparation the queue is not running is cancelled as before.
     */
    fun cancelFromNotification() {
        scope.launch {
            runCatching { cancelPreparationFromNotification(jobs, runner, ::suppressRemovedAutomatic, preparation::cancel) }
        }
    }

    suspend fun clear() {
        jobs.queue().map { row -> row.toJob() }
            .filter { job -> job.origin == TtsPreparationJobOrigin.AUTOMATIC }
            .forEach { job -> suppressRemovedAutomatic(job) }
        runner.clear()
    }

    suspend fun removeBook(bookId: String) = runner.removeBook(bookId)

    /** The own voice was deleted: nothing queued or running may go on in it. */
    suspend fun removeVoice(voiceId: String) = runner.removeVoice(voiceId)

    /**
     * RA-42: the book is leaving the device. Its rows go and a run of it is cancelled (a
     * cancel, not a failure), and this returns once that run has stopped, so its files can
     * go without a run still writing or failing on them.
     */
    suspend fun forgetBook(bookId: String) {
        runner.removeBook(bookId)
        awaitBookRunEnded(preparation.state, bookId)
    }

    /**
     * RA-42: the book is about to leave the device. A run of it stops (a cancel) and its rows
     * stay until [forgetBook] once it has gone, or [keepBook] if the delete failed. Returns
     * once the run has stopped, or after the wait; a run still going then writes nothing more
     * for the book once its audio is deleted (TtsPreparedChapterWriteCoordinator).
     */
    suspend fun holdBook(bookId: String) {
        runner.holdBook(bookId)
        awaitBookRunEnded(preparation.state, bookId)
    }

    /** The book stayed: its chapters prepare again. */
    fun keepBook(bookId: String) = runner.releaseBook(bookId)

    private suspend fun world(job: TtsPreparationJob): TtsPreparationJobWorld {
        val voice = if (job.origin == TtsPreparationJobOrigin.AUTOMATIC) {
            checkAutomaticVoice(
                job = job,
                resolveSystemVoice = synthesizer::resolveSystemVoiceIdentity,
                hasInstalledPack = { candidate ->
                    // The speech server's voice is never installed for an automatic job (second guard behind refreshAutomaticQueue's).
                    val installed = automaticPackInstalled(
                        candidate.identity.voiceId.neuralVoicePackage(),
                        modelManager::isKokoroModelDownloaded,
                        modelManager::isSupertonicModelDownloaded,
                        modelManager::isPiperArturModelDownloaded,
                    )
                    installed && candidate.identity.modelVersion == synthesizer.activeModelVersion(candidate.identity.voiceId)
                },
                hasAcceptedTerms = supertonicTermsStore::hasAcceptedCurrentTerms,
            )
        } else {
            val (hasVoice, hasTerms) = voiceGate?.invoke(job) ?: (true to true)
            TtsAutomaticVoiceAvailability(hasVoice, hasTerms, systemVoiceMatches = true)
        }
        val automaticPreparedState = if (job.origin == TtsPreparationJobOrigin.AUTOMATIC) {
            val id = PreparedChapterId(job.identity.bookId, job.identity.serverId, job.identity.chapterHref)
            preparedStore().state(id, job.identity.toPreparedSettings().forBook(language(job)))
        } else {
            PreparedChapterState.NotPrepared
        }
        val isAutomatic = job.origin == TtsPreparationJobOrigin.AUTOMATIC
        return preparationJobWorld(
            hasCachedBook = cachedBookPath(job) != null,
            canReaderServeChapter = !isAutomatic && runCatching { readerChapterTexts?.invoke(job) }
                .getOrNull()?.isNotEmpty() == true,
            hasVoice = voice.hasVoice,
            hasAcceptedTerms = voice.hasAcceptedTerms,
            readerHasBookOpen = !isAutomatic && runCatching { readerHasBookOpen?.invoke(job) }.getOrNull() == true,
        ).copy(
            systemVoiceMatches = voice.systemVoiceMatches,
            chapterAlreadyReady = automaticPreparedState is PreparedChapterState.Ready &&
                !preparedStore().isPreparedWhileCharging(
                    PreparedChapterId(job.identity.bookId, job.identity.serverId, job.identity.chapterHref),
                ),
            protectsUserAudio = automaticPreparedState is PreparedChapterState.OtherSettings &&
                !preparedStore().isPreparedAutomatically(
                    PreparedChapterId(job.identity.bookId, job.identity.serverId, job.identity.chapterHref),
                ),
        )
    }

    private suspend fun suppressRemovedAutomatic(job: TtsPreparationJob) =
        suppressAutomaticJob(job, automaticPreparation, visibleActivity(), Clock.System.now().toEpochMilliseconds())

    private suspend fun automaticCheckpoint(job: TtsPreparationJob): Pair<String, Int> {
        val current = currentChapterOf(visibleActivity(), job.identity.bookId)
            ?: return job.identity.chapterHref to 0
        val path = cachedBookPath(job) ?: return current to 0
        val publication = try {
            publicationService.openPublication(
                filePath = path,
                serverId = job.identity.serverId.orEmpty(),
                bookUuid = job.identity.bookId,
                bookType = BookType.EBOOK,
            ).get()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return current to 0
        }
        if (publication == null) return current to 0
        val hrefs = chapterText(publication).chapterHrefs()
        val from = hrefs.indexOfFirst { href -> normaliseTocHref(href) == normaliseTocHref(current) }
        val to = hrefs.indexOfFirst { href -> normaliseTocHref(href) == job.identity.chapterHref }
        return current to if (from >= 0 && to >= from) to - from else 0
    }

    private suspend fun recordAutomaticCompletion(job: TtsPreparationJob, fromCloud: Boolean) {
        val completedAt = Clock.System.now().toEpochMilliseconds()
        automaticPreparation.recordSuccessfulChapter(
            completedAtMs = completedAt,
            localNightKey = automaticPreparationNightKey(completedAt),
            bookId = job.identity.bookId,
            fromCloud = fromCloud,
        )
    }

    private suspend fun TtsAutomaticPreparationSummary.toUiStatus(): AutomaticPreparationStatus =
        AutomaticPreparationStatus(
            completedAtMs = completedAtMs,
            localNightKey = localNightKey,
            chapterCount = chapterCount,
            bookTitle = bookId?.let { id -> runCatching { libraryBooks.getLibraryBookById(id)?.title }.getOrNull() },
            isLastNight = isAutomaticCompletionLastNight(completedAtMs, Clock.System.now().toEpochMilliseconds()),
            lastRunWhen = lastRunWhen(completedAtMs),
            cloudCount = cloudCount,
            otherDeviceKind = if (cloudCount == 0) null else runCatching {
                otherDeviceKind(activity.getAll(), deviceIdentity.getOrCreate().id)
            }.getOrNull(),
        )

    /** This phone's activity, and other phones' only while a cloud link is active. */
    private suspend fun visibleActivity() = visiblePrepareActivity(
        activity.getAll(), deviceIdentity.getOrCreate().id, signedIn = backupAccount.snapshot() != null,
    )

    private fun automaticTemplate(
        identity: TtsPreparationJobIdentity,
        voiceKind: TtsPreparationVoiceKind,
        systemVoice: TtsSystemVoiceIdentity?,
    ) = TtsPreparationJob(
        jobId = "automatic-candidate",
        identity = identity,
        chapterTitle = null,
        voiceKind = voiceKind,
        startSentenceIndex = 0,
        origin = TtsPreparationJobOrigin.AUTOMATIC,
        sequence = 0,
        status = TtsPreparationJobStatus.QUEUED,
        attemptCount = 0,
        extractionVersion = HEADLESS_EXTRACTION_VERSION,
        systemVoiceIdentity = systemVoice,
    )

    private fun TtsPreparationJobIdentity.toPreparedSettings() = PreparedVoiceSettings(
        voiceId = voiceId,
        modelVersion = modelVersion,
        rate = rateHundredths / 100f,
        pitch = pitchHundredths / 100f,
    )

    /**
     * The chapter's sentences, or nothing. Nothing means the job is dropped rather than
     * retried for ever: a book that is not on this phone, a resource that cannot be read,
     * or a chapter the parity gate did not clear.
     */
    private suspend fun texts(job: TtsPreparationJob): List<String> {
        // What the voice is given, so the audio is made and found by the book's pronunciation fixes too,
        // those of its series included even when the book was never opened.
        SpokenTexts.prepare(job.identity.serverId, job.identity.bookId)
        return rawTexts(job).map { text -> SpokenTexts.spoken(job.identity.bookId, text) }
    }

    private suspend fun rawTexts(job: TtsPreparationJob): List<String> {
        (if (job.origin == TtsPreparationJobOrigin.MANUAL) {
            runCatching { readerChapterTexts?.invoke(job) }.getOrNull()
        } else {
            null
        })
            ?.takeIf { texts -> texts.isNotEmpty() }
            ?.let { texts -> return texts }
        val path = cachedBookPath(job) ?: return emptyList()
        val publication = runCatching {
            publicationService.openPublication(
                filePath = path,
                serverId = job.identity.serverId.orEmpty(),
                bookUuid = job.identity.bookId,
                bookType = BookType.EBOOK,
            ).get()
        }.getOrNull() ?: return emptyList()

        val reader = chapterText(publication)
        val href = normaliseTocHref(job.identity.chapterHref)
        val xhtml = reader.chapterSource(href) ?: return emptyList()
        // The gate's one remaining shape: a document that is not well-formed XML, which the
        // reader cannot read either, so audio prepared for it could never be played. See
        // HeadlessChapterTrust.
        val trust = headlessChapterTrust(xhtml)
        if (trust != HeadlessChapterTrust.TRUSTED) {
            Logger.withTag(TAG).w { "A queued chapter was refused: $trust" }
            return emptyList()
        }
        return reader.sentenceTexts(href)
    }

    /**
     * The job's book language, null when unknown. Not kept between calls: a stored job opens
     * its book file again here, which costs little next to preparing a chapter, and a book
     * replaced on the phone is never answered with its old language.
     */
    private suspend fun language(job: TtsPreparationJob): String? = preparationBookLanguage(
        manual = job.origin == TtsPreparationJobOrigin.MANUAL,
        readerLanguage = { runCatching { readerBookLanguage?.invoke(job) }.getOrNull() },
        fileLanguage = {
            cachedBookPath(job)?.let { path ->
                runCatching {
                    publicationService.openPublication(
                        filePath = path,
                        serverId = job.identity.serverId.orEmpty(),
                        bookUuid = job.identity.bookId,
                        bookType = BookType.EBOOK,
                    ).get()
                }.getOrNull()?.language
            }
        },
    )

    private suspend fun cachedBookPath(job: TtsPreparationJob): String? {
        val readerCachePath = runCatching { cachedEbookPath(job.identity.bookId) }.getOrNull()
        val libraryFiles = runCatching { deviceFiles.getDeviceFiles(job.identity.bookId) }
            .getOrDefault(emptyList())
        return preparationBookFilePath(readerCachePath, libraryFiles)
    }

    /** The reason, and nothing that names a book or a chapter. */
    private fun logDropped(job: TtsPreparationJob, reason: TtsPreparationDropReason) {
        Logger.withTag(TAG).i { "Dropped a queued chapter: ${reason.analyticsValue}" }
    }

    private companion object {
        const val TAG = "TtsChapterAudioQueue"
        const val AUTO_SELECTION_MAX_MS = 30_000L
        /** Longer than the gap between two slices measured on the emulator and the Samsung. */
        const val AUTO_PAUSE_SHOWN_MS = 20_000L
    }
}

/**
 * RA-26: the preparing notification's Cancel. An automatic chapter stops like the queue's
 * Stop and holds charging-time preparation; a chapter asked for by hand leaves the queue
 * without the hold; a preparation the queue is not running is cancelled as before.
 */
internal suspend fun cancelPreparationFromNotification(
    jobs: TtsPreparationJobDatabase,
    runner: TtsPreparationQueueRunner,
    suppress: suspend (TtsPreparationJob) -> Unit,
    cancelPreparation: () -> Unit,
) {
    val running = jobs.queue().firstOrNull { row -> row.status == TtsPreparationJobStatus.RUNNING.storedValue }
    when {
        running == null -> cancelPreparation()
        running.origin == TtsPreparationJobOrigin.AUTOMATIC.storedValue -> stopRunningPreparation(jobs, suppress, runner::stop, running.jobId)
        else -> runner.remove(running.jobId)
    }
}

/** The reader's Stop: the running job leaves the queue. False when none was running. */
internal suspend fun stopRunningPreparation(
    jobs: TtsPreparationJobDatabase,
    suppress: suspend (TtsPreparationJob) -> Unit,
    remove: suspend (String) -> Unit,
    onlyJobId: String? = null,
): Boolean {
    // [onlyJobId]: the row the caller already read; a later job is not stopped in its place.
    val row = jobs.queue().firstOrNull { row ->
        row.status == TtsPreparationJobStatus.RUNNING.storedValue && (onlyJobId == null || row.jobId == onlyJobId)
    } ?: return false
    // A stopped automatic chapter stays away like a removed one.
    runCatching { suppress(row.toJob()) }
    remove(row.jobId)
    return true
}

/** Keeps a removed or stopped automatic chapter out until a newer chapter entry in its book. */
internal suspend fun suppressAutomaticJob(
    job: TtsPreparationJob,
    automaticPreparation: TtsAutomaticPreparationDatabase,
    visibleActivity: List<PrepareActivityEntity>,
    nowMs: Long,
) {
    if (job.origin != TtsPreparationJobOrigin.AUTOMATIC) return
    automaticPreparation.suppress(
        TtsAutomaticPreparationSkip(
            bookId = job.identity.bookId,
            serverId = job.identity.serverId.orEmpty(),
            chapterHref = job.identity.chapterHref,
            checkpointAtMs = automaticSuppressionCheckpoint(visibleActivity, job.identity.bookId, nowMs),
        ),
    )
}

/** Adds [book]'s still-suppressed chapters to [ineligible]; clears the ones a newer entry lifted. */
internal suspend fun applyAutomaticSkips(
    savedSkips: List<TtsAutomaticPreparationSkip>,
    book: TtsActiveBook,
    automaticPreparation: TtsAutomaticPreparationDatabase,
    ineligible: MutableSet<String>,
) {
    savedSkips.filter { skip ->
        skip.bookId == book.bookId && skip.serverId == book.serverId
    }.forEach { skip ->
        // Lifted by a newer chapter entry in the book, not by page turns (plan, "Not answered" 5).
        if (book.latestEntryAtMs > skip.checkpointAtMs) {
            automaticPreparation.clearSuppression(skip.bookId, skip.serverId, skip.chapterHref)
        } else if (shouldSuppressAutomaticCandidate(book.latestEntryAtMs, skip.checkpointAtMs)) {
            ineligible += skip.chapterHref
        }
    }
}

/** [book]'s chapters queued by hand: they are prepared anyway, so they take none of its automatic slots. */
internal fun handQueuedChapterHrefs(queue: List<TtsPreparationJob>, book: TtsActiveBook): List<String> = queue
    .filter { job ->
        job.origin == TtsPreparationJobOrigin.MANUAL &&
            job.identity.bookId == book.bookId && job.identity.serverId.orEmpty() == book.serverId
    }
    .map { job -> job.identity.chapterHref }

internal fun preparationBookFilePath(
    readerCachePath: String?,
    deviceFiles: List<DeviceFileEntity>,
): String? = readerCachePath
    ?: deviceFiles.firstOrNull { file -> file.mediaType == BookType.EBOOK.value }?.filePath
    ?: deviceFiles.firstOrNull { file -> file.mediaType == BookType.READALOUD.value }?.filePath

private fun TtsPreparationJob.preparedId() =
    PreparedChapterId(identity.bookId, identity.serverId, identity.chapterHref)

private fun TtsPreparationJob.preparedSettings() = PreparedVoiceSettings(
    voiceId = identity.voiceId,
    modelVersion = identity.modelVersion,
    rate = identity.rateHundredths / 100f,
    pitch = identity.pitchHundredths / 100f,
)

private const val M4B_POLL_MS = 2_000L

/** M4B: a book opened without a reader. [texts] gives a chapter's sentences. */
internal class M4bBookText(
    val hrefs: List<String>,
    val titles: Map<String, String?>,
    val language: String?,
    val texts: suspend (String) -> List<String>,
)
