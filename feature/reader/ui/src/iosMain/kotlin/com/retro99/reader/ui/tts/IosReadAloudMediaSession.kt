@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.audiobook.AudiobookRemoteCommands
import com.retro99.reader.ui.playback.IosNowPlayingProvider
import com.retro99.reader.ui.playback.ListeningSource
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.reader.ui.playback.NowPlayingOwnership
import com.retro99.reader.ui.playback.NowPlayingOwnership.Owner
import com.retro99.reader.ui.playback.nowPlayingLabels
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.Foundation.NSData
import platform.Foundation.create

/** Read aloud's lock screen and Control Center; Swift implements it on NowPlayingInfo.swift. */
interface ReadAloudNowPlaying {
    /** [title] and [artist] from [nowPlayingLabels]. */
    fun show(title: String, artist: String, commands: ReadAloudRemoteCommands)

    /** The cover, in any image format UIImage reads. */
    fun showArtwork(image: NSData)
    fun update(durationSeconds: Double, elapsedSeconds: Double, rate: Double)
    fun clear()
}

/** The lock screen's buttons, and its scrubber: a place in the chapter. */
interface ReadAloudRemoteCommands : AudiobookRemoteCommands {
    fun seekTo(positionSeconds: Double)

    /** A Stop from a headset or Bluetooth device; not `stop`, which is the session's own teardown. */
    fun requestStop()
}

/** Swift registers its [ReadAloudNowPlaying] here at launch (iOSApp.swift). */
object ReadAloudNowPlayingRegistry {
    var bridge: ReadAloudNowPlaying? = null
        private set

    fun register(bridge: ReadAloudNowPlaying) {
        this.bridge = bridge
    }
}

/**
 * [ReadAloudMediaSession] on iPhone's Now Playing. As on Android, play and pause go straight
 * to the [player], and the engine hears of them through its player listener; skip and
 * next/previous track become next/previous sentence requests, and the scrubber a place in the
 * chapter, which the engine seeks to as the in-app chapter scrubber does (RA-20).
 */
class IosReadAloudMediaSession(
    /** The mini player's state; read aloud reports its book and play state there. */
    private val miniPlayer: IosNowPlayingProvider? = null,
    private val ownership: NowPlayingOwnership = NowPlayingOwnership.shared,
    private val deactivateSession: () -> Unit = { AVAudioSession.sharedInstance().setActive(false, AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, null) },
    private val nowPlaying: () -> ReadAloudNowPlaying? = { ReadAloudNowPlayingRegistry.bridge },
) : ReadAloudMediaSession, ReadAloudRemoteCommands {

    private var playingBookUuid: String? = null

    // What prepare() showed, so the lock screen can be put back after an audiobook took it and left (QA-BUG-1206).
    private var active = false
    private var labels: com.retro99.reader.ui.playback.NowPlayingLabels? = null
    private var cover: ByteArray? = null
    private val scope = MainScope()

    // Test hook: where the resumer's hop to the main thread goes.
    internal var onMain: (() -> Unit) -> Unit = { block -> scope.launch { block() } }

    init {
        // Off the caller's thread: an audiobook's release() may come from anywhere.
        ownership.onRegain(Owner.READ_ALOUD) { onMain { regainLockScreen() } }
    }

    private val nextRequests = MutableSharedFlow<Unit>(extraBufferCapacity = REQUEST_BUFFER)
    private val previousRequests = MutableSharedFlow<Unit>(extraBufferCapacity = REQUEST_BUFFER)
    private val positionRequests = MutableSharedFlow<Long>(extraBufferCapacity = REQUEST_BUFFER)
    private val stopCommandRequests = MutableSharedFlow<Unit>(extraBufferCapacity = REQUEST_BUFFER)
    private var timeline: TtsChapterTimeline? = null
    private var sentenceIndex = 0

    private val playerListener = object : TtsEnginePlayerListener {
        override fun onItemTransition(mediaId: String?, isAutoAdvance: Boolean) = Unit
        override fun onSeeked(positionMs: Long) = publish()
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (playingBookUuid != null) miniPlayer?.updateIsPlaying(isPlaying)
            publish()
        }
        override fun onEnded() = Unit
        override fun onReady() = Unit
        override fun onError(error: Throwable) = Unit
    }

    /** The player the lock screen's play and pause act on; R5b's player provider sets it. */
    var player: AvTtsEnginePlayer? = null
        set(value) {
            field?.removeListener(playerListener)
            field = value
            value?.addListener(playerListener)
        }

    override val nextSentenceRequests: Flow<Unit> get() = nextRequests
    override val previousSentenceRequests: Flow<Unit> get() = previousRequests
    override val chapterPositionRequests: Flow<Long> get() = positionRequests
    override val stopRequests: Flow<Unit> get() = stopCommandRequests

    override fun prepare(bookTitle: String, chapterTitle: String?, coverArtwork: ByteArray?) {
        if (nowPlaying() == null) return
        ownership.beginSessionUse(Owner.READ_ALOUD)
        active = true
        labels = nowPlayingLabels(bookTitle, chapterTitle, author = null)
        cover = coverArtwork
        showOnLockScreen()
    }

    private fun showOnLockScreen() {
        val bridge = nowPlaying() ?: return
        val shown = labels ?: return
        ownership.claim(Owner.READ_ALOUD)
        bridge.show(shown.title, shown.artist, this)
        cover?.takeIf { it.isNotEmpty() }?.let { bridge.showArtwork(it.toNSData()) }
        publish()
    }

    // The audiobook that took the lock screen was released: read aloud, still going, puts its controls back.
    private fun regainLockScreen() {
        // Only if still free: another player may have claimed it while this hop was queued.
        if (active && ownership.claimIfFree(Owner.READ_ALOUD)) showOnLockScreen()
    }

    override fun updateTimeline(chapterTimeline: TtsChapterTimeline, sentenceIndex: Int) {
        timeline = chapterTimeline
        this.sentenceIndex = sentenceIndex
        publish()
    }

    override fun setPlayingBook(serverId: String, bookUuid: String, bookType: BookType, bookTitle: String?) {
        val provider = miniPlayer ?: return
        playingBookUuid = bookUuid
        provider.readAloud = this
        provider.updateNowPlayingInfo(NowPlayingInfo(serverId, bookUuid, bookType, bookTitle.orEmpty(), coverUrl = null, source = ListeningSource.ReadAloud))
        provider.updateIsPlaying(player?.isPlaying == true)
    }

    override fun stop() {
        miniPlayer?.let { provider ->
            if (playingBookUuid != null && provider.nowPlayingInfo.value?.bookUuid == playingBookUuid) {
                provider.readAloud = null
                provider.updateNowPlayingInfo(null)
                provider.updateIsPlaying(false)
            }
        }
        playingBookUuid = null
        // As Android's service stop: the engine has let go of the player, which must not play on (QA-BUG-0289).
        player?.run {
            stop()
            clearItems()
        }
        player = null
        timeline = null
        // An audiobook that took the lock screen after prepare() keeps it (QA-BUG-1206).
        val wasActive = active
        active = false
        labels = null
        cover = null
        ownership.endSessionUse(Owner.READ_ALOUD)
        if (ownership.release(Owner.READ_ALOUD)) {
            nowPlaying()?.clear()
            ownership.handBack(Owner.READ_ALOUD) // an audiobook still playing gets its controls back
        }
        // The last player out switches the shared session off; an audiobook released earlier left it on for us (QA-BUG-1209).
        if (wasActive && !ownership.sessionUsedByOther(Owner.READ_ALOUD)) deactivateSession()
    }

    override fun play() {
        player?.play()
    }

    override fun pause() {
        player?.pause()
    }

    override fun skipForward() = nextTrack()
    override fun skipBackward() = previousTrack()

    override fun nextTrack() {
        nextRequests.tryEmit(Unit)
    }

    override fun previousTrack() {
        previousRequests.tryEmit(Unit)
    }

    override fun seekTo(positionSeconds: Double) {
        positionRequests.tryEmit((positionSeconds * MS_PER_SECOND).toLong())
    }

    override fun requestStop() {
        stopCommandRequests.tryEmit(Unit)
    }

    private fun publish() {
        if (!ownership.owns(Owner.READ_ALOUD)) return
        val chapter = timeline ?: return
        val current = player
        val elapsedMs = chapter.chapterPositionMs(
            sentenceIndex = sentenceIndex,
            sentencePositionMs = current?.currentPositionMs ?: 0L,
            sentenceDurationMs = current?.durationMs ?: 0L,
            partStartMs = current?.currentPartStartMs,
            speed = current?.speed ?: 1f,
            itemSentenceIndex = ttsItemSentenceIndex(current?.currentMediaId),
        )
        // The timeline is already in heard time: the player's own speed would run the clock again (F20b).
        val rate = if (current?.isPlaying == true) 1.0 else 0.0
        nowPlaying()?.update(chapter.durationMs / MS_PER_SECOND, elapsedMs / MS_PER_SECOND, rate)
    }

    private fun ByteArray.toNSData(): NSData =
        usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

    private companion object {
        const val REQUEST_BUFFER = 8
        const val MS_PER_SECOND = 1000.0
    }
}
