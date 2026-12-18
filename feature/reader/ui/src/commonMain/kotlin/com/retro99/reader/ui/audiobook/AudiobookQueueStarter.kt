package com.retro99.reader.ui.audiobook

import com.retro99.base.network.MobileDataAnswers
import co.touchlab.kermit.Logger
import com.github.michaelbull.result.getOrElse
import com.retro99.base.nowMillis
import com.retro99.books.domain.BookFinishMarksRepository
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.reader.domain.BookDownloadManager
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.audio.GetAudioTrackDurationsUseCase
import com.retro99.reader.domain.audio.audioTrackFileOrder
import com.retro99.reader.domain.audio.audiobookPlayableSpeed
import com.retro99.reader.domain.audio.audiobookResumeTarget
import com.retro99.reader.domain.audio.buildAudiobookPosition
import com.retro99.reader.domain.audio.chooseTrackDurations
import com.retro99.reader.domain.model.DownloadState
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.domain.queue.QueuedAudiobook
import com.retro99.reader.domain.usecase.GetReadingProgressWithConflictUseCase
import com.retro99.server.api.audio.ChapterTimeline
import com.retro99.reader.domain.usecase.SaveReadingProgressUseCase
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.SyncUrgency
import com.retro99.sync.domain.usecase.SyncNowUseCase
import com.retro99.reader.ui.playback.auto.pairedAudiobookPlace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Starts a queued audiobook on the app's player without a player screen, the way opening it
 * and pressing Play would: the same files, the saved speed and the saved place. Its place is
 * kept while no screen holds the player; a screen that opens takes that over.
 */
@Single(binds = [QueuedAudiobookStarter::class])
class AudiobookQueueStarter(
    @Provided private val host: AudiobookPlaybackHost,
    @Provided private val getBook: GetBookByUuidUseCase,
    @Provided private val readerSettings: ReaderSettingsRepository,
    @Provided private val getTrackDurations: GetAudioTrackDurationsUseCase,
    @Provided private val getProgress: GetReadingProgressWithConflictUseCase,
    @Provided private val saveProgress: SaveReadingProgressUseCase,
    @Provided private val syncNow: SyncNowUseCase,
    @Provided private val downloads: BookDownloadManager,
    @Provided private val finishMarks: BookFinishMarksRepository,
    @Provided private val chapterLoader: AudiobookChapterLoader,
) : QueuedAudiobookStarter {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override suspend fun start(book: QueuedAudiobook, takeOver: () -> Boolean): StartResult = try {
        startLoaded(book, carPlayer = null, pairedRecordings = false, takeOver)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w(e) { "Failed to start the queued audiobook ${book.bookUuid}" }
        StartResult.Unavailable
    }

    /** Media3 sends Prepare and Play separately. A car selection only opens files already downloaded. */
    suspend fun prepareDownloaded(
        book: QueuedAudiobook, carPlayer: AudiobookTrackPlayer, pairedRecordings: Boolean = false, takeOver: () -> Boolean,
    ): StartResult = startLoaded(book, carPlayer, pairedRecordings, takeOver)

    private suspend fun startLoaded(
        queued: QueuedAudiobook, carPlayer: AudiobookTrackPlayer?, pairedRecordings: Boolean, takeOver: () -> Boolean,
    ): StartResult {
        val (serverId, bookUuid) = queued
        val book = getBook(serverId, bookUuid).first().getOrElse { null } ?: return StartResult.Unavailable
        val files = when (val found = audioFiles(queued, book, allowDownload = carPlayer == null)) {
            is AudioFiles.Ready -> found.paths
            AudioFiles.NeedsMobileData -> return StartResult.NeedsMobileData
            AudioFiles.Missing -> return StartResult.Unavailable
        }
        val cachedDurations = try {
            getTrackDurations(serverId, bookUuid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val progress = if (carPlayer != null) getProgress.downloaded(serverId, bookUuid) else getProgress(serverId, bookUuid)
        val result = progress.getOrElse { null }
        val saved = when (result) {
            is ReadingProgressResult.Resolved -> result.position
            // No dialog without a screen: this device's own place.
            is ReadingProgressResult.Conflict -> result.localPosition
            null -> null
        }
        val speed = audiobookPlayableSpeed(readerSettings.getReaderSettings().first().audiobookSpeed)
        val place = if (pairedRecordings) pairedAudiobookPlace(saved, files.size, cachedDurations) else null
        val maySave = place == null || place.maySave && result is ReadingProgressResult.Resolved
        val resume = if (place == null) saved else place.resumeFrom
        if (pairedRecordings) Logger.withTag("ParrotAuto").d { "Paired audiobook resume=${resume != null} maySave=$maySave" }
        val plan = queuedStartPlan(resume, finishMarks.observe(bookUuid).first())

        // Last, after every wait: the person may have started something else meanwhile.
        if (!takeOver()) return StartResult.Cancelled
        // A finished book played again is not finished any more, as after "Mark as unread".
        if (maySave && plan.clearFinishMark) runCatching { finishMarks.mark(listOf(bookUuid), finished = false) }
        val player = carPlayer ?: host.start().getOrElse { error ->
            Logger.w(error) { "The queued audiobook ${queued.bookUuid} could not start the player" }
            return StartResult.Unavailable
        }
        player.setTracks(files)
        player.setChapters(null, book.title, null) // the last book's chapters do not apply while this one's are found
        player.setSpeed(speed)
        host.setCurrentBook(serverId, bookUuid, book.title, book.coverUrl, book.authorLine())
        if (maySave) host.saveWhileClosed { p -> saveAfterClose(p, queued, cachedDurations) }
        else host.saveWhileClosed(null)
        player.prepare()
        // Seeks and Play before the player is ready are held by every player until it is.
        // A finished book starts over, not at its last second.
        plan.resumeFrom
            ?.let { audiobookResumeTarget(it, chooseTrackDurations(player.trackDurationsMs(), cachedDurations, player.trackCount), player.trackCount) }
            ?.let { (trackIndex, offsetMs) -> player.restoreTo(trackIndex, offsetMs) }
        if (carPlayer == null) player.play()
        // After Started, off the runner: finding them can wait on the network, and the runner must not.
        scope.launch {
            val titles = files.map { path -> path.substringAfterLast('/').substringBeforeLast('.') }
            val chapters = chapterLoader.load(book, serverId, bookUuid, files, titles, cachedDurations)
            // Only while this book is still the one loaded: the person may have started another since (takeOver is for before the start).
            if (chapters.isEmpty() || host.currentBook != LoadedAudiobook(serverId, bookUuid)) return@launch
            player.setChapters(
                ChapterTimeline(chapters, cachedDurations, files.size).takeIf { it.bookTimeMs(0, 0L) != null },
                book.title,
                book.authorLine(),
            )
        }
        return StartResult.Started
    }

    private sealed interface AudioFiles {
        data class Ready(val paths: List<String>) : AudioFiles
        data object NeedsMobileData : AudioFiles
        data object Missing : AudioFiles
    }

    private suspend fun audioFiles(queued: QueuedAudiobook, book: BookDomainModel, allowDownload: Boolean): AudioFiles {
        val (serverId, bookUuid) = queued
        host.streamTracks(serverId, book)?.let { streamed ->
            return streamed.getOrNull()?.takeIf { it.isNotEmpty() }?.let(AudioFiles::Ready) ?: AudioFiles.Missing
        }
        val cached: suspend () -> String? = { readerSettings.prepareEbook(bookUuid, "", BookType.AUDIOBOOK).getOrElse { null } }
        val folder = audiobookFolder(book, cached) ?: run {
            if (!allowDownload) return AudioFiles.Missing
            // Not on this device: a server book is fetched, if the connection allows it. A library book has no
            // download to start here (it is refused when queued); one deleted since is dropped.
            val filePath = (book as? BookDomainModel.StorytellerBook)?.audiobook?.filepath ?: return AudioFiles.Missing
            if (needsMobileDataAnswer(host.isMetered(), MobileDataAnswers.Session.isAccepted(MobileDataAnswers.AUDIOBOOK_DOWNLOAD_KIND))) return AudioFiles.NeedsMobileData
            downloaded(serverId, bookUuid, book, filePath, cached) ?: return AudioFiles.Missing
        }
        return host.listTrackFiles(folder)
            ?.sortedWith(compareBy<String, String>(audioTrackFileOrder) { path -> path.substringAfterLast('/') })
            ?.takeIf { it.isNotEmpty() }
            ?.let(AudioFiles::Ready) ?: AudioFiles.Missing
    }

    /**
     * A queued server book that was never downloaded is fetched now, as its page's Download would,
     * and waited for (the runner gives up on a wait that is too long); null when there is no file on
     * the server or the download fails.
     * shortcut: no prefetch while it waits in the queue, so a long book leaves a gap; add one if that is felt.
     */
    private suspend fun downloaded(serverId: String, bookUuid: String, book: BookDomainModel, filePath: String, cached: suspend () -> String?): String? {
        return if (fetchForQueue(downloads, bookUuid, filePath, book.title, serverId)) cached() else null
    }

    /** The place reached while no screen holds the player, saved as a closed player screen saves it. */
    private suspend fun saveAfterClose(p: AudiobookTrackPlayer, book: QueuedAudiobook, cachedDurations: List<Long>?) {
        val progress: PositionDomainModel = buildAudiobookPosition(
            bookUuid = book.bookUuid,
            serverId = book.serverId,
            trackIndex = p.currentTrackIndex,
            offsetMs = p.currentPositionMs,
            trackCount = p.trackCount,
            trackDurationsMs = chooseTrackDurations(p.trackDurationsMs(), cachedDurations, p.trackCount),
            timestamp = nowMillis(),
        )
        withContext(NonCancellable) {
            try {
                saveProgress(progress)
                syncNow(
                    SyncRequest(
                        reason = SyncTriggerReason.READER_CHECKPOINT,
                        scope = SyncScope.Books(setOf(book.bookUuid)),
                        urgency = SyncUrgency.URGENT,
                    ),
                )
            } catch (e: Exception) {
                Logger.w(e) { "Failed to save the queued audiobook's place" }
            }
        }
    }
}


/**
 * Starts the download of a queued book and waits for it; true when it is cached. A wait that is
 * cancelled (the runner's timeout, or the person starting something else) stops a download this
 * call started, so it does not go on in the background; one that was already running (the
 * person's own Download) is left alone.
 */
internal suspend fun fetchForQueue(downloads: BookDownloadManager, bookUuid: String, filePath: String, title: String, serverId: String): Boolean {
    val alreadyRunning = downloads.getDownloadState(bookUuid, BookType.AUDIOBOOK) is DownloadState.Downloading
    downloads.startDownload(bookUuid, BookType.AUDIOBOOK, filePath, title, serverId)
    try {
        val end = downloads.observeDownloadState(bookUuid, BookType.AUDIOBOOK).first { it is DownloadState.Cached || it is DownloadState.Failed }
        return end is DownloadState.Cached
    } catch (e: CancellationException) {
        if (!alreadyRunning) withContext(NonCancellable) { downloads.cancelDownload(bookUuid, BookType.AUDIOBOOK) }
        throw e
    }
}
