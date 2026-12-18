package com.retro99.reader.ui.audiobook

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import co.touchlab.kermit.Logger
import com.retro99.server.api.audio.ByteSource
import com.retro99.server.api.audio.ChapterTimeline
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.playback.loadMediaArtwork
import com.retro99.reader.ui.tts.isMeteredNetwork
import com.retro99.reader.ui.playback.ForegroundServiceController
import com.retro99.reader.ui.playback.MediaPlaybackController
import com.retro99.reader.ui.playback.NotificationPermissionHandler
import com.retro99.reader.ui.playback.RestoreSeekMark
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlinx.coroutines.MainScope
import java.io.File

/** The audiobook player on Android: the playback service's ExoPlayer. */
@Single(binds = [AudiobookPlaybackHost::class])
class AndroidAudiobookPlaybackHost(
    @Provided private val mediaPlaybackController: MediaPlaybackController,
    @Provided private val foregroundServiceController: ForegroundServiceController,
    @Provided private val notificationPermissionHandler: NotificationPermissionHandler,
    @Provided private val context: Context,
) : AudiobookPlaybackHost {

    private val closedScreenSave = ClosedScreenSave(MainScope())
    private val artwork = AudiobookArtwork(MainScope(), { url -> loadMediaArtwork(context, url, TAG) }, ::showArtwork)
    private var watched: Pair<ExoPlayer, Player.Listener>? = null
    private var onBookEnded: ((LoadedAudiobook) -> Unit)? = null
    private var endWatch: Pair<ExoPlayer, Player.Listener>? = null
    private val naturalEnd = NaturalEnd()

    init {
        // The service going (mini player close, notification, release()): its player still holds the place.
        mediaPlaybackController.addOnServiceDestroyedListener {
            checkpointAndDetach()
            unwatchEnd()
            artwork.cancel()
            AudiobookChapterNowPlaying.clear()
        }
    }

    override val supportsSkipSilence: Boolean get() = true
    override val supportsVolumeBoost: Boolean get() = true

    override val currentBook: LoadedAudiobook?
        get() = mediaPlaybackController.currentPlayingBook?.takeIf { it.bookType == BookType.AUDIOBOOK }
            ?.let { LoadedAudiobook(it.serverId, it.bookUuid) }

    override fun playerFor(bookUuid: String): AudiobookTrackPlayer? =
        if (currentBook?.bookUuid == bookUuid && mediaPlaybackController.currentPlayer?.currentMediaItem?.localConfiguration?.tag === AudiobookTrackTag) {
            currentPlayer()
        } else null

    override fun currentPlayer(): AudiobookTrackPlayer? = mediaPlaybackController.currentPlayer?.let(::ExoAudiobookTrackPlayer)

    override fun isPlayingBook(bookUuid: String): Boolean = playerFor(bookUuid) != null && mediaPlaybackController.isPlayingBook(bookUuid)

    override fun listTrackFiles(directory: String): List<String>? {
        val dir = File(directory)
        if (!dir.exists() || !dir.isDirectory) return null
        return dir.listFiles()?.filter { it.isFile }?.map { it.path } ?: emptyList()
    }

    override fun openTrackFile(path: String): ByteSource? = FileByteSource.open(path)

    override fun isMetered(): Boolean = isMeteredNetwork(context)

    override suspend fun ensurePermission(): Boolean = notificationPermissionHandler.ensurePermission()

    override suspend fun start(): Result<AudiobookTrackPlayer> {
        val serviceReadyDeferred = mediaPlaybackController.prepareServiceReady()
        val serviceStarted = foregroundServiceController.startService()
        if (!serviceStarted) return Result.failure(AudiobookStartException("Failed to start playback service"))

        val servicePlayer = mediaPlaybackController.awaitServiceReady(serviceReadyDeferred)
        if (servicePlayer == null) {
            foregroundServiceController.stopService()
            return Result.failure(AudiobookStartException("Playback service did not start in time"))
        }
        // A service narration used may still hold its chapter offset.
        mediaPlaybackController.takeServiceFromNarration()
        return Result.success(attachPlayer(servicePlayer))
    }

    /** Android Auto already has the bound service and cannot start it from a background activity. */
    internal fun attachPlayer(servicePlayer: ExoPlayer): AudiobookTrackPlayer {
        watchEnd(servicePlayer)
        return ExoAudiobookTrackPlayer(servicePlayer)
    }

    override fun setCurrentBook(serverId: String, bookUuid: String, bookTitle: String, coverUrl: String?, author: String?) {
        mediaPlaybackController.setCurrentPlayingBook(
            serverId = serverId,
            bookUuid = bookUuid,
            bookType = BookType.AUDIOBOOK,
            bookTitle = bookTitle,
            coverUrl = coverUrl,
        )
        mediaPlaybackController.serviceInstance?.updateMetadata(
            bookTitle = bookTitle,
            serverId = serverId,
            bookUuid = bookUuid,
            bookType = BookType.AUDIOBOOK,
        )
        artwork.setBook(bookUuid, coverUrl)
    }

    override fun updateNowPlayingBookInfo(bookUuid: String, bookTitle: String, coverUrl: String?, author: String?) {
        mediaPlaybackController.updateNowPlayingBookInfo(bookUuid = bookUuid, bookTitle = bookTitle, coverUrl = coverUrl)
        artwork.setBook(bookUuid, coverUrl)
    }

    private fun showArtwork(cover: ByteArray) {
        showArtworkOn(mediaPlaybackController.currentPlayer ?: return, cover, TAG)
    }

    override fun saveWhileClosed(save: (suspend (AudiobookTrackPlayer) -> Unit)?) {
        unwatch()
        mediaPlaybackController.onAudiobookTakeover = null
        val player = mediaPlaybackController.currentPlayer
        if (save == null || player == null) {
            closedScreenSave.set(null)
            return
        }
        val trackPlayer = ExoAudiobookTrackPlayer(player)
        closedScreenSave.set { save(trackPlayer) }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) closedScreenSave.onStopped(hasTracks = player.mediaItemCount > 0)
            }
        }
        player.addListener(listener)
        watched = player to listener
        mediaPlaybackController.onAudiobookTakeover = ::checkpointAndDetach
    }

    internal fun checkpointAndDetach() {
        val player = watched?.first
        closedScreenSave.onStopped(hasTracks = player?.currentMediaItem?.localConfiguration?.tag === AudiobookTrackTag, last = true)
        unwatch()
        mediaPlaybackController.onAudiobookTakeover = null
    }

    override fun setOnBookEnded(callback: ((LoadedAudiobook) -> Unit)?) {
        onBookEnded = callback
    }

    /**
     * The service player playing to its last track's end while the person wants it playing (paused,
     * stopped by the sleep timer, or skipped to the end, it does not) reports the book, whether or not a screen is open.
     */
    private fun watchEnd(player: ExoPlayer) {
        if (endWatch?.first === player) return
        unwatchEnd()
        val listener = object : Player.Listener {
            // From the player, so a seek from the notification or a headset counts as well as the screen's.
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    val left = player.duration.takeIf { it != C.TIME_UNSET }?.let { it - newPosition.positionMs } ?: 0L
                    naturalEnd.onSeek(left.coerceAtLeast(0L))
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState != Player.STATE_ENDED || !player.playWhenReady) return
                if (player.currentMediaItem?.localConfiguration?.tag !== AudiobookTrackTag) return
                // Seeking to the end also ends the book, with playWhenReady still on: that is no reason to start the next one.
                if (!naturalEnd.isNatural()) return
                currentBook?.let { book -> onBookEnded?.invoke(book) }
            }
        }
        player.addListener(listener)
        endWatch = player to listener
    }

    private fun unwatchEnd() {
        endWatch?.let { (player, listener) -> player.removeListener(listener) }
        endWatch = null
    }

    private fun unwatch() {
        watched?.let { (player, listener) -> player.removeListener(listener) }
        watched = null
    }

    // The service's destroy listener runs the closed screen's save, if any.
    override fun release() {
        artwork.cancel()
        AudiobookChapterNowPlaying.clear()
        foregroundServiceController.stopService()
    }
}

internal class ExoAudiobookTrackPlayer(private val player: ExoPlayer) : AudiobookTrackPlayer {

    override val hasPlaybackError: Boolean get() = player.playerError != null
    override val chapterTimeline: ChapterTimeline? get() = AudiobookChapterNowPlaying.timelineFor(player)

    private var exoListener: Player.Listener? = null

    override val isPlaying: Boolean get() = player.isPlaying
    override val isBuffering: Boolean get() = player.playbackState == Player.STATE_BUFFERING
    override val currentTrackIndex: Int get() = player.currentMediaItemIndex
    override val currentPositionMs: Long get() = player.currentPosition.coerceAtLeast(0L)
    override val currentTrackDurationMs: Long get() = player.duration.coerceAtLeast(0L)
    override val trackCount: Int get() = player.mediaItemCount
    override val speed: Float get() = player.playbackParameters.speed

    override fun trackDurationsMs(): List<Long?> {
        val timeline = player.currentTimeline
        val window = Timeline.Window()
        return List(timeline.windowCount) { index ->
            timeline.getWindow(index, window).durationMs
                .takeIf { durationMs -> durationMs != C.TIME_UNSET && durationMs >= 0 }
        }
    }

    override fun setTracks(files: List<String>) {
        val mediaItems = files.map { path ->
            val file = File(path)
            MediaItem.Builder()
                .setUri(file.toURI().toString())
                .setMediaId(file.name)
                .setTag(AudiobookTrackTag)
                .build()
        }
        player.setMediaItems(mediaItems)
    }

    override fun prepare() = player.prepare()
    override fun play() = player.play()
    override fun pause() = player.pause()
    override fun seekTo(positionMs: Long) = player.seekTo(positionMs)
    override fun seekTo(trackIndex: Int, positionMs: Long) = player.seekTo(trackIndex, positionMs)
    override fun restoreTo(trackIndex: Int, positionMs: Long) {
        RestoreSeekMark.set(trackIndex, positionMs)
        player.seekTo(trackIndex, positionMs)
    }
    override fun seekForward() = player.seekForward()
    override fun seekBack() = player.seekBack()
    override fun seekToNextTrack() = player.seekToNextMediaItem()
    override fun seekToPreviousTrack() = player.seekToPreviousMediaItem()

    override fun setChapters(timeline: ChapterTimeline?, bookTitle: String, author: String?) {
        AudiobookChapterNowPlaying.set(player, timeline, bookTitle, author)
    }

    override fun setSpeed(speed: Float) {
        player.playbackParameters = PlaybackParameters(speed)
    }

    override fun setVolume(volume: Float) {
        player.volume = volume
    }

    override fun setListener(listener: AudiobookTrackPlayer.Listener?) {
        exoListener?.let(player::removeListener)
        exoListener = listener?.let { target ->
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    target.onBufferingChanged(playbackState == Player.STATE_BUFFERING)
                    if (playbackState == Player.STATE_READY) target.onReady()
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) = target.onIsPlayingChanged(isPlaying)

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) =
                    target.onTrackChanged(player.currentMediaItemIndex)

                override fun onPlayerError(error: PlaybackException) {
                    Logger.e(error) { "Audiobook playback error" }
                    target.onError(error.message)
                }
            }.also(player::addListener)
        }
    }
}

private const val TAG = "AudiobookPlaybackHost"
