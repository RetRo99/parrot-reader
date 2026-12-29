package com.retro99.reader.ui.playback

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.audiobook.AudiobookPlaybackHost
import com.retro99.reader.ui.audiobook.AudiobookRemoteCommands
import com.retro99.reader.ui.audiobook.AudiobookTrackPlayer
import com.retro99.reader.ui.audiobook.LoadedAudiobook
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The sleep timer's way to whatever plays on iPhone and web. */
class IosNowPlayingProviderTest {
    private class Player : AudiobookTrackPlayer {
        var volume = 1f
        override val isPlaying = false
        override val isBuffering = false
        override val trackCount = 1
        override val currentTrackIndex = 0
        override val currentPositionMs = 0L
        override val currentTrackDurationMs = 0L
        override val speed = 1f
        override fun trackDurationsMs(): List<Long?> = emptyList()
        override fun setTracks(files: List<String>) = Unit
        override fun prepare() = Unit
        override fun play() = Unit
        override fun pause() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun seekTo(trackIndex: Int, positionMs: Long) = Unit
        override fun setSpeed(speed: Float) = Unit
        override fun setVolume(volume: Float) { this.volume = volume }
        override fun setListener(listener: AudiobookTrackPlayer.Listener?) = Unit
    }

    private class Host(val player: Player) : AudiobookPlaybackHost {
        override val currentBook: LoadedAudiobook? = null
        override fun playerFor(bookUuid: String) = player
        override fun currentPlayer() = player
        override fun isPlayingBook(bookUuid: String) = false
        override fun listTrackFiles(directory: String): List<String>? = null
        override suspend fun ensurePermission() = true
        override suspend fun start(): Result<AudiobookTrackPlayer> = Result.success(player)
        override fun setCurrentBook(serverId: String, bookUuid: String, bookTitle: String, coverUrl: String?, author: String?) = Unit
        override fun updateNowPlayingBookInfo(bookUuid: String, bookTitle: String, coverUrl: String?, author: String?) = Unit
        override fun release() = Unit
    }

    private class Commands : AudiobookRemoteCommands {
        var pauses = 0
        var plays = 0
        override fun play() { plays++ }
        override fun pause() { pauses++ }
        override fun skipForward() = Unit
        override fun skipBackward() = Unit
        override fun nextTrack() = Unit
        override fun previousTrack() = Unit
    }

    private val readAloudVolumes = mutableListOf<Float>()
    private val provider = IosNowPlayingProvider().apply {
        setReadAloudVolume = { readAloudVolumes += it }
        readAloudRunning = { false }
    }

    @Test
    fun `read aloud stopped during the fade still gets its volume back`() {
        provider.readAloud = Commands()
        provider.setVolume(0.2f)
        provider.readAloud = null
        provider.setVolume(1f)
        assertEquals(listOf(0.2f, 1f), readAloudVolumes)
    }

    @Test
    fun `read aloud and the audiobook both get the volume whichever plays`() {
        val player = Player()
        provider.audiobook = Host(player)
        provider.readAloud = Commands()
        provider.setVolume(0.5f)
        assertEquals(0.5f, player.volume)
        assertEquals(listOf(0.5f), readAloudVolumes)
    }

    @Test
    fun `an audiobook read aloud takes over from gets its volume back`() {
        val player = Player()
        provider.audiobook = Host(player)
        provider.setVolume(0.2f)
        provider.updateNowPlayingInfo(NowPlayingInfo("local", "book-1", BookType.EBOOK, "Book", null))
        assertEquals(1f, player.volume)
    }

    @Test
    fun `read aloud that reports its own session counts as playing and pauses`() {
        val commands = Commands()
        var running = true
        provider.readAloudRunning = { running }
        assertFalse(provider.isSessionPlaying)
        provider.readAloud = commands
        assertTrue(provider.isSessionPlaying)
        provider.pause()
        assertEquals(1, commands.pauses)
        running = false
        assertFalse(provider.isSessionPlaying)
    }

    @Test
    fun `web transport reports and stops only its current voice`() {
        val web = IosNowPlayingProvider()
        val old = Commands()
        val next = Commands()
        val first = NowPlayingInfo("local", "book-1", BookType.EBOOK, "First book", null)
        val second = first.copy(bookUuid = "book-2", bookTitle = "Second book")
        web.claimWebReadAloud(
            old, first,
            stop = { error("old voice stopped") },
            running = { false },
            volume = {},
            setRate = {},
            setChapterTimer = {},
        )
        web.claimWebReadAloud(
            next, second,
            stop = { web.releaseWebReadAloud(next, null) },
            running = { false },
            volume = {},
            setRate = {},
            setChapterTimer = {},
        )

        web.releaseWebReadAloud(old, null)
        web.updateWebReadAloud(old, true)
        assertEquals(second.copy(source = ListeningSource.ReadAloud), web.nowPlayingInfo.value)
        assertFalse(web.isSessionPlaying)
        web.togglePlayPause()
        assertEquals(1, next.plays)
        web.updateWebReadAloud(next, true)
        web.updateIsPlaying(false) // narration's outgoing callback
        web.togglePlayPause()
        assertEquals(1, next.pauses)

        web.stop()
        assertEquals(null, web.nowPlayingInfo.value)
        assertFalse(web.isSessionPlaying)
    }
}
