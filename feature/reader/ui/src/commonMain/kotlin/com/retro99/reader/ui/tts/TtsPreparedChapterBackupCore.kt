package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import com.retro99.analytics.api.Analytics
import com.retro99.base.AppInitializer
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.CloudRoomNews
import com.retro99.books.domain.DropboxAudioToGet
import com.retro99.books.domain.DropboxPreparedAudioAvailability
import com.retro99.reader.ui.reader.dropboxOfferForBookPage
import com.retro99.books.domain.PreparedAudioBackupHold
import com.retro99.books.domain.PreparedAudioBackupSwitch
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.reader.DropboxAccessInfo
import com.retro99.reader.ui.reader.DropboxSendLine
import com.retro99.reader.ui.reader.PreparedChapterBackupState
import com.retro99.reader.ui.reader.PreparedChapterCloudAudio
import com.retro99.reader.ui.reader.PreparedChapterDownloadState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

/** What deleting prepared audio tells the Dropbox receiver first, so it does not hand the audio back. */
interface DropboxDeleteHolds {
    fun holdDropboxBook(bookId: String)
    fun holdDropboxAll()
}

/** Marks the debug-only Dropbox receive entry: only the debug source set of the app opts in, so release code cannot call it. */
@RequiresOptIn(level = RequiresOptIn.Level.ERROR, message = "Debug builds only")
annotation class DebugOnlyDropboxReceive

/**
 * The app-wide home of prepared-chapter backup, and the one thing that calls
 * the transfer engine for a prepared chapter. Shared by every platform; each
 * platform's `TtsPreparedChapterBackup` names its store and hooks it to its
 * preparation job.
 *
 * It is also an [AppInitializer]: a chapter prepared while the device was on
 * mobile data, or before the account was linked, is only ever picked up by the
 * sweep at app start, so that sweep has to live where the app starts and not in
 * the reader screen it outlives.
 */
open class TtsPreparedChapterBackupCore internal constructor(
    /** The app's data directory (Android `filesDir`) and its free bytes. */
    private val directory: TtsModelDirectory,
    private val preparedStore: () -> TtsPreparedStore,
    private val audioCache: TtsAudioCache,
    private val audioGenerator: TtsAudioGenerator,
    private val writes: TtsPreparedChapterWriteCoordinator,
    private val readAloudEngine: TtsReadAloudEngine,
    private val getReaderSettingsUseCase: GetReaderSettingsUseCase,
    private val transfers: BookFileTransferManager,
    private val account: PreparedBackupAccount,
    private val network: PreparedBackupNetwork,
    private val analytics: Analytics,
    /** RA-51: whether a book is still on this device (`queuedBookOnDevice`); throws when unreadable. */
    private val bookOnDevice: suspend (PreparedChapterId) -> Boolean = { true },
    /** Parrot Cloud's per-book backup switch, which starting a preparation by hand turns on again. */
    private val backupSwitch: PreparedAudioBackupSwitch? = null,
    /** Sending prepared chapters to the user's own Dropbox; null where the platform does not (yet). */
    private val dropbox: DropboxPreparedSendWiring? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : AppInitializer, PreparedAudioBackupHold, DropboxDeleteHolds, DropboxPreparedAudioAvailability {

    private val settledCount = MutableStateFlow(0)
    private val mutableCloudPreparationProgress = MutableStateFlow<PreparedChapterCloudProgress?>(null)
    @Volatile private var currentLiveVoiceSettings: Triple<String?, Float, Float>? = null
    private val liveSaves: TtsPreparedLiveAudioSaveQueue by lazy {
        TtsPreparedLiveAudioSaveQueue(
            scope = scope,
            cache = audioCache.store,
            writes = writes,
            bookOnDevice = bookOnDevice,
            save = save@{ item, isCurrent, writeIfCurrent ->
                // Says why a heard sentence was not saved (QA-BUG-3066).
                fun skip(why: String) = TtsTrace.log("save.skip", "idx" to item.sentenceIndex, "why" to why)
                if (!isCurrent()) return@save skip("not-current")
                val state = preparedStore().state(item.id, item.settings)
                if (!liveAudioSaveAllowed(state)) return@save skip("state-${state::class.simpleName}")
                val keys = item.keys.value ?: return@save skip("keys-not-ready")
                val key = item.key ?: return@save skip("no-key")
                if (!isCurrent()) return@save skip("not-current-2")
                val needsEncoding = state !is PreparedChapterState.Partial ||
                    preparedStore().lookup(item.id, key) == null
                val encoded = if (needsEncoding) {
                    audioGenerator.encodeLiveAudio(item.wav) as? PreparedAudioEncoding.Success ?: return@save skip("encode-failed")
                } else {
                    null
                }
                try {
                    if (!isCurrent()) return@save skip("not-current-3")
                    var completed = false
                    val written = writeIfCurrent {
                        preparedStore().beginAutomatic(item.id, item.settings, keys)
                        if (preparedStore().lookup(item.id, key) == null) {
                            val saved = preparedStore().addLiveEncoded(
                                item.id, key, checkNotNull(encoded),
                                readAloudEngine.currentlyPlayingChapter(), item.id.chapterHref,
                            )
                            if (!saved) return@writeIfCurrent
                        }
                        if (keys.all { preparedKey -> preparedStore().lookup(item.id, preparedKey) != null }) {
                            preparedStore().markComplete(item.id)
                            preparedStore().markPreparedAutomatically(item.id)
                            preparedStore().markFullyHeard(item.id)
                            preparedStore().enforceLimit(item.id, currentlyPlaying = readAloudEngine.currentlyPlayingChapter())
                            completed = true
                        }
                    }
                    if (!written) return@save skip("not-written")
                    TtsTrace.log("save.done", "idx" to item.sentenceIndex, "encoded" to (encoded != null), "completed" to completed)
                    onTransferChanged()
                    if (completed) backUpWhenPrepared(item.id, item.settings)
                } finally {
                    encoded?.file?.deleteQuietly()
                }
            },
        )
    }

    /**
     * Bumped whenever the transfer engine moves a prepared chapter of its own accord: an
     * upload that reached the server, a download that was installed or refused. The reader
     * watches it, because nothing else tells a row on screen that a transfer has moved.
     */
    internal val settled: StateFlow<Int> = settledCount.asStateFlow()

    /** Every write to or delete from the prepared store, whichever screen made it. */
    internal val storeChanges: StateFlow<Long> get() = writes.changes
    internal val cloudPreparationProgress: StateFlow<PreparedChapterCloudProgress?> =
        mutableCloudPreparationProgress.asStateFlow()

    private val queue: PreparedChapterBackupQueue by lazy {
        PreparedChapterBackupQueue(
            store = preparedStore(),
            archive = TtsPreparedChapterArchive(),
            outbox = (directory.path / OUTBOX).apply { mkdirs() },
            transfers = transfers,
            account = account,
            network = network,
            scope = scope,
            analytics = analytics,
            onTransferChanged = ::onTransferChanged,
            onBackupEnded = { bookId, relativePath -> onBackupEnded?.invoke(bookId, relativePath) },
            backupSwitch = backupSwitch,
        )
    }

    private val dropboxQueue: PreparedChapterDropboxQueue? by lazy {
        dropbox?.let {
            PreparedChapterDropboxQueue(
                store = preparedStore(),
                archive = TtsPreparedChapterArchive(),
                outbox = (directory.path / OUTBOX).apply { mkdirs() },
                sink = it.sink,
                books = it.books,
                network = network,
                settings = it.settings,
                onChanged = ::onTransferChanged,
                onResult = { state -> Logger.withTag(TAG).i { "Dropbox send: $state" } },
                onError = { error -> Logger.withTag(TAG).w { "Dropbox send error: $error" } },
                sentFile = directory.path / "dropbox_sent.txt",
                accountNow = { dropboxAccess().accountId },
            )
        }
    }

    private val dropboxDownloads: PreparedChapterDropboxDownloadQueue? by lazy {
        val source = dropbox?.source
        val receiveBooks = dropbox?.receiveBooks
        if (source == null || receiveBooks == null) null else PreparedChapterDropboxDownloadQueue(
            store = preparedStore(),
            archive = TtsPreparedChapterArchive(),
            source = source,
            books = receiveBooks,
            inbox = (directory.path / DROPBOX_INBOX).apply { mkdirs() },
            stateDir = (directory.path / DROPBOX_STATE).apply { mkdirs() },
            freeBytes = directory::availableBytes,
            keyOf = { text, settings -> audioGenerator.preparedKeyFor(text, settings, settings.language) },
            writes = writes,
            currentlyPlaying = readAloudEngine::currentlyPlayingChapter,
            onChanged = ::onTransferChanged,
            onResult = { state -> Logger.withTag(TAG).i { "Dropbox receive: $state" } },
        )
    }

    /**
     * Run 4's debug path (Run 5 brings the screens): `discover` asks Dropbox what it holds for a library book and
     * answers a fixed-format line; `download` fetches the first offered voice's chapters, [currentHref] first.
     */
    @DebugOnlyDropboxReceive
    suspend fun dropboxReceiveDebug(step: String, bookId: String, serverId: String? = LOCAL_SERVER_ID, currentHref: String? = null): String {
        val queue = dropboxDownloads ?: return "no Dropbox receive on this platform"
        val offer = queue.refresh(bookId)
        val found = offer.offer as? DropboxPreparedOffer.Found
        val summary = when (val o = offer.offer) {
            is DropboxPreparedOffer.Found -> "found voices=${o.voices.size} chapters=${o.voices.map { it.chapters.size }} mismatched=${o.mismatched} incomplete=${o.incomplete} cached=${offer.fromCache}"
            DropboxPreparedOffer.None -> "none"
            DropboxPreparedOffer.Unavailable -> "unavailable"
        }
        if (step != "download" || found == null) return summary
        val voice = found.voices.first()
        queue.downloadBook(bookId, serverId, voice.settings, currentHref)
        val states = voice.chapters.map { queue.stateOf(PreparedChapterId(bookId, serverId, it.chapterHref), voice.settings) }
        return "$summary states=$states"
    }

    // ---- Run 5: the screens' view of Dropbox ----

    internal val dropboxAvailable: Boolean get() = dropbox != null
    internal val dropboxSharingOn: Boolean get() = dropbox?.settings?.sendEnabled == true
    /** Dropbox's own "use mobile data" setting; a Dropbox download it allows is never held back (QA-BUG-0309). */
    internal val dropboxMobileDataAllowed: Boolean get() = dropbox?.settings?.mobileDataAllowed == true
    internal fun setDropboxSharing(on: Boolean) { dropbox?.settings?.setSendEnabled(on) }
    internal suspend fun dropboxAccess(): DropboxAccessInfo = (dropbox?.access?.invoke() ?: DropboxAccessInfo()).also { knownDropboxAccount = it.accountId }

    /** The Dropbox account as last asked (at app start, and by every send): what the chapter rows' sent lines belong to. */
    @Volatile private var knownDropboxAccount: String? = null
    internal fun isReceivedChapter(id: PreparedChapterId): Boolean = preparedStore().isFromAnotherDevice(id)
    internal fun dropboxLineOf(id: PreparedChapterId, settings: PreparedVoiceSettings): DropboxSendLine? = dropboxQueue?.lineOf(id, settings, knownDropboxAccount)
    internal fun dropboxOfferDismissed(bookId: String): Boolean = dropbox?.settings?.offerDismissed(bookId) == true
    internal fun dismissDropboxOffer(bookId: String) { dropbox?.settings?.dismissOffer(bookId) }

    /** Asks Dropbox what it holds for the book (the last answer when it cannot be asked); null where there is no receiver. */
    internal suspend fun refreshDropboxOffer(bookId: String): DropboxBookOffer? = dropboxDownloads?.refresh(bookId)

    internal fun cachedDropboxOffer(bookId: String): DropboxBookOffer? = dropboxDownloads?.cachedOffer(bookId)

    private val pageAsked = com.retro99.reader.ui.reader.BookPageAsks()

    override suspend fun audioToGet(bookId: String, serverId: String?): DropboxAudioToGet? =
        pickDropboxAudio(
            dropboxOfferForBookPage(bookId, pageAsked, ::dropboxAccess, { network.onUnmeteredNetwork() }, { dropboxDownloads?.cachedOfferForBook(bookId) }, { dropboxDownloads?.refresh(bookId) }, { it.offer !is DropboxPreparedOffer.Unavailable }),
            bookId, serverId, chosenVoice())?.let {
            DropboxAudioToGet(otherVoice = dropboxOtherVoiceName(it.voice).takeUnless { _ -> it.chosen }, chapters = it.voice.chapters.size)
        }

    override suspend fun downloadAudio(bookId: String, serverId: String?) {
        val queue = dropboxDownloads ?: return
        val pick = pickDropboxAudio(queue.refresh(bookId), bookId, serverId, chosenVoice()) ?: return
        // A chapter the user deleted on this device stays deleted: only the card's Download brings it back.
        queue.downloadBook(bookId, serverId, pick.voice.settings, null, includeHeld = false)
    }

    /** The reader's saved voice choice (not the in-memory copy, which is empty on a fresh start). */
    private suspend fun chosenVoice(): PreparedVoiceSettings? = runCatching { getReaderSettingsUseCase().first() }.getOrNull()?.let {
        PreparedVoiceSettings(it.ttsVoiceId, null, TtsSpeechRate.coerce(it.ttsRate), it.ttsPitch)
    }

    private fun pickDropboxAudio(offer: DropboxBookOffer?, bookId: String, serverId: String?, chosen: PreparedVoiceSettings?) = dropboxAudioToGet(
        offer, bookId, serverId, chosen,
        isHeld = { dropboxDownloads?.isHeld(it) == true },
        isOnDevice = ::isOnDevice,
    )

    internal fun dropboxDownloadState(id: PreparedChapterId, settings: PreparedVoiceSettings): PreparedChapterDownloadState =
        dropboxDownloads?.stateOf(id, settings) ?: PreparedChapterDownloadState.NotInCloud

    internal fun freeBytes(): Long = directory.availableBytes()

    internal fun isOnDevice(id: PreparedChapterId, settings: PreparedVoiceSettings): Boolean =
        preparedStore().state(id, settings) is PreparedChapterState.Ready

    /** Every chapter of the voice Dropbox holds, current chapter first (the card's Download); asked for, never automatic. */
    internal suspend fun downloadDropboxBook(bookId: String, serverId: String?, settings: PreparedVoiceSettings, currentHref: String?) {
        dropboxDownloads?.downloadBook(bookId, serverId, settings, currentHref, includeHeld = true)
    }

    internal suspend fun downloadDropboxChapter(id: PreparedChapterId, settings: PreparedVoiceSettings): PreparedChapterDownloadState? =
        dropboxDownloads?.download(id, settings)

    /** Told when a chapter's backup has ended; the automatic runner gives its claim back here. */
    @Volatile internal var onBackupEnded: ((libraryBookId: String, relativePath: String) -> Unit)? = null

    /** Whether this phone could back the chapter up once prepared: the backup's own rule. */
    internal suspend fun canBackUp(id: PreparedChapterId, settings: PreparedVoiceSettings): Boolean =
        queue.canBackUp(id, settings)

    private val downloads: PreparedChapterDownloadQueue by lazy {
        PreparedChapterDownloadQueue(
            store = preparedStore(),
            archive = TtsPreparedChapterArchive(),
            inbox = (directory.path / INBOX).apply { mkdirs() },
            transfers = transfers,
            account = account,
            freeBytes = directory::availableBytes,
            scope = scope,
            onTransferChanged = ::onTransferChanged,
            writes = writes,
            currentlyPlaying = readAloudEngine::currentlyPlayingChapter,
            onMeteredNetwork = network::onMeteredNetwork,
        )
    }

    private fun onTransferChanged() {
        settledCount.value += 1
    }

    /** At app start, for every chapter prepared earlier. */
    override fun initialize() {
        // Home's hidden reader closes as soon as the engine starts playing.
        val finishedAudio = MutableSharedFlow<Pair<TtsPreparedLiveAudioSave, TtsPreparedChapterWriteCoordinator.Token>>(
            extraBufferCapacity = 8,
        )
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            finishedAudio.collect { (audio, token) -> enqueueLiveAudio(audio, token) }
        }
        readAloudEngine.onLiveAudioFinished = { audio ->
            // Take the token before dispatching so an intervening delete invalidates the save.
            finishedAudio.tryEmit(audio to writes.token(audio.id))
        }
        scope.launch {
            try {
                var voiceSettings: Triple<String?, Float, Float>? = null
                getReaderSettingsUseCase().collect { settings ->
                    val nextVoiceSettings = Triple(
                        settings.ttsVoiceId,
                        TtsSpeechRate.coerce(settings.ttsRate),
                        settings.ttsPitch,
                    )
                    if (voiceSettings != null && voiceSettings != nextVoiceSettings) liveSaves.invalidate()
                    voiceSettings = nextVoiceSettings
                    currentLiveVoiceSettings = nextVoiceSettings
                    liveSaves.setEnabled(settings.saveAudioWhileListening)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Logger.withTag(TAG).e(error) { "Failed to observe live audio save setting" }
                liveSaves.setEnabled(false)
            }
        }
        scope.launch {
            // An archive that arrived but was never unpacked is not trusted.
            downloads.discardUninstalledDownloads()
            queue.backUpEverythingPrepared()
        }
        if (dropbox != null) {
            // The sent lines need the account before any send runs.
            scope.launch {
                try {
                    dropboxAccess()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Logger.withTag(TAG).w { "Dropbox account unknown at start: ${error::class.simpleName}" }
                }
            }
        }
        dropbox?.let { wiring ->
            DropboxSendTriggers(
                sendEnabled = { wiring.settings.sendEnabled },
                changes = wiring.settings.changes(),
                resume = { dropboxQueue?.resume() },
                sweep = { dropboxQueue?.sendEverythingPrepared() },
                onError = { error -> Logger.withTag(TAG).e(error) { "Failed to send prepared chapters to Dropbox" } },
            ).start(scope)
        }
        dropboxDownloads?.let { queue ->
            scope.launch {
                try {
                    queue.discardPartialFiles()
                    queue.resume()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Logger.withTag(TAG).e(error) { "Failed to continue Dropbox downloads" }
                }
            }
        }
        scope.launch {
            // Decision 7a: a full allowance is retried on news of room, never on a timer.
            CloudRoomNews.events.collect { room ->
                try {
                    queue.retryForRoom(room)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Logger.withTag(TAG).e(error) { "Failed to retry prepared chapters after cloud room changed" }
                }
            }
        }
    }

    /** What the cloud holds for this chapter, and what fetching it is doing. */
    internal suspend fun downloadStateOf(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        voiceCandidates: List<Pair<PreparedVoiceSettings, String>> = emptyList(),
    ): PreparedChapterDownloadState = downloads.stateOf(id, settings, voiceCandidates)

    internal suspend fun cloudAudioFor(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        voiceCandidates: List<Pair<PreparedVoiceSettings, String>> = emptyList(),
    ): PreparedChapterCloudAudio? = downloads.cloudAudioFor(id, settings, voiceCandidates)

    /** The user pressed Download on the row. */
    internal suspend fun download(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        voiceCandidates: List<Pair<PreparedVoiceSettings, String>> = emptyList(),
    ): PreparedChapterDownloadState = downloads.download(id, settings, voiceCandidates)

    internal suspend fun prepareFromCloud(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        keys: List<String>,
        automatic: Boolean = false,
        distanceFromCheckpoint: Int = 0,
        checkpointHref: String = id.chapterHref,
        canInstall: suspend () -> Boolean,
    ): Boolean = downloads.prepareFromCloud(
        id, settings, keys, automatic, distanceFromCheckpoint, checkpointHref, canInstall,
    ) { progress ->
        mutableCloudPreparationProgress.value = progress
        onTransferChanged()
    }

    private fun enqueueLiveAudio(save: TtsPreparedLiveAudioSave, token: TtsPreparedChapterWriteCoordinator.Token) {
        val settings = save.settings
        val settingsMatch = currentLiveVoiceSettings == Triple(settings.voiceId, settings.rate, settings.pitch)
        val admitted = settingsMatch && !TtsTrace.liveSaveOff() && liveSaves.tryEnqueue(save, token)
        if (TtsTrace.enabled) {
            TtsTrace.log("save.offered", "idx" to save.sentenceIndex, "settingsMatch" to settingsMatch, "admitted" to admitted)
        }
    }

    internal fun deleteLocal(id: PreparedChapterId) {
        // Deleted here on purpose: Dropbox must not hand it back by itself.
        dropboxDownloads?.hold(id)
        dropboxQueue?.forgetChapter(id)
        writes.replace(id) { preparedStore().delete(id) }
        onTransferChanged()
    }

    internal fun deleteAllLocal() {
        dropboxDownloads?.holdAll()
        dropboxQueue?.forgetAll()
        writes.replaceAll { preparedStore().deleteAll() }
        onTransferChanged()
    }

    /** A whole book's prepared audio is being deleted (the book left the device): Dropbox must not hand it back. */
    override fun holdDropboxBook(bookId: String) {
        dropboxDownloads?.holdBook(bookId)
        dropboxQueue?.forgetBook(bookId)
    }

    /** All prepared audio is being deleted from Settings. */
    override fun holdDropboxAll() {
        dropboxDownloads?.holdAll()
        dropboxQueue?.forgetAll()
    }

    /** Right after a chapter finishes preparing. */
    internal fun backUpWhenPrepared(id: PreparedChapterId, settings: PreparedVoiceSettings) {
        scope.launch { queue.backUp(id, settings) }
        dropboxQueue?.let { sender ->
            scope.launch {
                try {
                    sender.send(id, settings)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Logger.withTag(TAG).e(error) { "Failed to send a prepared chapter to Dropbox" }
                }
            }
        }
    }

    /** The user started a preparation of this book by hand: its cloud backup is turned on again ([PreparedChapterBackupQueue.liftHold]). */
    internal fun liftHoldWhenAsked(bookId: String, serverId: String) {
        if (serverId != LOCAL_SERVER_ID || bookId.isEmpty()) return
        scope.launch { queue.liftHold(bookId) }
    }

    /** The user deleted this book's prepared audio from Parrot Cloud. */
    override suspend fun holdBook(libraryBookId: String) = queue.holdBook(libraryBookId)

    internal suspend fun stateOf(id: PreparedChapterId, settings: PreparedVoiceSettings): PreparedChapterBackupState =
        queue.stateOf(id, settings)

    /** The chapter is being deleted everywhere from the row: its cloud copy goes too. */
    internal suspend fun remove(id: PreparedChapterId, settings: PreparedVoiceSettings) =
        queue.remove(id, settings)

    private companion object {
        const val TAG = "TtsPreparedChapterBackup"
        const val OUTBOX = "tts-prepared-outbox"
        const val INBOX = "tts-prepared-inbox"
        const val DROPBOX_INBOX = "tts-prepared-dropbox-inbox"
        const val DROPBOX_STATE = "tts-prepared-dropbox-state"
    }
}

/**
 * Deleting one chapter's audio from its row (the designer's answer 8). From this phone: the
 * local copy only, the same local removal that freeing space uses, so Parrot Cloud keeps
 * its copy for other devices. Everywhere: the local copy, then the one in Parrot Cloud,
 * which goes even if the local delete failed, because that is what was asked.
 */
internal suspend fun deletePreparedChapterAudio(
    everywhere: Boolean,
    deleteLocal: () -> Unit,
    deleteCloudCopy: suspend () -> Unit,
    log: (String, Throwable) -> Unit = { message, error -> Logger.withTag(DELETE_TAG).e(error) { message } },
) {
    runCatching(deleteLocal).onFailure { error -> log("Failed to delete prepared chapter", error) }
    if (!everywhere) return
    try {
        deleteCloudCopy()
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        log("Failed to remove cloud prepared chapter", error)
    }
}

private const val DELETE_TAG = "TtsPreparedChapterBackup"

internal fun liveAudioSaveAllowed(state: PreparedChapterState): Boolean =
    state is PreparedChapterState.NotPrepared || state is PreparedChapterState.Partial

/** RA-25: a live-saved sentence keeps its encoder and priming, so playback clips it like a prepared one. */
internal fun TtsPreparedStore.addLiveEncoded(
    id: PreparedChapterId,
    key: String,
    encoded: PreparedAudioEncoding.Success,
    currentlyPlaying: PreparedChapterId?,
    checkpointHref: String,
): Boolean = addAutomatically(
    id, key, encoded.file, encoded.durationMs, currentlyPlaying, checkpointHref, encoded.encoder, encoded.primingUs,
)
