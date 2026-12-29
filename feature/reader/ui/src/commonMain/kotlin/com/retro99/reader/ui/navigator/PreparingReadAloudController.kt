package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.reader.PreparedChapterDownloadState
import com.retro99.reader.ui.reader.VoicePackDownloadStart
import com.retro99.reader.ui.reader.preparedChapterDownloadStart
import com.retro99.reader.ui.reader.DropboxAccess
import com.retro99.reader.ui.reader.DropboxChapterInputs
import com.retro99.reader.ui.reader.DropboxSheetUi
import com.retro99.reader.ui.reader.dropboxChapterInputsFor
import com.retro99.reader.ui.reader.dropboxOfferWhenConnected
import com.retro99.reader.ui.reader.hasChapterPreparedHere
import com.retro99.reader.ui.reader.dropboxBookCard
import com.retro99.reader.ui.reader.dropboxShareOffer
import com.retro99.reader.ui.reader.dropboxTurnOn
import com.retro99.reader.ui.tts.DropboxPreparedOffer
import com.retro99.reader.ui.tts.dropboxBookAudioInputs
import com.retro99.reader.ui.reader.DropboxAccessInfo
import kotlinx.coroutines.flow.emitAll
import co.touchlab.kermit.Logger
import com.retro99.analytics.api.Analytics
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.reader.ui.reader.ChapterAudioQueueEntry
import com.retro99.reader.ui.reader.PreparedChapterCloudDownloadProgress
import com.retro99.reader.ui.reader.PreparedChapterCloudInputs
import com.retro99.reader.ui.reader.PreparedChapterMeasured
import com.retro99.reader.ui.reader.PreparedChapterQueue
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.reader.PreparedChapterStatus
import com.retro99.reader.ui.reader.PreparedChapterText
import com.retro99.reader.ui.reader.PreparedChapterVoice
import com.retro99.reader.ui.reader.contentsChapterStatuses
import com.retro99.reader.ui.reader.canOfferPreparation
import com.retro99.reader.ui.reader.chapterAfter
import com.retro99.reader.ui.reader.normaliseTocHref
import com.retro99.reader.ui.reader.preparedChapterLabel
import com.retro99.reader.ui.reader.preparedChapterVoice
import com.retro99.reader.ui.reader.readPreparedChapterText
import com.retro99.reader.ui.tts.PreparationPause
import com.retro99.reader.ui.tts.PreparationPauseState
import com.retro99.reader.ui.tts.PreparedChapterId
import com.retro99.reader.ui.tts.PreparedChapterState
import com.retro99.reader.ui.tts.PreparedVoiceSettings
import com.retro99.reader.ui.tts.SupertonicTermsStore
import com.retro99.reader.ui.tts.TtsChapterAudioQueue
import com.retro99.reader.ui.tts.TtsChapterPreparationJob
import com.retro99.reader.ui.tts.TtsChapterPreparationRequest
import com.retro99.reader.ui.tts.chosenVoiceAnswerForMoved
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparationJobIdentity
import com.retro99.reader.ui.tts.TtsPreparationJobOrigin
import com.retro99.reader.ui.tts.TtsPreparationJobStatus
import com.retro99.reader.ui.tts.TtsPreparationQueueAdmission
import com.retro99.reader.ui.tts.TtsPreparationRequest
import com.retro99.reader.ui.tts.TtsPreparationVoiceKind
import com.retro99.reader.ui.tts.TtsPreparedChapterArchive
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import com.retro99.reader.ui.tts.TtsPreparedChapterBackupCore
import com.retro99.reader.ui.tts.TtsPreparedStore
import com.retro99.reader.ui.tts.TtsPreviewPlayback
import com.retro99.reader.ui.tts.WordAudioInterruption
import com.retro99.reader.ui.tts.WordAudioSource
import com.retro99.reader.ui.tts.WordPlayer
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSpeechRate
import com.retro99.reader.ui.tts.TtsSynthesisUnderrunRecord
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.deletePreparedChapterAudio
import com.retro99.reader.ui.tts.isAutomaticCompletionLastNight
import com.retro99.reader.ui.tts.neuralVoicePackage
import com.retro99.reader.ui.tts.preparationCancelReaches
import com.retro99.reader.ui.tts.preparedChapterQueueFor
import com.retro99.reader.ui.tts.PreparationVoiceFollower
import com.retro99.reader.ui.tts.followChosenVoice
import com.retro99.reader.ui.tts.preparationJobsToFollowVoice
import com.retro99.reader.ui.tts.moveBookPreparationToVoice
import com.retro99.reader.ui.tts.preparationStartIndex
import com.retro99.reader.ui.tts.preparedAudioTriggers
import com.retro99.reader.ui.tts.preparedChapterSettingsForContinue
import com.retro99.reader.ui.tts.savedVoiceCanContinue
import com.retro99.reader.ui.tts.preparedChapterSettingsForOperations
import com.retro99.reader.ui.tts.preparedChapterSlowVoice
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Read aloud that also prepares chapters: the shared [ReadAloudController] plus everything the
 * Prepare row, the queue and Contents need from the app-wide queue, preparation job, store and
 * backup. Android and iPhone both build on it; each supplies only what it alone has.
 */
abstract class PreparingReadAloudController internal constructor(
    analytics: Analytics,
    book: ReadAloudBook,
    private val epubPublication: EpubPublication,
    private val bookController: BookController,
    private val engine: TtsReadAloudEngine,
    private val synthesizer: TtsSynthesizer,
    voicePacks: VoicePackSource,
    platform: ReadAloudPlatform,
    preparationStateHolder: TtsVoicePreparationStateHolder,
    previewPlayer: TtsPreviewPlayback,
    wordAudioSource: WordAudioSource,
    wordPlayer: WordPlayer,
    otherWordInterruptions: List<WordAudioInterruption>,
    private val supertonicTermsStore: SupertonicTermsStore,
    getReaderSettingsUseCase: GetReaderSettingsUseCase,
    /** Where live playback's waits for synthesis are counted; design decision 3. */
    private val synthesisUnderruns: TtsSynthesisUnderrunRecord,
    private val chapterPreparationJob: TtsChapterPreparationJob,
    private val audioQueue: TtsChapterAudioQueue,
    /** The platform's `TtsPreparedAudioStore.store`, which the shared expect class does not name. */
    private val preparedStore: () -> TtsPreparedStore,
    private val preparedChapterBackup: TtsPreparedChapterBackupCore,
    /** Chapter text with no reader on screen, for chapters queued from Contents. */
    protected val chapterText: ChapterTextSource,
    /** Contents' words for a file of several entries (the designer's answer 6). */
    private val chapterRange: (first: String, last: String) -> String,
    private val chapterRangeMore: (first: String, count: Int) -> String,
    private val pauseState: PreparationPauseState,
    /** Android: the notification permission the foreground service needs. */
    private val ensurePreparationAllowed: suspend () -> Boolean,
) : ReadAloudController(
    analytics = analytics,
    book = book,
    bookController = bookController,
    engine = engine,
    synthesizer = synthesizer,
    voicePacks = voicePacks,
    platform = platform,
    preparationStateHolder = preparationStateHolder,
    previewPlayer = previewPlayer,
    wordAudioSource = wordAudioSource,
    wordPlayer = wordPlayer,
    otherWordInterruptions = otherWordInterruptions,
    supertonicTermsStore = supertonicTermsStore,
    getReaderSettingsUseCase = getReaderSettingsUseCase,
) {

    override val preparationPause: Flow<PreparationPause> = pauseState.pause

    override val canPrepareChapters: Boolean get() = true

    private val voiceFollower by lazy { PreparationVoiceFollower(controllerScope, VOICE_FOLLOW_SETTLE_MS) { followChosenVoiceNow() } }

    override fun onVoiceSettingsChanged() = voiceFollower.changed()

    /**
     * QA-BUG-2495: a chapter being prepared by hand is prepared in the voice used now. A voice the
     * phone cannot use yet leaves the job as it is, and nothing is asked when no job is in another voice.
     */
    private suspend fun followChosenVoiceNow() {
        val settings = preparedVoiceSettings()
        val chosen = preparedChapterIdentity("", settings)
        val queue = audioQueue.jobsFlow.first()
        if (!controllerScope.isActive) return // the book was closed while we waited
        if (preparationJobsToFollowVoice(queue, epubPublication.bookUuid, chosen).isEmpty()) return
        if (voiceRefusal(settings) != null) return // never a permission prompt from the background
        registerWithQueue()
        if (!controllerScope.isActive) return
        val moved = followChosenVoice(
            queue = queue,
            bookId = epubPublication.bookUuid,
            chosen = chosen,
            voiceKind = preparationVoiceKind(settings),
            remove = audioQueue::remove,
            request = audioQueue::request,
        )
        Logger.withTag("TtsChapterPreparation").i { "Voice changed: voice=${settings.voiceId} moved=${moved.size}" }
        refreshPreparedAudio()
    }

    override val chapterPreparation: Flow<TtsChapterPreparationState> = chapterPreparationJob.state

    /**
     * Re-read whenever the one preparation moves or the voice, speed or pitch changes: the
     * store is a few small files, and nothing else can change what is prepared for a chapter.
     */
    override fun tableOfContents(): List<TocItemUiModel> = epubPublication.tableOfContents

    override fun preparedChapterAudio(chapterHref: String): Flow<TtsPreparedChapterAudio> =
        preparedAudioTriggers(chapterPreparationJob.state, preparedAudioRevision, preparedChapterBackup.settled, preparedChapterBackup.storeChanges)
            .map { withContext(Dispatchers.IO) { readPreparedChapterAudio(chapterHref) } }

    /**
     * Counts the chapter on screen for the row's estimate. Read-aloud's loaded sentences
     * are counted where they are; otherwise the page is read and only its counts are kept.
     * Nothing here assigns [sentences], touches the engine or starts a service.
     */
    override fun preparedChapterText(chapterHref: String): Flow<PreparedChapterText?> = flow {
        emit(null)
        withTimeoutOrNull(READ_ALOUD_CHAPTER_READY_TIMEOUT_MS) {
            readyChapterHref.first { readyHref -> readyHref == chapterHref }
        } ?: return@flow
        emit(
            readPreparedChapterText(
                chapterHref = chapterHref,
                loaded = {
                    sentences.takeIf { sentencesChapterHref == chapterHref }
                        ?.map { sentence -> sentence.text }
                },
                currentHref = { lastLocator?.href },
                readPage = { bookController.getChapterSentences().map { sentence -> sentence.text } },
            ),
        )
    }

    /**
     * The device's own average bytes per sentence for the voice selected now, taken from the
     * manifests of chapters it has already finished, and its own measured synthesis speed
     * for that voice from the preparation job's record.
     */
    override val preparedChapterMeasured: Flow<PreparedChapterMeasured> =
        preparedAudioTriggers(chapterPreparationJob.state, preparedAudioRevision, preparedChapterBackup.settled, preparedChapterBackup.storeChanges)
            .map { withContext(Dispatchers.IO) { readPreparedChapterMeasured() } }

    private fun readPreparedChapterMeasured(): PreparedChapterMeasured = runCatching {
        val voice = voiceId
        val speed = chapterPreparationJob.measuredSpeed()
        val msPerCharacter = speed.msPerCharacter(voice)
        val audioMsPerCharacter = speed.audioMsPerCharacter(voice)
        val matching = preparedStore().completeChapters()
            .filter { it.settings.voiceId == voice && it.sentences > 0 }
        if (matching.isEmpty()) return@runCatching PreparedChapterMeasured(
            msPerCharacter = msPerCharacter,
            audioMsPerCharacter = audioMsPerCharacter,
        )
        val sentences = matching.sumOf { it.sentences.toLong() }
        val bytes = matching.sumOf { it.totalBytes }
        PreparedChapterMeasured(
            bytesPerSentence = if (sentences > 0) bytes / sentences else null,
            msPerCharacter = msPerCharacter,
            audioMsPerCharacter = audioMsPerCharacter,
        )
    }.getOrElse { PreparedChapterMeasured() }

    override fun preparedChapterCloud(chapterHref: String): Flow<PreparedChapterCloudInputs> =
        combine(
            preparedAudioTriggers(chapterPreparationJob.state, preparedAudioRevision, preparedChapterBackup.settled, preparedChapterBackup.storeChanges),
            preparedChapterBackup.cloudPreparationProgress,
        ) { _, progress -> progress }
            .map { progress ->
                withContext(Dispatchers.IO) {
                    val settings = preparedManifestSettings(preparedChapterId(chapterHref))
                    val inputs = readPreparedChapterCloud(chapterHref, settings)
                    val relativePath = TtsPreparedChapterArchive()
                        .relativePath(chapterHref, settings)
                    if (progress?.id == preparedChapterId(chapterHref) && progress.relativePath == relativePath) {
                        inputs.copy(
                            automaticDownload = PreparedChapterCloudDownloadProgress(
                                receivedBytes = progress.receivedBytes,
                                totalBytes = progress.totalBytes,
                                installing = progress.installing,
                            ),
                        )
                    } else {
                        inputs
                    }
                }
            }

    override fun dropboxSheet(): Flow<DropboxSheetUi> = flow {
        if (!preparedChapterBackup.dropboxAvailable) return@flow
        emit(withContext(Dispatchers.IO) { readDropboxSheet() })
        // The reader opening is when Dropbox is asked (one listing), not a loop; the last answer stands when it cannot be.
        if (withContext(Dispatchers.IO) { preparedChapterBackup.dropboxAccess().access } != DropboxAccess.NotConnected) {
            runCatching { withContext(Dispatchers.IO) { preparedChapterBackup.refreshDropboxOffer(epubPublication.bookUuid) } }
            emit(withContext(Dispatchers.IO) { readDropboxSheet() })
        }
        emitAll(
            preparedAudioTriggers(chapterPreparationJob.state, preparedAudioRevision, preparedChapterBackup.settled)
                .map { withContext(Dispatchers.IO) { readDropboxSheet() } },
        )
    }

    private suspend fun readDropboxSheet(): DropboxSheetUi = runCatching {
        val core = preparedChapterBackup
        val bookId = epubPublication.bookUuid
        val info = core.dropboxAccess()
        val voice = preparedVoiceSettings()
        val hasPrepared = hasChapterPreparedHere(preparedStore().completeChapters().map { it.id }, bookId, core::isReceivedChapter)
        val offer = dropboxShareOffer(true, info.access, core.dropboxSharingOn, core.dropboxOfferDismissed(bookId), hasPrepared)
        val serverId = preparedChapterId("").serverId
        val cached = dropboxOfferWhenConnected(info.access, core.cachedDropboxOffer(bookId))
        val states = (cached?.offer as? DropboxPreparedOffer.Found)?.voices?.firstOrNull { it.settings == voice }?.chapters.orEmpty()
            .map { core.dropboxDownloadState(PreparedChapterId(bookId, serverId, it.chapterHref), voice) }
        val installed = states.count { it == PreparedChapterDownloadState.Installed }
        val fetching = if (states.any { it == PreparedChapterDownloadState.Downloading || it == PreparedChapterDownloadState.Installing }) {
            (installed + 1).coerceAtMost(states.size) to states.size
        } else {
            null
        }
        val inputs = dropboxBookAudioInputs(
            offer = cached,
            chosen = voice,
            isInstalled = { href -> core.isOnDevice(PreparedChapterId(bookId, serverId, href), voice) },
            freeBytes = core.freeBytes(),
            online = cached?.fromCache != true,
            fetching = fetching,
            voiceLabel = { it },
        )
        DropboxSheetUi(offer = offer, card = dropboxBookCard(inputs), serverId = info.serverId)
    }.getOrElse { error ->
        if (error is CancellationException) throw error
        Logger.withTag(TAG).e(error) { "Failed to read the Dropbox sheet" }
        DropboxSheetUi()
    }

    override suspend fun turnOnDropboxSharing(): DropboxAccessInfo? = withContext(Dispatchers.IO) {
        val core = preparedChapterBackup
        // Sign-in or the extra permission comes first; the sender's trigger resumes when it finishes.
        dropboxTurnOn(core.dropboxAccess(), core::setDropboxSharing)
    }

    override fun dismissDropboxOffer() {
        preparedChapterBackup.dismissDropboxOffer(epubPublication.bookUuid)
        refreshPreparedAudio()
    }

    override suspend fun downloadDropboxAudio(currentChapterHref: String?, mobileDataAccepted: Boolean): Boolean {
        if (needsMobileDataAnswer(fromDropbox = true, mobileDataAccepted)) return true
        withContext(Dispatchers.IO) {
            runCatching {
                val id = preparedChapterId(currentChapterHref.orEmpty())
                preparedChapterBackup.downloadDropboxBook(id.bookId, id.serverId, preparedVoiceSettings(), currentChapterHref)
            }.onFailure { error -> Logger.withTag(TAG).e(error) { "Failed to download Dropbox audio" } }
        }
        refreshPreparedAudio()
        return false
    }

    private fun needsMobileDataAnswer(fromDropbox: Boolean, mobileDataAccepted: Boolean): Boolean =
        preparedChapterDownloadStart(
            isMetered = isMeteredConnection(),
            fromDropbox = fromDropbox,
            dropboxMobileDataAllowed = preparedChapterBackup.dropboxMobileDataAllowed,
            mobileDataAccepted = mobileDataAccepted,
        ) == VoicePackDownloadStart.ASK_ABOUT_MOBILE_DATA

    override suspend fun downloadPreparedChapter(chapterHref: String, mobileDataAccepted: Boolean): Boolean {
        val asks = withContext(Dispatchers.IO) {
            val id = preparedChapterId(chapterHref)
            val settings = preparedManifestSettings(id)
            val fromDropbox = preparedChapterBackup.dropboxDownloadState(id, settings) == PreparedChapterDownloadState.AvailableInCloud
            if (needsMobileDataAnswer(fromDropbox, mobileDataAccepted)) return@withContext true
            if (fromDropbox) {
                runCatching { preparedChapterBackup.downloadDropboxChapter(id, settings) }
                    .onFailure { error -> Logger.withTag(TAG).e(error) { "Failed to download prepared chapter from Dropbox" } }
                return@withContext false
            }
            runCatching {
                preparedChapterBackup.download(id, settings, cloudVoiceCandidates(settings))
            }.onFailure { error -> Logger.withTag(TAG).e(error) { "Failed to download prepared chapter" } }
            false
        }
        if (!asks) refreshPreparedAudio()
        return asks
    }

    override suspend fun setChapterReadLive(chapterHref: String, readLive: Boolean) {
        val id = preparedChapterId(chapterHref)
        withContext(Dispatchers.IO) {
            preparedStore().setReadLive(id, readLive)
        }
        if (engine.isChapterActive(id)) engine.refreshPreparedChapterSource()
        refreshPreparedAudio()
    }

    /**
     * Joins the queue, rather than refusing when something else is already preparing. The
     * old rule — one request at a time, a second one turned away — is gone; what the row
     * now shows is "Add to queue", and this is what that press reaches.
     *
     * The gates before it are unchanged and are still asked here rather than in the queue:
     * the voice and the notification permission are facts about *now*, and a user who has
     * just been refused the permission should hear about it at once and not have a job
     * quietly dropped later.
     */
    override suspend fun prepareChapter(
        chapterHref: String,
        chapterTitle: String?,
    ): TtsChapterPreparationRequest = prepareChapterWithSettings(chapterHref, chapterTitle, preparedVoiceSettings())

    override suspend fun prepareOfferedChapter(
        offer: ChapterPreparationOffer,
        title: String?,
        storageBlockedJobId: String?,
    ): TtsChapterPreparationRequest? {
        if (!isChapterPreparationOfferCurrent(offer)) return null
        val href = offer.nextHref
        val settings = preparedVoiceSettings()
        if (storageBlockedJobId != null) {
            val retried = audioQueue.retryStorageBlockedJob(storageBlockedJobId, preparedChapterIdentity(href, settings))
            return TtsChapterPreparationRequest.ALREADY_QUEUED.takeIf { retried }
        }
        val status = preparedChapterStatuses(listOf(href)).first()[normaliseTocHref(href)]
        if (!status.canOfferPreparation() || !isChapterPreparationOfferCurrent(offer)) return null
        return prepareChapterWithSettings(href, title, settings, offer)
    }

    override suspend fun continueChapterPreparation(
        chapterHref: String,
        chapterTitle: String?,
    ): TtsChapterPreparationRequest {
        val current = preparedVoiceSettings()
        val local = withContext(Dispatchers.IO) {
            preparedStore().state(preparedChapterId(chapterHref), current)
        }
        val settings = preparedChapterSettingsForContinue(
            local,
            current,
            current.modelVersion,
        )
        return prepareChapterWithSettings(chapterHref, chapterTitle, settings)
    }

    override suspend fun prepareRestWithSavedVoice(
        chapterHref: String,
        chapterTitle: String?,
    ): TtsChapterPreparationRequest {
        val current = preparedVoiceSettings()
        val local = withContext(Dispatchers.IO) {
            preparedStore().state(preparedChapterId(chapterHref), current)
        }
        val other = local as? PreparedChapterState.OtherSettings
            ?: return TtsChapterPreparationRequest.UNAVAILABLE
        if (other.complete || other.settings.voiceId.orEmpty() == current.voiceId.orEmpty()) {
            return TtsChapterPreparationRequest.UNAVAILABLE
        }
        if (!canContinueWithSavedVoice(other.settings)) {
            return TtsChapterPreparationRequest.VOICE_UNUSABLE
        }
        return prepareChapterWithSettings(chapterHref, chapterTitle, other.settings)
    }

    /** The voice and the notification gates every press passes; null when both let it through. */
    private suspend fun preparationRefusal(settings: PreparedVoiceSettings): TtsChapterPreparationRequest? {
        voiceRefusal(settings)?.let { refusal -> return refusal }
        if (!ensurePreparationAllowed()) {
            return TtsChapterPreparationRequest.NOTIFICATIONS_DENIED
        }
        return null
    }

    /** Only the voice gate of [preparationRefusal]: it never asks for a permission, so a background caller may use it. */
    private suspend fun voiceRefusal(settings: PreparedVoiceSettings): TtsChapterPreparationRequest? {
        val voices = runCatching { synthesizer.availableVoices() }.getOrDefault(emptyList())
        val voice = voices.firstOrNull { candidate -> candidate.id == settings.voiceId }
        val usability = preparedChapterVoice(voice, supertonicTermsStore.hasAcceptedCurrentTerms())
        return TtsChapterPreparationRequest.VOICE_UNUSABLE.takeIf { usability != PreparedChapterVoice.USABLE }
    }

    /**
     * RA-35: "Prepare in <chosen voice> instead". This book's other-voice jobs (by hand, or the
     * automatic one of this chapter) are taken out and asked again in the selected voice, from
     * the same sentence; taking the running one out stops its run. Sentences the old voice
     * already made stay on the phone. Another book's run is never stopped here.
     */
    override suspend fun prepareInChosenVoice(chapterHref: String): TtsChapterPreparationRequest {
        val settings = preparedVoiceSettings()
        preparationRefusal(settings)?.let { refusal -> return refusal }
        val queue = audioQueue.jobsFlow.first()
        val chosen = preparedChapterIdentity(chapterHref, settings)
        // The voice gate and this reader's sentences are in place before the re-asked jobs start.
        registerWithQueue()
        val moved = moveBookPreparationToVoice(
            queue = queue,
            bookId = epubPublication.bookUuid,
            chapterHref = chapterHref,
            chosen = chosen,
            voiceKind = preparationVoiceKind(settings),
            remove = audioQueue::remove,
            request = audioQueue::request,
        )
        Logger.withTag("TtsChapterPreparation").i {
            "Prepare in chosen voice: voice=${settings.voiceId} moved=${moved.size}"
        }
        if (moved.isEmpty()) return prepareChapterWithSettings(chapterHref, null, settings)
        refreshPreparedAudio()
        return chosenVoiceAnswerForMoved(moved, chapterHref)
    }

    private fun preparationVoiceKind(settings: PreparedVoiceSettings) =
        if (settings.voiceId.neuralVoicePackage() != null) TtsPreparationVoiceKind.NEURAL else TtsPreparationVoiceKind.SYSTEM

    private suspend fun prepareChapterWithSettings(
        chapterHref: String,
        chapterTitle: String?,
        settings: PreparedVoiceSettings,
        offer: ChapterPreparationOffer? = null,
    ): TtsChapterPreparationRequest {
        preparationRefusal(settings)?.let { refusal -> return refusal }
        val texts = chapterTextsFor(chapterHref)
        if (texts.isEmpty()) return TtsChapterPreparationRequest.UNAVAILABLE
        if (offer != null && !withContext(Dispatchers.IO) { chapterPreparationJob.hasRoomFor(texts.size) }) {
            return TtsChapterPreparationRequest.NOT_ENOUGH_SPACE
        }
        val startSentence = startSentenceFor(chapterHref)
        val request = TtsPreparationRequest(
            identity = preparedChapterIdentity(chapterHref, settings),
            // RA-44: the card's title, the Contents entry where preparing starts; the
            // range label only where the Contents name nothing there.
            chapterTitle = preparationChapterTitle(
                toc = tableOfContents(),
                readingOrder = bookController.searchReadingOrder(),
                chapterHref = chapterHref,
                texts = texts,
                startSentenceIndex = startSentence,
            ) ?: preparedChapterLabel(
                epubPublication.tableOfContents.map { item -> item.href to item.title },
                chapterHref,
                range = chapterRange,
                more = chapterRangeMore,
            ) ?: chapterTitle,
            voiceKind = preparationVoiceKind(settings),
            startSentenceIndex = startSentence,
            origin = TtsPreparationJobOrigin.MANUAL,
        )
        if (offer != null && !isChapterPreparationOfferCurrent(offer)) return TtsChapterPreparationRequest.UNAVAILABLE
        registerWithQueue()
        val admission = audioQueue.request(request)
        refreshPreparedAudio()
        return when (admission) {
            TtsPreparationQueueAdmission.QUEUED ->
                // Whether it starts now or waits is the queue's to say, and the row reads
                // it from the queue rather than from this answer.
                TtsChapterPreparationRequest.QUEUED
            TtsPreparationQueueAdmission.ALREADY_QUEUED -> TtsChapterPreparationRequest.ALREADY_QUEUED
            TtsPreparationQueueAdmission.QUEUE_FULL -> TtsChapterPreparationRequest.QUEUE_FULL
            // Nothing was queued, so no "queued" answer: the press fails like any other that cannot start.
            TtsPreparationQueueAdmission.BOOK_DELETED -> TtsChapterPreparationRequest.UNAVAILABLE
        }
    }

    /**
     * Lends the queue what only a reader session knows: whether a job's voice can still be
     * used, and the sentences of the chapter this session has open. Set on each request
     * rather than once, because a session is scoped to a book and the queue is not.
     */
    private fun registerWithQueue() {
        audioQueue.voiceGate = { job ->
            val voices = runCatching { synthesizer.availableVoices() }.getOrDefault(emptyList())
            val voice = voices.firstOrNull { candidate -> candidate.id == job.identity.voiceId }
            val usability = preparedChapterVoice(voice, supertonicTermsStore.hasAcceptedCurrentTerms())
            // A system voice is always there; only a neural pack can go missing.
            (usability != PreparedChapterVoice.PACK_MISSING) to
                (usability != PreparedChapterVoice.TERMS_REQUIRED)
        }
        audioQueue.resume()
        audioQueue.readerChapterTexts = { job ->
            if (job.identity.bookId == epubPublication.bookUuid) {
                sentences.takeIf { sentencesChapterHref == job.identity.chapterHref }
                    ?.map { sentence -> sentence.text }
            } else {
                null
            }
        }
        // This session has the book open, so the book is on this device — for every chapter
        // of it and not only the one on screen, which is what "Prepare next 3" queues.
        audioQueue.readerHasBookOpen = { job ->
            job.identity.bookId == epubPublication.bookUuid
        }
        audioQueue.readerBookLanguage = { job ->
            epubPublication.language.takeIf { job.identity.bookId == epubPublication.bookUuid }
        }
    }

    private fun preparedChapterIdentity(
        chapterHref: String,
        settings: PreparedVoiceSettings = preparedVoiceSettings(),
    ): TtsPreparationJobIdentity {
        return TtsPreparationJobIdentity(
            bookId = epubPublication.bookUuid,
            serverId = epubPublication.serverId,
            chapterHref = chapterHref,
            voiceId = settings.voiceId,
            modelVersion = settings.modelVersion,
            // Hundredths, as the store's own settings comparison does it, so "the same job"
            // and "the same folder" cannot disagree.
            rateHundredths = (settings.rate * 100).toInt(),
            pitchHundredths = (settings.pitch * 100).toInt(),
        )
    }

    override fun closedReaderChapterText(): ChapterTextSource = chapterText

    override fun cancelChapterPreparation() {
        // RA-45: this book's card never stops another book's run at the same chapter file.
        if (!preparationCancelReaches(chapterPreparationJob.state.value, epubPublication.bookUuid)) return
        chapterPreparationJob.cancel()
        audioQueue.cancelActive()
        if (pauseState.pause.value == PreparationPause.PAUSED) audioQueue.cancelPaused()
    }

    /**
     * Where this chapter stands with the queue. Three facts, and the row's pure state
     * function turns them into words: this chapter's own row if it has one, and otherwise
     * whether something else is preparing, which is what turns Prepare into Add to queue.
     */
    override fun preparedChapterQueue(chapterHref: String): Flow<PreparedChapterQueue> = combine(
        audioQueue.jobsFlow,
        chapterPreparationJob.state,
    ) { queue, preparation ->
        preparedChapterQueueFor(queue, preparation, epubPublication.bookUuid, chapterHref)
    }.distinctUntilChanged()

    override val chapterAudioQueue: Flow<List<ChapterAudioQueueEntry>> = audioQueue.entries

    override suspend fun removeChapterFromQueue(jobId: String) {
        audioQueue.remove(jobId)
        refreshPreparedAudio()
    }

    override suspend fun stopChapterInQueue(jobId: String) {
        audioQueue.stop(jobId)
        refreshPreparedAudio()
    }

    override suspend fun clearChapterAudioQueue() {
        audioQueue.clear()
        refreshPreparedAudio()
    }

    /**
     * Design decision 3's two halves: this voice's own measured real-time factor, and live
     * playback having been caught waiting for synthesis twice this session. The decision
     * itself is the pure [preparedChapterSlowVoice]; this only supplies its inputs.
     */
    override val isPreparedChapterVoiceSlow: Flow<Boolean> = combine(
        preparedAudioTriggers(chapterPreparationJob.state, preparedAudioRevision, preparedChapterBackup.settled, preparedChapterBackup.storeChanges),
        synthesisUnderruns.count,
    ) { _, underruns -> underruns }
        .map { underruns ->
            withContext(Dispatchers.IO) {
                runCatching {
                    preparedChapterSlowVoice(chapterPreparationJob.measuredSpeed(), voiceId, underruns)
                }.getOrDefault(false)
            }
        }
        .distinctUntilChanged()

    override val isLiveFallingBehind: Flow<Boolean> = synthesisUnderruns.isFallingBehind

    override val preparationOfferChapter: Flow<Long> = synthesisUnderruns.preparationOfferChapter

    override val queuedChapterBlockedByStorage: Flow<QueuedChapterStorageBlock?> = audioQueue.storageBlockedJob
        .map { blocked ->
            val href = blocked?.identity?.chapterHref ?: return@map null
            QueuedChapterStorageBlock(blocked.jobId, href)
                .takeIf { blocked.identity == preparedChapterIdentity(href, preparedVoiceSettings()) }
        }
        .distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    override val chapterPreparationOffer: Flow<ChapterPreparationOffer?> = combine(
        synthesisUnderruns.shouldOfferPreparation,
        synthesisUnderruns.preparationOfferChapter,
        engine.isSessionRunning,
        currentSentence,
        engine.isLoading,
    ) { offer, revision, running, sentence, starting ->
        readAloudChapterHref
            ?.takeIf { offer && running && sentence != null && !starting && isReadingThisBook() }
            ?.let { href -> href to revision }
    }.distinctUntilChanged().flatMapLatest { chapter ->
        flow<ChapterPreparationOffer?> {
            // Clear the last chapter's action before any of the eligibility reads suspend.
            emit(null)
            val (playingHref, revision) = chapter ?: return@flow
            val nextHref = chapterAfter(chapterReadingOrder(), playingHref) ?: return@flow
            if (voiceRefusal(preparedVoiceSettings()) != null) return@flow
            if (unpreparableChapters(listOf(nextHref)).isNotEmpty()) return@flow
            emitAll(preparedChapterStatuses(listOf(nextHref)).map { statuses ->
                ChapterPreparationOffer(playingHref, nextHref, revision)
                    .takeIf { statuses[normaliseTocHref(nextHref)].canOfferPreparation() }
            })
        }
    }.distinctUntilChanged()

    override fun isChapterPreparationOfferCurrent(offer: ChapterPreparationOffer): Boolean =
        isReadingThisBook() && readAloudChapterHref == offer.playingHref &&
            synthesisUnderruns.preparationOfferChapter.value == offer.chapterRevision

    override fun answerChapterPreparationOffer(offer: ChapterPreparationOffer): Boolean =
        engine.isSessionRunning.value && !engine.isLoading.value && isChapterPreparationOfferCurrent(offer) &&
            synthesisUnderruns.answerPreparationOffer(offer.chapterRevision)

    override suspend fun chapterSentenceTexts(chapterHref: String): List<String>? =
        runCatching { chapterText.sentenceTexts(chapterHref).takeIf { it.isNotEmpty() } }.getOrNull()

    /** The spine of the open book, straight out of the publication. */
    override suspend fun chapterReadingOrder(): List<String> =
        runCatching { chapterText.chapterHrefs() }
            .getOrDefault(emptyList())

    /**
     * Which of [hrefs] the queue would refuse. Each chapter's own bytes are read and put
     * through the same [headlessChapterTrust] the queue runner uses, and a chapter that
     * yields no sentences counts as refused too — the queue would drop it with
     * CHAPTER_TEXT_UNAVAILABLE.
     *
     * The caller passes a bounded window, not the whole book: this reads files.
     */
    override suspend fun unpreparableChapters(hrefs: List<String>): Set<String> =
        withContext(Dispatchers.IO) {
            val reader = chapterText
            hrefs.filterNotTo(mutableSetOf()) { href ->
                runCatching {
                    val xhtml = reader.chapterSource(href) ?: return@runCatching false
                    headlessChapterTrust(xhtml) == HeadlessChapterTrust.TRUSTED &&
                        reader.sentenceTexts(href).isNotEmpty()
                }.getOrDefault(false)
            }
        }

    /**
     * Which chapters of the open book have audio, for the Contents list. Read from the
     * prepared store's manifests and nothing else: no chapter text is loaded, and a book
     * with nothing prepared opens no files at all, because a chapter's folder name is the
     * hash of its href and can be computed without reading anything.
     */
    override fun preparedChapterStatuses(hrefs: List<String>): Flow<Map<String, PreparedChapterStatus>> =
        combine(
            preparedAudioTriggers(chapterPreparationJob.state, preparedAudioRevision, preparedChapterBackup.settled, preparedChapterBackup.storeChanges),
            chapterPreparationJob.state,
            // The queue, so a chapter waiting its turn says so in the Contents list.
            audioQueue.jobsFlow,
        ) { _, preparation, queue -> preparation to queue }
            .map { (preparation, queue) ->
                val readyVoiceDifferences = withContext(Dispatchers.IO) {
                    runCatching {
                        preparedStore().readyChapterVoiceDifferences(
                            bookId = epubPublication.bookUuid,
                            serverId = epubPublication.serverId,
                            hrefs = hrefs,
                            settings = preparedVoiceSettings(),
                        )
                    }.getOrDefault(emptyMap())
                }
                val partly = withContext(Dispatchers.IO) {
                    runCatching {
                        preparedStore().partlyPreparedPercents(
                            bookId = epubPublication.bookUuid,
                            serverId = epubPublication.serverId,
                            hrefs = hrefs,
                        )
                    }.getOrDefault(emptyMap())
                }
                contentsChapterStatuses(
                    hrefs = hrefs,
                    readyHrefs = readyVoiceDifferences.keys,
                    preparation = preparation,
                    anotherVoiceHrefs = readyVoiceDifferences.filterValues { it }.keys,
                    queuedHrefs = queue
                        .filter { job ->
                            job.identity.bookId == epubPublication.bookUuid &&
                                job.status != TtsPreparationJobStatus.RUNNING
                        }
                        .map { job -> job.identity.chapterHref },
                    partlyReadyPercents = partly,
                    bookId = epubPublication.bookUuid,
                    titles = epubPublication.tableOfContents.associate { item -> item.href to item.title },
                )
            }
            .distinctUntilChanged()

    override suspend fun deletePreparedChapter(chapterHref: String, everywhere: Boolean) {
        withContext(Dispatchers.IO) {
            val id = preparedChapterId(chapterHref)
            val settings = preparedManifestSettings(id)
            deletePreparedChapterAudio(
                everywhere = everywhere,
                deleteLocal = { preparedChapterBackup.deleteLocal(id) },
                deleteCloudCopy = { preparedChapterBackup.remove(id, settings) },
            )
        }
        refreshPreparedAudio()
    }

    override suspend fun preparedAudioBytes(): Long = withContext(Dispatchers.IO) {
        runCatching { preparedStore().totalSize() }.getOrDefault(0L)
    }

    override suspend fun deleteAllPreparedAudio() {
        withContext(Dispatchers.IO) {
            runCatching { preparedChapterBackup.deleteAllLocal() }
                .onFailure { error -> Logger.withTag(TAG).e(error) { "Failed to delete prepared audio" } }
        }
        refreshPreparedAudio()
    }

    /**
     * Which sentence preparation starts from (the design's "Starts at this sentence"). The
     * engine's index belongs to its own book and chapter. Pause turns off the running
     * flag but can still hold the sentence this reader loaded.
     */
    private suspend fun startSentenceFor(chapterHref: String): Int {
        val isThisChapter = sentencesChapterHref == chapterHref
        val playbackChapter = engine.playbackInfo?.takeIf { playback ->
            playback.bookUuid == epubPublication.bookUuid && playback.serverId == epubPublication.serverId &&
                playback.chapterHref == sentencesChapterHref && (engine.isSessionRunning.value || engine.isHeldPaused)
        }?.chapterHref
        return preparationStartIndex(
            chapterHref = chapterHref,
            engineChapterHref = playbackChapter,
            engineSentenceIndex = engine.currentSentenceIndex.takeIf { index -> index >= 0 },
            visibleSentenceIndex = if (isThisChapter) resolveStartIndex() else null,
        )
    }

    private suspend fun chapterTextsFor(chapterHref: String): List<String> {
        if (sentencesChapterHref == chapterHref && sentences.isNotEmpty()) {
            return sentences.map { sentence -> sentence.text }
        }
        if (lastLocator?.href == chapterHref) {
            return bookController.getChapterSentences().map { sentence -> sentence.text }
        }
        // A chapter nobody has open: "Prepare next 3" queues chapters the reader has never
        // been to. The headless extractor is what the queue runner itself would use, and
        // the parity gate is what says the two agree — so what goes in the queue here is
        // the same text the reader will later look the audio up by. A chapter the gate
        // refuses yields nothing, and the request is turned down rather than queued.
        val reader = chapterText
        val xhtml = reader.chapterSource(chapterHref) ?: return emptyList()
        if (headlessChapterTrust(xhtml) != HeadlessChapterTrust.TRUSTED) {
            Logger.withTag(TAG).w { "A chapter was not queued: the reader could not read it" }
            return emptyList()
        }
        return reader.sentenceTexts(chapterHref)
    }

    private fun preparedChapterId(chapterHref: String) = PreparedChapterId(
        bookId = epubPublication.bookUuid,
        serverId = epubPublication.serverId,
        chapterHref = chapterHref,
    )

    private fun preparedVoiceSettings() = PreparedVoiceSettings(
        voiceId = voiceId,
        modelVersion = runCatching { synthesizer.activeModelVersion(voiceId) }.getOrNull(),
        rate = TtsSpeechRate.coerce(rate),
        pitch = pitch,
    ).forBook(epubPublication.language)

    private fun cloudVoiceCandidates(
        settings: PreparedVoiceSettings,
    ): List<Pair<PreparedVoiceSettings, String>> = runCatching { synthesizer.availableVoices() }
        .getOrDefault(emptyList())
        .mapNotNull { voice ->
            if (voice.needsDownload) return@mapNotNull null
            val modelVersion = runCatching { synthesizer.activeModelVersion(voice.id) }.getOrNull()
            if (voice.isNeural && modelVersion == null) return@mapNotNull null
            PreparedVoiceSettings(voice.id, modelVersion, settings.rate, settings.pitch).forBook(epubPublication.language) to
                voice.name.substringBefore('(').trim()
        }

    private fun preparedManifestSettings(id: PreparedChapterId): PreparedVoiceSettings {
        val current = preparedVoiceSettings()
        return runCatching {
            preparedChapterSettingsForOperations(preparedStore().state(id, current), current)
        }.getOrDefault(current)
    }

    private suspend fun readPreparedChapterCloud(
        chapterHref: String,
        manifestSettings: PreparedVoiceSettings? = null,
    ): PreparedChapterCloudInputs {
        val id = preparedChapterId(chapterHref)
        val settings = manifestSettings ?: preparedManifestSettings(id)
        val candidates = cloudVoiceCandidates(settings)
        // Reading aloud is local. An unreachable cloud says nothing.
        return readOrFallback(PreparedChapterCloudInputs(), "Failed to read prepared chapter cloud state") {
            PreparedChapterCloudInputs(
                backup = preparedChapterBackup.stateOf(id, settings),
                download = preparedChapterBackup.downloadStateOf(id, settings, candidates),
                cloudAudio = preparedChapterBackup.cloudAudioFor(id, settings, candidates),
                dropbox = dropboxChapterInputs(id, settings),
            )
        }
    }

    private suspend fun dropboxChapterInputs(id: PreparedChapterId, settings: PreparedVoiceSettings): DropboxChapterInputs? {
        val core = preparedChapterBackup
        if (!core.dropboxAvailable) return null
        val access = core.dropboxAccess().access
        val receive = if (access != DropboxAccess.NotConnected) core.dropboxDownloadState(id, settings) else PreparedChapterDownloadState.NotInCloud
        val bytes = (dropboxOfferWhenConnected(access, core.cachedDropboxOffer(id.bookId))?.offer as? DropboxPreparedOffer.Found)
            ?.voices?.firstOrNull { it.settings == settings }?.chapters?.firstOrNull { it.chapterHref == id.chapterHref }?.sidecar?.size ?: 0L
        return dropboxChapterInputsFor(access, core.dropboxLineOf(id, settings), receive, bytes)
    }

    private fun readPreparedChapterAudio(chapterHref: String): TtsPreparedChapterAudio {
        val id = preparedChapterId(chapterHref)
        val state = runCatching {
            preparedStore().state(id, preparedVoiceSettings())
        }.getOrElse { error ->
            Logger.withTag(TAG).e(error) { "Failed to read prepared chapter state" }
            return TtsPreparedChapterAudio.NotPrepared
        }
        fun ready(
            bytes: Long,
            anotherVoice: Boolean = false,
            anotherVoiceId: String? = null,
            fromAnotherDevice: Boolean = false,
            readLive: Boolean = false,
        ) = TtsPreparedChapterAudio.Ready(
            bytes = bytes,
            preparedWhileCharging = preparedStore().isPreparedWhileCharging(id),
            preparedLastNight = preparedStore().automaticCompletionTimeMs(id)?.let { completedAt ->
                isAutomaticCompletionLastNight(completedAt, Clock.System.now().toEpochMilliseconds())
            } == true,
            anotherVoice = anotherVoice,
            anotherVoiceId = anotherVoiceId,
            fromAnotherDevice = fromAnotherDevice,
            readLive = readLive,
        )
        return when (state) {
            PreparedChapterState.NotPrepared -> TtsPreparedChapterAudio.NotPrepared
            is PreparedChapterState.Partial -> TtsPreparedChapterAudio.Partial(state.done, state.total, state.bytes)
            is PreparedChapterState.Ready -> ready(state.bytes)
            is PreparedChapterState.OtherSettings -> {
                val anotherVoice = state.settings.voiceId != voiceId
                if (state.complete && anotherVoice) {
                    ready(
                        bytes = state.bytes,
                        anotherVoice = true,
                        anotherVoiceId = state.settings.voiceId,
                        fromAnotherDevice = preparedStore().isFromAnotherDevice(id),
                        readLive = preparedStore().readLive(id),
                    )
                } else if (state.complete) {
                    ready(state.bytes)
                } else if (anotherVoice) {
                    TtsPreparedChapterAudio.PartialAnotherVoice(
                        voiceId = state.settings.voiceId,
                        done = state.done,
                        total = state.total,
                        canContinueWithSavedVoice = canContinueWithSavedVoice(state.settings),
                        bytes = state.bytes,
                    )
                } else {
                    TtsPreparedChapterAudio.Partial(state.done, state.total, state.bytes)
                }
            }
        }
    }

    private fun canContinueWithSavedVoice(settings: PreparedVoiceSettings): Boolean = savedVoiceCanContinue(
        settings.voiceId,
        settings.modelVersion,
        runCatching { synthesizer.availableVoices() }.getOrDefault(emptyList()),
        synthesizer::activeModelVersion,
    )

    private companion object {
        const val TAG = "PreparingReadAloudController"
        const val VOICE_FOLLOW_SETTLE_MS = 700L
    }
}

/** A real failure is logged and answers [fallback]; a cancelled read is not a failure and propagates. */
internal suspend fun <T> readOrFallback(
    fallback: T,
    message: String,
    log: Logger = Logger.withTag("PreparingReadAloudController"),
    block: suspend () -> T,
): T =
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        log.e(error) { message }
        fallback
    }
