package com.retro99.reader.ui.tts

import com.retro99.reader.ui.audiobook.AudiobookRemoteCommands
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.yield
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSRunLoop
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.runUntilDate
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AvTtsEnginePlayerTest {

    private val dir = "${NSTemporaryDirectory()}av-tts-player-test".toPath()
    private val players = mutableListOf<AvTtsEnginePlayer>()

    private class Recorder : TtsEnginePlayerListener {
        val transitions = mutableListOf<Pair<String?, Boolean>>()
        val seeks = mutableListOf<Long>()
        var ended = 0
        val errors = mutableListOf<Throwable>()

        override fun onItemTransition(mediaId: String?, isAutoAdvance: Boolean) {
            transitions += mediaId to isAutoAdvance
        }

        override fun onSeeked(positionMs: Long) {
            seeks += positionMs
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = Unit
        override fun onEnded() {
            ended++
        }

        override fun onReady() = Unit
        override fun onError(error: Throwable) {
            errors += error
        }
    }

    @AfterTest
    fun tearDown() {
        players.forEach(AvTtsEnginePlayer::release)
    }

    @Test
    fun `three files play in order then end`() {
        val (player, recorder) = start(items(durationMs = 300))

        assertTrue(waitUntil { recorder.ended == 1 }, "never ended: ${recorder.transitions} ${recorder.errors}")
        assertEquals(
            listOf<Pair<String?, Boolean>>("s:0" to false, "s:1" to true, "s:2" to true),
            recorder.transitions,
        )
        assertFalse(player.isPlaying)
        assertTrue(recorder.errors.isEmpty(), "${recorder.errors}")
    }

    @Test
    fun `a seek is no automatic advance and keeps the item`() {
        val (player, recorder) = start(items(durationMs = 600))
        assertTrue(waitUntil { player.currentPositionMs > 50 }, "playhead did not move")

        player.seekTo(400)

        assertEquals(listOf(400L), recorder.seeks)
        assertEquals("s:0", player.currentMediaId)
        assertTrue(player.currentPositionMs >= 400, "position ${player.currentPositionMs}")
        assertTrue(waitUntil { recorder.ended == 1 })
        // The stopped segment's completion must not count as playing out item 0.
        assertEquals(
            listOf<Pair<String?, Boolean>>("s:0" to false, "s:1" to true, "s:2" to true),
            recorder.transitions,
        )
    }

    @Test
    fun `rate shortens the wall clock time and pitch does not`() {
        val normal = timeToEnd(speed = 1f, pitch = 1f)
        val fast = timeToEnd(speed = 1.5f, pitch = 1f)
        val higher = timeToEnd(speed = 1f, pitch = 1.2f)

        println("AvTtsEnginePlayerTest rendered ms: 1x=$normal 1.5x=$fast pitch1.2=$higher")
        assertTrue(fast < normal * 0.85, "1.5x took $fast, 1x took $normal")
        assertTrue(higher > normal * 0.9, "pitch 1.2 took $higher, 1x took $normal")
    }

    @Test
    fun `interruptions pause and resume and an unplugged route only pauses`() {
        val center = NSNotificationCenter()
        val (player, _) = start(items(durationMs = 3_000), center)
        assertTrue(player.isPlaying)

        center.post(AVAudioSessionInterruptionNotification, AVAudioSessionInterruptionTypeKey to AVAudioSessionInterruptionTypeBegan)
        assertTrue(waitUntil { !player.isPlaying }, "began did not pause")

        center.post(
            AVAudioSessionInterruptionNotification,
            AVAudioSessionInterruptionTypeKey to AVAudioSessionInterruptionTypeEnded,
            AVAudioSessionInterruptionOptionKey to AVAudioSessionInterruptionOptionShouldResume,
        )
        assertTrue(waitUntil { player.isPlaying }, "ended with shouldResume did not resume")

        center.post(AVAudioSessionRouteChangeNotification, AVAudioSessionRouteChangeReasonKey to AVAudioSessionRouteChangeReasonOldDeviceUnavailable)
        assertTrue(waitUntil { !player.isPlaying }, "unplugged route did not pause")

        // No interruption was running: a stray "ended" must not start the book again.
        center.post(
            AVAudioSessionInterruptionNotification,
            AVAudioSessionInterruptionTypeKey to AVAudioSessionInterruptionTypeEnded,
            AVAudioSessionInterruptionOptionKey to AVAudioSessionInterruptionOptionShouldResume,
        )
        pump(200)
        assertFalse(player.isPlaying)
    }

    @Test
    fun `media session publishes the chapter and turns skips into sentence requests`() = runBlocking {
        val bridge = FakeNowPlaying()
        val session = IosReadAloudMediaSession { bridge }
        val timeline = TtsChapterTimeline.fromDurations(listOf(1_000L, 2_000L, 3_000L))

        session.prepare("Book", "Chapter 1", byteArrayOf(1, 2, 3))
        session.updateTimeline(timeline, sentenceIndex = 2)

        assertEquals("Chapter 1 / Book", bridge.shown)
        assertEquals(3uL, bridge.artworkLength)
        assertEquals(Triple(6.0, 3.0, 0.0), bridge.updates.last())

        val next = async { session.nextSentenceRequests.first() }
        yield()
        bridge.commands!!.skipForward()
        next.await()

        session.stop()
        assertTrue(bridge.cleared)
    }

    /**
     * QA-BUG-0289: the engine's stop (Next chapter) ends a shared player through the session. It kept playing, so the next
     * chapter's start never turned it from not playing to playing, the engine never heard it start, and the start deadline
     * paused it 30 s later.
     */
    @Test
    fun `a media session stop stops its player`() {
        val (player, _) = start(items(durationMs = 3_000, tag = "session-stop"))
        assertTrue(waitUntil { player.isPlaying }, "never started")
        val session = IosReadAloudMediaSession { FakeNowPlaying() }
        session.player = player
        session.stop()
        assertFalse(player.isPlaying, "The session's stop left its player playing")
    }

    private class FakeNowPlaying : ReadAloudNowPlaying {
        var shown: String? = null
        var commands: AudiobookRemoteCommands? = null
        var artworkLength = 0uL
        val updates = mutableListOf<Triple<Double, Double, Double>>()
        var cleared = false

        override fun show(title: String, artist: String, commands: ReadAloudRemoteCommands) {
            shown = "$title / $artist"
            this.commands = commands
        }

        override fun showArtwork(image: NSData) {
            artworkLength = image.length
        }

        override fun update(durationSeconds: Double, elapsedSeconds: Double, rate: Double) {
            updates += Triple(durationSeconds, elapsedSeconds, rate)
        }

        override fun clear() {
            cleared = true
        }
    }

    /** Audio time rendered from play to the end: the wall-clock time a listener would wait. */
    private fun timeToEnd(speed: Float, pitch: Float): Long {
        val player = AvTtsEnginePlayer(NSNotificationCenter(), offline = true).also(players::add)
        val recorder = Recorder()
        player.addListener(recorder)
        player.setPlaybackParameters(speed, pitch)
        player.setItems(items(durationMs = 500, tag = "$speed-$pitch"))
        player.prepare()
        val renderedBefore = renderedMs
        player.play()
        assertTrue(waitUntil { recorder.ended == 1 }, "never ended at $speed/$pitch: ${recorder.errors}")
        players.remove(player)
        player.release()
        return renderedMs - renderedBefore
    }

    private fun start(
        items: List<TtsEnginePlayerItem>,
        center: NSNotificationCenter = NSNotificationCenter(),
    ): Pair<AvTtsEnginePlayer, Recorder> {
        val player = AvTtsEnginePlayer(center, offline = true).also(players::add)
        val recorder = Recorder()
        player.addListener(recorder)
        player.setItems(items)
        player.prepare()
        player.play()
        return player to recorder
    }

    private fun items(durationMs: Int, tag: String = "x"): List<TtsEnginePlayerItem> {
        okio.FileSystem.SYSTEM.createDirectories(dir)
        return (0..2).map { i ->
            val file = dir / "$tag-$durationMs-$i.wav"
            writePcm16Wav(file, tone(440.0 * (i + 1), durationMs), SAMPLE_RATE)
            TtsEnginePlayerItem("s:$i", file, "title", "artist", "display", null)
        }
    }

    private fun tone(hz: Double, durationMs: Int) =
        FloatArray(SAMPLE_RATE * durationMs / 1000) { n -> (0.3 * sin(2 * PI * hz * n / SAMPLE_RATE)).toFloat() }

    private fun NSNotificationCenter.post(name: String?, vararg info: Pair<String?, ULong>) =
        postNotificationName(name!!, `object` = null, userInfo = info.associate { (k, v) -> k to NSNumber(unsignedLong = v) })

    private var renderedMs = 0L

    /** Waits in rendered audio time ([timeoutMs] of it), not in real time. */
    private fun waitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val start = renderedMs
        while (!condition()) {
            if (renderedMs - start > timeoutMs) return false
            pump(STEP_MS)
        }
        return true
    }

    /** Plays [ms] of audio on every player, then lets the main queue deliver their callbacks. */
    private fun pump(ms: Long) {
        players.forEach { it.renderOffline((ms * 48).toInt()) }
        renderedMs += ms
        NSRunLoop.mainRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(0.002))
    }

    private companion object {
        const val SAMPLE_RATE = 24_000
        const val STEP_MS = 10L
    }

    @Test
    fun `a volume override holds for the first graph and for every later setVolume`() {
        val player = AvTtsEnginePlayer(NSNotificationCenter(), offline = true, volumeOverride = { 0f }).also(players::add)
        assertEquals(0f, player.mixerVolume)

        player.setVolume(1f)
        assertEquals(0f, player.mixerVolume)
        player.setVolume(0.5f)
        assertEquals(0f, player.mixerVolume)
    }

    @Test
    fun `without an override the volume asked for is the mixer volume`() {
        val player = AvTtsEnginePlayer(NSNotificationCenter(), offline = true, volumeOverride = { null }).also(players::add)
        assertEquals(1f, player.mixerVolume)

        player.setVolume(0.5f)
        assertEquals(0.5f, player.mixerVolume)
    }
}
