package com.retro99.reader.ui.audiobook

import com.retro99.base.IosNetworkPath
import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import platform.Foundation.NSData
import platform.Foundation.dataWithBytes
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.playback.AudioExtrasSettings
import com.retro99.reader.ui.playback.IosNowPlayingProvider
import com.retro99.reader.ui.playback.coverPngBytes
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.reader.ui.playback.NowPlayingOwnership
import com.retro99.reader.ui.playback.NowPlayingOwnership.Owner
import com.retro99.reader.ui.playback.nowPlayingLabels
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import com.retro99.statistics.domain.OpenReadingSession
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeSpokenAudio
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.Foundation.NSFileManager

/**
 * The audiobook player on iPhone: one app-wide player, so playback goes on after the player
 * screen closes (as Android's playback service does) and reopening the book finds it.
 */
@Single(binds = [AudiobookPlaybackHost::class])
class IosAudiobookPlaybackHost(
    private val nowPlaying: IosNowPlayingProvider,
    @Provided private val openReadingSession: OpenReadingSession,
    @Provided private val audioExtras: AudioExtrasSettings,
) : AudiobookPlaybackHost {

    private var player: IosAudiobookTrackPlayer? = null
    private var book: LoadedAudiobook? = null
    private var onBookEnded: ((LoadedAudiobook) -> Unit)? = null
    private var bookTitle = ""
    private var author: String? = null
    private val scope = MainScope()
    private val listening = audiobookListeningTracker(openReadingSession, scope) { player }
    private var artworkJob: Job? = null
    private var closedScreenSave: (suspend (AudiobookTrackPlayer) -> Unit)? = null
    private var wasPlaying = false
    private var coverUrl: String? = null

    // Test hooks; the real ones are the process-wide ownership, the cover fetch and the AVAudioSession.
    internal var ownership: NowPlayingOwnership = NowPlayingOwnership.shared
        set(value) {
            field = value
            registerRegain(value)
        }
    internal var onMain: (() -> Unit) -> Unit = { block -> scope.launch { block() } }
    internal var coverLoader: suspend (String) -> NSData? = { coverPng(it) }
    @OptIn(ExperimentalForeignApi::class)
    internal var deactivateSession: () -> Unit = { AVAudioSession.sharedInstance().setActive(false, AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, null) }

    init {
        registerRegain(ownership)
    }

    // On the main thread the host's state lives on, whoever calls stop() on read aloud.
    private fun registerRegain(on: NowPlayingOwnership) = on.onRegain(Owner.AUDIOBOOK) { onMain { regainLockScreen() } }

    override val currentBook: LoadedAudiobook? get() = book

    override fun playerFor(bookUuid: String): AudiobookTrackPlayer? =
        player?.takeIf { book?.bookUuid == bookUuid && it.trackCount > 0 }

    override fun currentPlayer(): AudiobookTrackPlayer? = player

    override fun isPlayingBook(bookUuid: String): Boolean = book?.bookUuid == bookUuid && player?.isPlaying == true

    override fun openTrackFile(path: String): com.retro99.server.api.audio.ByteSource? = IosFileByteSource.open(path)

    @OptIn(ExperimentalForeignApi::class)
    override fun listTrackFiles(directory: String): List<String>? {
        val fileManager = NSFileManager.defaultManager
        val isDirectory = memScoped {
            val flag = alloc<BooleanVar>()
            fileManager.fileExistsAtPath(directory, isDirectory = flag.ptr) && flag.value
        }
        if (!isDirectory) return null
        val names = fileManager.contentsOfDirectoryAtPath(directory, error = null)?.filterIsInstance<String>().orEmpty()
        return names.map { name -> "${directory.trimEnd('/')}/$name" }.filter { path ->
            memScoped {
                val flag = alloc<BooleanVar>()
                fileManager.fileExistsAtPath(path, isDirectory = flag.ptr) && !flag.value
            }
        }
    }

    // iPhone needs no permission to play in the background (Info.plist has the audio mode).
    override suspend fun ensurePermission(): Boolean = true

    @OptIn(ExperimentalForeignApi::class)
    override suspend fun start(): Result<AudiobookTrackPlayer> {
        // New tracks follow: the open session ends at the old book's place.
        listening.setPlaying(false)
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayback, mode = AVAudioSessionModeSpokenAudio, options = 0u, error = null)
        session.setActive(true, error = null)
        ownership.beginSessionUse(Owner.AUDIOBOOK)
        val existing = player
        if (existing != null) return Result.success(existing)
        return Result.success(IosAudiobookTrackPlayer(::showOnLockScreen, onBookEnded = ::bookEnded) { audioExtras.state.value.smartRewind }.also { player = it })
    }

    // A finished book is not "still playing", whatever the last lock screen tick said: it must not come back (QA-BUG-1206).
    internal fun bookEnded() {
        wasPlaying = false
        book?.let { ended -> onBookEnded?.invoke(ended) }
    }

    override fun setCurrentBook(serverId: String, bookUuid: String, bookTitle: String, coverUrl: String?, author: String?) =
        applyBook(serverId, bookUuid, bookTitle, coverUrl, author, deliberateStart = true)

    // A refresh of the title or cover: it updates what shows, but never takes the controls from read aloud (QA-BUG-1206).
    override fun updateNowPlayingBookInfo(bookUuid: String, bookTitle: String, coverUrl: String?, author: String?) {
        if (book?.bookUuid != bookUuid) return
        applyBook(book!!.serverId, bookUuid, bookTitle, coverUrl, author, deliberateStart = false)
    }

    private fun applyBook(serverId: String, bookUuid: String, bookTitle: String, coverUrl: String?, author: String?, deliberateStart: Boolean) {
        book = LoadedAudiobook(serverId, bookUuid)
        listening.setBook(bookUuid, bookTitle)
        this.bookTitle = bookTitle
        this.author = author
        this.coverUrl = coverUrl
        artworkJob?.cancel()
        if (player != null) {
            if (deliberateStart) ownership.claim(Owner.AUDIOBOOK)
            if (ownership.owns(Owner.AUDIOBOOK)) showOnLockScreenBridge()
        }
        if (deliberateStart || !ownership.owns(Owner.READ_ALOUD)) showOnMiniPlayer(serverId, bookUuid)
    }

    private fun showOnMiniPlayer(serverId: String, bookUuid: String) {
        nowPlaying.audiobook = this
        nowPlaying.updateNowPlayingInfo(NowPlayingInfo(serverId, bookUuid, BookType.AUDIOBOOK, bookTitle, coverUrl))
    }

    private fun showOnLockScreenBridge() {
        val p = player ?: return
        val labels = nowPlayingLabels(bookTitle, chapterTitle = null, author)
        AudiobookNowPlayingRegistry.bridge?.show(labels.title, labels.artist, p)
        artworkJob = coverUrl?.let { url ->
            scope.launch {
                // Read aloud may have taken the lock screen while the cover loaded (QA-BUG-1206).
                coverLoader(url)?.let { if (ownership.owns(Owner.AUDIOBOOK)) AudiobookNowPlayingRegistry.bridge?.showArtwork(it) }
            }
        }
    }

    // Read aloud stopped and cleared the lock screen: an audiobook still playing puts its controls back (QA-BUG-1206).
    private fun regainLockScreen() {
        val current = book ?: return
        if (!wasPlaying || player == null) return
        // Only if still free: another player may have claimed it while this hop was queued.
        if (!ownership.claimIfFree(Owner.AUDIOBOOK)) return
        showOnLockScreenBridge()
        showOnMiniPlayer(current.serverId, current.bookUuid)
        nowPlaying.updateIsPlaying(true)
    }

    override fun isMetered(): Boolean = IosNetworkPath.metered

    override fun setOnBookEnded(callback: ((LoadedAudiobook) -> Unit)?) {
        onBookEnded = callback
    }

    override fun saveWhileClosed(save: (suspend (AudiobookTrackPlayer) -> Unit)?) {
        closedScreenSave = save
    }

    // Undispatched: the place is read now, before release() empties the player.
    private fun saveClosedScreenPlace() {
        val p = player ?: return
        val save = closedScreenSave ?: return
        scope.launch(start = CoroutineStart.UNDISPATCHED) { save(p) }
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun release() {
        saveClosedScreenPlace()
        closedScreenSave = null
        listening.finish()
        player?.release()
        player = null
        book = null
        wasPlaying = false
        artworkJob?.cancel()
        // Read aloud may own the lock screen by now; then it stays (QA-BUG-1206).
        if (ownership.release(Owner.AUDIOBOOK)) {
            AudiobookNowPlayingRegistry.bridge?.clear()
            ownership.handBack(Owner.AUDIOBOOK) // read aloud, still going, gets its controls back
        }
        ownership.endSessionUse(Owner.AUDIOBOOK)
        if (nowPlaying.audiobook === this) {
            nowPlaying.audiobook = null
            nowPlaying.updateNowPlayingInfo(null)
            nowPlaying.updateIsPlaying(false)
        }
        // Read aloud plays on the same session: leave it on while read aloud uses it (QA-BUG-1209).
        if (!ownership.sessionUsedByOther(Owner.AUDIOBOOK)) deactivateSession()
    }

    @OptIn(ExperimentalForeignApi::class)
    private suspend fun coverPng(url: String): NSData? {
        val bytes = coverPngBytes(url) ?: return null
        return bytes.usePinned { NSData.dataWithBytes(it.addressOf(0), bytes.size.toULong()) }
    }

    internal fun showOnLockScreen(durationSeconds: Double, elapsedSeconds: Double, rate: Double) {
        val p = player
        // The lock screen is read aloud's while it owns it: the audiobook keeps counting but does not write (QA-BUG-1206).
        val owner = ownership.owns(Owner.AUDIOBOOK)
        if (owner) AudiobookNowPlayingRegistry.bridge?.update(durationSeconds, elapsedSeconds, rate, p?.currentTrackIndex ?: 0, p?.trackCount ?: 0)
        val playing = rate > 0.0
        if (wasPlaying && !playing) saveClosedScreenPlace()
        listening.setPlaying(playing)
        wasPlaying = playing
        if (owner && nowPlaying.audiobook === this) nowPlaying.updateIsPlaying(playing)
    }
}
