package com.retro99.reader.ui.playback

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.SharingStarted
import org.koin.core.annotation.Single

/**
 * Android implementation of NowPlayingProvider.
 * Wraps MediaPlaybackController to expose now-playing state to common UI components.
 */
@Single(binds = [NowPlayingProvider::class])
class AndroidNowPlayingProvider(
    private val mediaPlaybackController: MediaPlaybackController,
    private val readAloud: ReadAloudPlayback,
) : NowPlayingProvider {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override val nowPlayingInfo: StateFlow<NowPlayingInfo?> =
        mediaPlaybackController.nowPlayingBook
            .map { info ->
                info?.let {
                    NowPlayingInfo(
                        serverId = it.serverId,
                        bookUuid = it.bookUuid,
                        bookType = it.bookType,
                        bookTitle = it.bookTitle ?: "Playing...",
                        coverUrl = it.coverUrl,
                        source = it.source,
                    )
                }
            }
            .stateIn(scope, SharingStarted.Eagerly, null)

    override val isPlaying: StateFlow<Boolean> = mediaPlaybackController.isPlaying

    // The device voice's owner, or the media player's (narration, audiobooks): at most one of them plays (QA-BUG-1070).
    override val playbackOwner: Long? get() = readAloud.playbackOwner ?: mediaPlaybackController.playbackOwner

    override val keepsMediaOwner: Boolean get() = true
    override val showsUnownedMediaPreparation: Boolean get() = true

    override fun revokePlayback(owner: Long) {
        val owns = readAloud.playbackOwner == owner
        readAloud.revoke(owner)
        val ownsMedia = mediaPlaybackController.revokePlayback(owner)
        // Its voice also holds the media session: one stop, both (QA-BUG-0049).
        if (owns || ownsMedia) stop()
    }

    override val isSessionPlaying: Boolean
        get() = mediaPlaybackController.isPlaying.value || readAloud.isRunning

    override fun pause() {
        // The engine's pause, because a raw player pause leaves a synthesis gap to go on reading.
        if (readAloud.isRunning) readAloud.pause() else mediaPlaybackController.pause()
    }

    override fun setVolume(volume: Float) {
        readAloud.setVolume(volume)
        mediaPlaybackController.setVolume(volume)
    }

    override val positionMs: Long? get() = if (readAloud.isRunning) null else mediaPlaybackController.getCurrentPosition()

    override fun seekBack(ms: Long) {
        if (!readAloud.isRunning) mediaPlaybackController.seekBack(ms)
    }

    override fun setListeningSpeed(session: ListeningSession, speed: Float): Boolean {
        if (nowPlayingInfo.value?.listeningSession != session) return false
        return when (session.source) {
            ListeningSource.ReadAloud -> readAloud.setListeningRate(session, speed)
            ListeningSource.Audiobook, ListeningSource.Narration -> mediaPlaybackController.setListeningSpeed(session, speed)
        }
    }

    override fun supportsChapterSleepTimer(session: ListeningSession): Boolean =
        session.source != ListeningSource.Audiobook && nowPlayingInfo.value?.listeningSession == session

    private var narrationChapterTimer: (() -> Boolean)? = null

    init {
        scope.launch {
            mediaPlaybackController.detachedNarrationChapterCompleted.collect {
                if (nowPlayingInfo.value?.source == ListeningSource.Narration && narrationChapterTimer?.invoke() == true) {
                    narrationChapterTimer = null
                    mediaPlaybackController.pause()
                }
            }
        }
    }

    override fun armChapterSleepTimer(session: ListeningSession, take: () -> Boolean): Boolean {
        if (!supportsChapterSleepTimer(session)) return false
        if (session.source == ListeningSource.ReadAloud) return readAloud.armChapterSleepTimer(take)
        narrationChapterTimer = take
        return true
    }

    override fun togglePlayPause() {
        if (mediaPlaybackController.isPlaying.value) {
            mediaPlaybackController.pause()
        } else {
            mediaPlaybackController.play()
        }
    }

    override fun stop() {
        // The device voice has a session of its own behind the media session, so stopping
        // the player alone would leave it synthesising and holding the service player
        // (QA-BUG-0049). One stop, both.
        readAloud.stop()
        mediaPlaybackController.stop()
        mediaPlaybackController.clearCurrentPlayingBook()
    }
}

