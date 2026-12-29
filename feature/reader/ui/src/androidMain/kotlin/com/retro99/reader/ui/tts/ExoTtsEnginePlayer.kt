package com.retro99.reader.ui.tts

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.retro99.reader.ui.playback.ForegroundServiceController
import com.retro99.reader.ui.playback.MediaPlaybackController
import com.retro99.reader.ui.playback.setArtworkDataIfSmall
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** [TtsEnginePlayer] over a real ExoPlayer. */
internal class ExoTtsEnginePlayer(internal val player: ExoPlayer, context: Context? = null) : TtsEnginePlayer {

    /** RA-14: keeps the CPU up through a live wait, which Media3's own wake mode does not cover. */
    private val liveWaitLock = context?.getSystemService(PowerManager::class.java)
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Parrot:ReadAloudLiveWait")
        ?.apply { setReferenceCounted(false) }

    private val liveWaitListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val lock = liveWaitLock ?: return
            if (holdsLiveWaitWakeLock(player.playWhenReady, player.playbackState)) {
                lock.acquire(LIVE_WAIT_WAKE_LOCK_TIMEOUT_MS)
            } else if (lock.isHeld) {
                lock.release()
            }
        }
    }

    init {
        if (liveWaitLock != null) player.addListener(liveWaitListener)
    }

    private val adapters = mutableMapOf<TtsEnginePlayerListener, Player.Listener>()

    override val durationMs: Long
        get() = player.duration

    override val currentMediaId: String?
        get() = player.currentMediaItem?.mediaId

    override val itemCount: Int
        get() = player.mediaItemCount

    override fun hasNextItem(): Boolean = player.hasNextMediaItem()

    override fun addListener(listener: TtsEnginePlayerListener) {
        val adapter = adapters.getOrPut(listener) { adapterFor(listener) }
        player.addListener(adapter)
    }

    override fun removeListener(listener: TtsEnginePlayerListener) {
        adapters.remove(listener)?.let(player::removeListener)
    }

    override fun setPlaybackParameters(speed: Float, pitch: Float) {
        player.playbackParameters = PlaybackParameters(speed, pitch)
    }

    override fun setVolume(volume: Float) {
        player.volume = volume
    }

    override fun setItems(items: List<TtsEnginePlayerItem>) {
        player.setMediaItems(items.map(::mediaItemFor))
    }

    override fun addItem(item: TtsEnginePlayerItem) {
        player.addMediaItem(mediaItemFor(item))
    }

    override fun clearItems() {
        player.clearMediaItems()
    }

    override fun prepare() {
        player.prepare()
    }

    override fun play() {
        player.play()
    }

    override fun pause() {
        player.pause()
    }

    override fun stop() {
        player.stop()
    }

    override fun seekTo(positionMs: Long) {
        player.seekTo(positionMs)
    }

    override fun release() {
        player.removeListener(liveWaitListener)
        liveWaitLock?.takeIf { lock -> lock.isHeld }?.release()
        player.release()
    }

    /**
     * The wrapped player is about to stop existing — its service is being destroyed — so
     * every listener is told before it becomes unusable, and none is kept afterwards.
     */
    fun notifyPlayerGone() {
        val gone = adapters.keys.toList()
        adapters.clear()
        gone.forEach(TtsEnginePlayerListener::onPlayerGone)
    }

    private fun mediaItemFor(item: TtsEnginePlayerItem): MediaItem = ttsMediaItem(item)

    private fun adapterFor(listener: TtsEnginePlayerListener): Player.Listener =
        object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                listener.onItemTransition(
                    mediaId = mediaItem?.mediaId,
                    // AUTO: the previous item played out; seeks and new playlists don't.
                    isAutoAdvance = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
                )
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (
                    reason == Player.DISCONTINUITY_REASON_SEEK ||
                    reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
                ) {
                    listener.onSeeked(newPosition.positionMs)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                listener.onIsPlayingChanged(isPlaying)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                listener.onPlayWhenReadyChanged(playWhenReady)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_ENDED -> listener.onEnded()
                    Player.STATE_READY -> listener.onReady()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                listener.onError(error)
            }
        }

}

/**
 * Produces the engine's players: the media service's one for notification playback, a
 * local one otherwise.
 */
@Single(binds = [TtsEnginePlayerProvider::class])
class ExoTtsEnginePlayerProvider(
    @Provided private val context: Context,
    private val mediaPlaybackController: MediaPlaybackController,
    private val foregroundServiceController: ForegroundServiceController,
) : TtsEnginePlayerProvider {

    /** One wrapper per service player, so re-acquiring it stays the same instance. */
    private var servicePlayerWrapper: Pair<ExoPlayer, ExoTtsEnginePlayer>? = null

    init {
        // The service's player stops existing with the service. Whoever holds the wrapper
        // has to be told, or it keeps a player that answers nothing (TTS-F32).
        mediaPlaybackController.addOnServiceDestroyedListener {
            val wrapper = servicePlayerWrapper?.second
            servicePlayerWrapper = null
            wrapper?.notifyPlayerGone()
        }
    }

    override suspend fun notificationPlayer(): TtsEnginePlayer? {
        var servicePlayer = mediaPlaybackController.currentPlayer
        if (servicePlayer == null) {
            val serviceReady = mediaPlaybackController.prepareServiceReady()
            if (!foregroundServiceController.startService()) return null
            servicePlayer = mediaPlaybackController.awaitServiceReady(serviceReady)
            if (servicePlayer == null) {
                foregroundServiceController.stopService()
                return null
            }
        }
        return wrap(servicePlayer)
    }

    override fun createLocalPlayer(): TtsEnginePlayer {
        return ExoTtsEnginePlayer(newSpokenPlayer(context), context)
    }

    internal fun wrap(servicePlayer: ExoPlayer): ExoTtsEnginePlayer {
        servicePlayerWrapper?.let { (player, wrapper) ->
            if (player === servicePlayer) return wrapper
        }
        return ExoTtsEnginePlayer(servicePlayer, context).also { wrapper ->
            servicePlayerWrapper = servicePlayer to wrapper
        }
    }
}

/**
 * RA-14: whether the read-aloud player must hold its own wake lock. Media3's wake mode
 * holds one only while the player is ready or buffering; in a live wait the player has
 * played its last sentence and is ended while it is still meant to be playing.
 */
internal fun holdsLiveWaitWakeLock(playWhenReady: Boolean, playbackState: Int): Boolean =
    playWhenReady && playbackState == Player.STATE_ENDED

/** A backstop: each new event takes it again, so only a wait that never ends lets it lapse. */
private const val LIVE_WAIT_WAKE_LOCK_TIMEOUT_MS = 10 * 60_000L

internal fun ttsMediaItem(item: TtsEnginePlayerItem): MediaItem {
    val metadata = MediaMetadata.Builder()
        .setTitle(item.title)
        .setArtist(item.artist)
        .setDisplayTitle(item.displayTitle)
        .apply {
            item.partStartMs?.let { start -> setExtras(Bundle().apply { putLong(PART_START_KEY, start) }) }
            setArtworkDataIfSmall(item.artworkData, TAG)
        }
        .build()
    return MediaItem.Builder()
        .setMediaId(item.mediaId)
        .setUri(Uri.fromFile(item.file.toFile()))
        .setMediaMetadata(metadata)
        .apply {
            // RA-25: only a priming recorded when the file was written; a file without the record plays whole.
            if (item.clipStartUs > 0L) {
                setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(item.clipStartUs).build())
            }
        }
        .build()
}

/** The media item's extra that carries [TtsEnginePlayerItem.partStartMs] to the session player. */
internal const val PART_START_KEY = "partStartMs"

/** Kept as the engine's tag so the artwork size warning logs where it always did. */
private const val TAG = "TtsReadAloudEngine"

/**
 * Audio attributes of every spoken player in Parrot: read aloud, the media service's player (audiobooks,
 * Audiobookshelf, media overlays), word and voice clips. Media3 pauses a player on a transient duck (another
 * app's short sound, a navigation prompt) only when its content type is speech, and the pause lasts as long as
 * the other sound; any other type lowers the volume instead and the voice goes on (QA-BUG-1078). A transient
 * or full loss pauses for every type. Set where a player is built, never switched at run time.
 */
internal fun spokenAudioAttributes(): AudioAttributes =
    AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_UNKNOWN)
        .build()

/** A private player for spoken audio, with [spokenAudioAttributes] and audio focus. */
internal fun newSpokenPlayer(context: Context): ExoPlayer =
    ExoPlayer.Builder(context).build().apply { setAudioAttributes(spokenAudioAttributes(), true) }
