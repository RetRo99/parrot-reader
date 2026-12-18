package com.retro99.reader.ui.playback

import com.retro99.reader.ui.tts.TtsReadAloudEngine
import org.koin.core.annotation.Single

/**
 * Stopping the device voice, for whoever stops playback without knowing what is making it.
 *
 * The read-aloud engine outlives the reader screen on purpose, and a stop of the media
 * session alone leaves it with a session of its own: its synthesis in flight, its sentence
 * index and its claim on the service player (QA-BUG-0049). One stop has to reach both.
 */
fun interface ReadAloudPlayback {
    fun stop()

    val isRunning: Boolean get() = false

    /** Who asked for the voice that plays; see [NowPlayingProvider.playbackOwner]. */
    val playbackOwner: Long? get() = null

    /** See [NowPlayingProvider.revokePlayback]. */
    fun revoke(owner: Long) = Unit

    fun pause() = Unit

    fun setVolume(volume: Float) = Unit

    fun setListeningRate(session: ListeningSession, speed: Float): Boolean = false

    fun armChapterSleepTimer(take: () -> Boolean): Boolean = false
}

@Single(binds = [ReadAloudPlayback::class])
class EngineReadAloudPlayback(
    private val engine: TtsReadAloudEngine,
) : ReadAloudPlayback {
    override fun stop() = engine.stop()

    override val isRunning: Boolean get() = engine.isSessionRunning.value

    override val playbackOwner: Long? get() = engine.playbackOwner

    override fun revoke(owner: Long) = engine.revokePlayback(owner)

    override fun pause() = engine.pause()

    override fun setVolume(volume: Float) = engine.setVolume(volume)

    override fun setListeningRate(session: ListeningSession, speed: Float): Boolean = engine.setListeningRate(session, speed)

    override fun armChapterSleepTimer(take: () -> Boolean): Boolean {
        engine.takeListeningChapterSleep = take
        return true
    }
}
