package com.retro99.reader.ui.playback

import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.audiobook.AudiobookPlaybackHost
import com.retro99.reader.ui.audiobook.AudiobookRemoteCommands
import com.retro99.reader.ui.bridge.EpubReaderBridge
import com.retro99.reader.ui.bridge.EpubReaderBridgeRegistry
import com.retro99.reader.ui.bridge.clearNarrationMediaEntry
import com.retro99.reader.ui.publication.EpubPublication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import org.koin.core.annotation.Single
import org.koin.mp.KoinPlatform

/** A native narration start. Swift checks this ticket again after each suspended player operation. */
class IosNarrationTicket internal constructor(
    private val provider: IosNowPlayingProvider,
    internal var writer: Any,
    internal val publication: EpubPublication,
    internal val owner: Long?,
) {
    internal val bridge: EpubReaderBridge get() = publication.bridge
    internal var detached = false

    fun isCurrent(): Boolean = provider.isCurrentNarration(this)

    /** Lock-screen Play is the user's too, even when it resumes a Listen's paused audio. */
    fun takeForUser(): IosNarrationTicket? =
        if (isCurrent()) provider.takeNarrationPlayback(writer, publication, owner = null)?.also { it.detached = detached } else null

    fun release() = provider.releaseNarration(this)
}

@Single(binds = [NowPlayingProvider::class])
class IosNowPlayingProvider : NowPlayingProvider {

    private val _nowPlayingInfo = MutableStateFlow<NowPlayingInfo?>(null)
    private val _isPlaying = MutableStateFlow(false)

    override val nowPlayingInfo: StateFlow<NowPlayingInfo?> = _nowPlayingInfo.asStateFlow()

    override val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val bridge get() = EpubReaderBridgeRegistry.getBridge()

    /** The audiobook player while an audiobook is the book shown; the mini player then drives it. */
    internal var audiobook: AudiobookPlaybackHost? = null
        set(value) {
            if (value != null && field !== value) discardNarration()
            field = value
        }

    /** Read aloud's lock-screen controls while it is what plays; IosReadAloudMediaSession sets it (iPhone). */
    internal var readAloud: AudiobookRemoteCommands? = null
        set(value) {
            if (value != null && field !== value) discardNarration()
            field = value
        }

    /** Stops the whole read-aloud session, not just its player (QA-BUG-0049); tests replace it. */
    internal var stopReadAloud: () -> Unit = { readAloudEngine?.stop() }

    // Koin registers the shared engine on web too, but its native synthesizer is missing.
    private val readAloudEngine: TtsReadAloudEngine?
        get() = if (isWebPlatform()) null else KoinPlatform.getKoin().getOrNull()

    /** Read aloud's session, gaps between sentences included; tests replace it. */
    internal var readAloudRunning: () -> Boolean = { readAloudEngine?.isSessionRunning?.value == true }
    internal var setReadAloudVolume: (Float) -> Unit = { readAloudEngine?.setVolume(it) }

    private class WebReadAloud(
        val commands: AudiobookRemoteCommands,
        val stop: () -> Unit,
        val running: () -> Boolean,
        val setRate: (Float) -> Unit,
        val setChapterTimer: (() -> Boolean) -> Unit,
    )

    private var webReadAloud: WebReadAloud? = null

    internal fun claimWebReadAloud(
        commands: AudiobookRemoteCommands,
        info: NowPlayingInfo,
        stop: () -> Unit,
        running: () -> Boolean,
        volume: (Float) -> Unit,
        setRate: (Float) -> Unit,
        setChapterTimer: (() -> Boolean) -> Unit,
    ) {
        readAloud = commands
        webReadAloud = WebReadAloud(commands, stop, running, setRate, setChapterTimer)
        setReadAloudVolume = volume
        publishNowPlayingInfo(info.copy(source = ListeningSource.ReadAloud))
    }

    internal fun updateWebReadAloud(commands: AudiobookRemoteCommands, playing: Boolean) {
        if (webReadAloud?.commands === commands) _isPlaying.value = playing
    }

    internal fun releaseWebReadAloud(commands: AudiobookRemoteCommands, narration: NowPlayingInfo?) {
        if (webReadAloud?.commands !== commands) return
        webReadAloud = null
        if (readAloud === commands) {
            readAloud = null
            _isPlaying.value = false
            _nowPlayingInfo.value = narration
        }
    }

    internal fun stopWebReadAloud() = webReadAloud?.stop?.invoke()

    override val isSessionPlaying: Boolean
        get() = _isPlaying.value || (webReadAloud?.running?.invoke() ?: (readAloud != null && readAloudRunning()))

    override val keepsMediaOwner: Boolean get() = !isWebPlatform()

    private var narration: IosNarrationTicket? = null
    private var preparedNarrationWriter: Any? = null
    private var highestRevokedNarrationOwner = 0L

    override val playbackOwner: Long?
        get() = when {
            readAloud != null -> readAloudEngine?.playbackOwner
            audiobook != null -> null
            narration != null -> narration?.owner
            else -> readAloudEngine?.playbackOwner
        }

    internal fun takeNarrationPlayback(writer: Any, publication: EpubPublication, owner: Long?): IosNarrationTicket? {
        if (owner != null && owner <= highestRevokedNarrationOwner) return null
        val previous = narration
        val ticket = IosNarrationTicket(this, writer, publication, owner)
        narration = ticket
        if (previous != null && previous.writer !== writer) previous.bridge.cancelNarration(previous)
        return ticket
    }

    internal fun isCurrentNarration(ticket: IosNarrationTicket): Boolean = narration === ticket

    internal fun narrationFor(writer: Any): IosNarrationTicket? = narration?.takeIf { it.writer === writer }

    internal fun adoptNarration(writer: Any, publication: EpubPublication): IosNarrationTicket? {
        val ticket = narration ?: return null
        val opened = ticket.publication
        if (!ticket.detached || opened.bridge !== publication.bridge || opened.serverId != publication.serverId ||
            opened.bookUuid != publication.bookUuid || opened.filePath != publication.filePath ||
            !ticket.bridge.ownsNarration(ticket)
        ) return null
        ticket.writer = writer
        ticket.detached = false
        return ticket
    }

    internal fun prepareNarrationInfo(writer: Any, info: NowPlayingInfo) {
        if (narration != null || readAloud != null || audiobook != null) return
        publishNowPlayingInfo(info, preparedWriter = writer)
    }

    internal fun clearPreparedNarration(writer: Any) {
        if (preparedNarrationWriter !== writer || narration != null || readAloud != null || audiobook != null) return
        _isPlaying.value = false
        publishNowPlayingInfo(null)
    }

    internal fun updateNarrationPlayback(writer: Any, info: NowPlayingInfo?, playing: Boolean) {
        if (narrationFor(writer) == null || readAloud != null || audiobook != null) return
        if (playing && info != null) publishNowPlayingInfo(info)
        _isPlaying.value = playing
    }

    internal fun releaseNarration(ticket: IosNarrationTicket) {
        if (!isCurrentNarration(ticket)) return
        narration = null
        if (readAloud == null && audiobook == null) {
            _isPlaying.value = false
            publishNowPlayingInfo(null)
        }
    }

    internal fun stopNarration(ticket: IosNarrationTicket) {
        if (!isCurrentNarration(ticket)) return
        releaseNarration(ticket)
        ticket.bridge.cancelNarration(ticket)
    }

    private fun discardNarration() {
        preparedNarrationWriter = null
        val ticket = narration ?: return
        narration = null
        ticket.bridge.cancelNarration(ticket)
    }

    override fun revokePlayback(owner: Long) {
        highestRevokedNarrationOwner = maxOf(highestRevokedNarrationOwner, owner)
        narration?.takeIf { it.owner == owner }?.let(::stopNarration)
        readAloudEngine?.revokePlayback(owner)
    }

    fun updateNowPlayingInfo(info: NowPlayingInfo?) {
        if (webReadAloud == null) publishNowPlayingInfo(info)
    }

    private fun publishNowPlayingInfo(info: NowPlayingInfo?, preparedWriter: Any? = null) {
        preparedNarrationWriter = preparedWriter
        // Read aloud taking over: the mini player's buttons go back to it.
        if (info?.bookType != BookType.AUDIOBOOK) {
            audiobook?.currentPlayer()?.setVolume(1f) // the next audiobook reuses this player
            audiobook = null
        }
        _nowPlayingInfo.value = info
        if (info == null) clearNarrationMediaEntry()
    }

    fun updateIsPlaying(playing: Boolean) {
        if (webReadAloud == null) _isPlaying.value = playing
    }

    override fun pause() {
        val audiobookPlayer = audiobook?.currentPlayer()
        when {
            readAloud != null -> readAloud?.pause()
            audiobookPlayer != null -> audiobookPlayer.pause()
            else -> bridge?.pauseAudio()
        }
    }

    override fun setVolume(volume: Float) {
        // Every route, as Android: a stop during the fade has already cleared the one that played.
        setReadAloudVolume(volume)
        audiobook?.currentPlayer()?.setVolume(volume)
        bridge?.setAudioVolume(volume)
    }

    override val positionMs: Long?
        get() = if (readAloud != null) null else audiobook?.currentPlayer()?.currentPositionMs

    override fun seekBack(ms: Long) {
        if (readAloud != null) return
        audiobook?.currentPlayer()?.let { it.seekTo((it.currentPositionMs - ms).coerceAtLeast(0L)) }
    }

    override fun setListeningSpeed(session: ListeningSession, speed: Float): Boolean {
        if (nowPlayingInfo.value?.listeningSession != session) return false
        when (session.source) {
            ListeningSource.Audiobook -> (audiobook?.playerFor(session.bookUuid) ?: return false).setSpeed(speed)
            ListeningSource.Narration -> (narration?.bridge ?: bridge ?: return false).setPlaybackSpeed(speed)
            ListeningSource.ReadAloud -> {
                val web = webReadAloud
                if (web != null) web.setRate(speed) else return readAloudEngine?.setListeningRate(session, speed) == true
            }
        }
        return true
    }

    private var narrationChapterTimer: (() -> Boolean)? = null

    internal fun narrationChapterCompleted(session: ListeningSession) {
        if (nowPlayingInfo.value?.listeningSession == session && narrationChapterTimer?.invoke() == true) {
            narrationChapterTimer = null
            pause()
        }
    }

    override fun supportsChapterSleepTimer(session: ListeningSession): Boolean =
        session.source != ListeningSource.Audiobook && nowPlayingInfo.value?.listeningSession == session

    override fun armChapterSleepTimer(session: ListeningSession, take: () -> Boolean): Boolean {
        if (!supportsChapterSleepTimer(session)) return false
        if (session.source == ListeningSource.Narration) {
            narrationChapterTimer = take
        } else {
            val web = webReadAloud
            if (web != null) web.setChapterTimer(take)
            else (readAloudEngine ?: return false).takeListeningChapterSleep = take
        }
        return true
    }

    override fun togglePlayPause() {
        readAloud?.let { commands ->
            if (_isPlaying.value) commands.pause() else commands.play()
            return
        }
        audiobook?.currentPlayer()?.let { player ->
            if (player.isPlaying) player.pause() else player.play()
            return
        }
        if (_isPlaying.value) {
            bridge?.pauseAudio()
        } else {
            val ticket = narration?.takeForUser()
            if (ticket != null) ticket.bridge.resumeAudio(ticket) else bridge?.resumeAudio()
        }
    }

    override fun stop() {
        webReadAloud?.let {
            it.stop()
            return
        }
        if (readAloud != null) {
            readAloud = null
            stopReadAloud()
            _nowPlayingInfo.value = null
            _isPlaying.value = false
            return
        }
        audiobook?.let { host ->
            host.currentPlayer()?.pause()
            host.release()
            return
        }
        narration?.let {
            stopNarration(it)
            return
        }
        bridge?.pauseAudio()
        _isPlaying.value = false
        publishNowPlayingInfo(null)
    }
}
