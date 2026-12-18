@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.retro99.reader.ui.tts

import kotlin.native.Platform

import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUserDefaults
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyPlaybackDuration
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoPropertyElapsedPlaybackTime
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import kotlin.math.PI
import kotlin.math.sin

/**
 * Debug-only check behind the `-ParrotReadAloudPlayerSelfTest YES` launch argument
 * (iOSApp.swift): plays three generated 2 s tones through [AvTtsEnginePlayer] with
 * [IosReadAloudMediaSession] on the registered Now Playing bridge, and prints the playhead
 * and `MPNowPlayingInfoCenter`'s now-playing info every half second.
 */
object IosReadAloudPlayerSelfTest {

    fun runIfRequested() {
        // QA-BUG-0280: a Release build never runs it, and its launch argument names leave the binary.
        if (!Platform.isDebugBinary) return
        if (!NSUserDefaults.standardUserDefaults.boolForKey("ParrotReadAloudPlayerSelfTest")) return
        val dir = "${NSTemporaryDirectory()}read-aloud-self-test".toPath()
        FileSystem.SYSTEM.createDirectories(dir)
        val items = (0..2).map { i ->
            val file = dir / "s$i.wav"
            writePcm16Wav(file, FloatArray(SAMPLE_RATE * 2) { n -> (0.2 * sin(2 * PI * 330.0 * (i + 1) * n / SAMPLE_RATE)).toFloat() }, SAMPLE_RATE)
            TtsEnginePlayerItem("tts:selftest:$i", file, "Self-test book", "Parrot", "Sentence ${i + 1}", null)
        }
        val player = AvTtsEnginePlayer()
        val session = IosReadAloudMediaSession()
        val timeline = TtsChapterTimeline.fromDurations(listOf(2_000L, 2_000L, 2_000L))
        var done = false
        player.addListener(object : TtsEnginePlayerListener {
            override fun onItemTransition(mediaId: String?, isAutoAdvance: Boolean) {
                log("transition $mediaId auto=$isAutoAdvance")
                mediaId?.substringAfterLast(':')?.toIntOrNull()?.let { session.updateTimeline(timeline, it) }
            }

            override fun onSeeked(positionMs: Long) = Unit
            override fun onIsPlayingChanged(isPlaying: Boolean) = log("isPlaying=$isPlaying")
            override fun onEnded() {
                log("ended")
                done = true
            }

            override fun onReady() = log("ready durationMs=${player.durationMs}")
            override fun onError(error: Throwable) = log("error ${error.message}")
        })
        session.player = player
        session.prepare("Self-test book", "Chapter 1", null)
        player.setItems(items)
        session.updateTimeline(timeline, 0)
        player.prepare()
        player.play()
        MainScope().launch {
            while (!done) {
                delay(500)
                val info = MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo
                log(
                    "item=${player.currentMediaId} positionMs=${player.currentPositionMs} " +
                        "nowPlaying title=${info?.get(MPMediaItemPropertyTitle)} artist=${info?.get(MPMediaItemPropertyArtist)} " +
                        "duration=${info?.get(MPMediaItemPropertyPlaybackDuration)} elapsed=${info?.get(MPNowPlayingInfoPropertyElapsedPlaybackTime)} " +
                        "rate=${info?.get(MPNowPlayingInfoPropertyPlaybackRate)}",
                )
            }
            session.stop()
            player.release()
            log("done; nowPlaying after stop=${MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo}")
        }
    }

    private fun log(message: String) = println("ReadAloudPlayerSelfTest: $message")

    private const val SAMPLE_RATE = 24_000
}
