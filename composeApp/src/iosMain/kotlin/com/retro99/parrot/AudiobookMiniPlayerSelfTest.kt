package com.retro99.parrot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.home.ui.navigation.AnimatedMiniPlayer
import com.retro99.reader.ui.audiobook.AudiobookPlaybackHost
import com.retro99.reader.ui.playback.NowPlayingProvider
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import platform.Foundation.NSFileManager
import platform.Foundation.NSLog
import platform.Foundation.NSUserDefaults
import platform.MediaPlayer.MPMediaItemArtwork
import platform.MediaPlayer.MPMediaItemPropertyArtwork
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPRemoteCommandCenter
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlin.experimental.ExperimentalNativeApi

/**
 * Debug builds only: `-ParrotAudiobookMiniSelfTest <folder>` plays the folder's .mp3 files in the real
 * iPhone audiobook host and shows the shared mini player fed by the real NowPlayingProvider, for
 * simctl screenshots; `cover.png` in the folder is the cover. Logs lines starting MINITEST: the
 * MPNowPlayingInfoCenter keys (no values), the artwork size and the remote commands' state.
 */
@OptIn(ExperimentalNativeApi::class, ExperimentalForeignApi::class)
fun audiobookMiniPlayerSelfTest(): (@Composable () -> Unit)? {
    if (!kotlin.native.Platform.isDebugBinary) return null
    val dir = NSUserDefaults.standardUserDefaults.stringForKey("ParrotAudiobookMiniSelfTest") ?: return null
    return {
        val provider = koinInject<NowPlayingProvider>()
        val host = koinInject<AudiobookPlaybackHost>()
        val info by provider.nowPlayingInfo.collectAsState()
        val playing by provider.isPlaying.collectAsState()
        LaunchedEffect(Unit) {
            val names = NSFileManager.defaultManager.contentsOfDirectoryAtPath(dir, error = null)
                ?.filterIsInstance<String>().orEmpty()
            val files = names.filter { it.endsWith(".mp3") }.sorted().map { "$dir/$it" }
            val player = host.start().getOrThrow()
            player.setTracks(files)
            host.setCurrentBook("selftest", "selftest-book", "The Story of Pocahontas", "file://$dir/cover.png", "Charles Dudley Warner")
            player.prepare()
            delay(1_500)
            player.play()
            delay(4_000)
            fun log(step: String) {
                val now = MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo
                val art = now?.get(MPMediaItemPropertyArtwork) as? MPMediaItemArtwork
                val size = art?.bounds?.useContents { "${size.width.toInt()}x${size.height.toInt()}" } ?: "none"
                NSLog(
                    "MINITEST $step mini=${info?.bookTitle != null} type=${info?.bookType} playing=${provider.isPlaying.value} " +
                        "track=${player.currentTrackIndex}/${player.trackCount} pos=${player.currentPositionMs / 1000}s " +
                        "keys=${now?.keys?.map { it.toString() }?.sorted()} artwork=$size",
                )
            }
            log("playing")
            val c = MPRemoteCommandCenter.sharedCommandCenter()
            NSLog(
                "MINITEST commands play=${c.playCommand.enabled} pause=${c.pauseCommand.enabled} " +
                    "skipFwd=${c.skipForwardCommand.enabled} skipBack=${c.skipBackwardCommand.enabled} " +
                    "next=${c.nextTrackCommand.enabled} prev=${c.previousTrackCommand.enabled}",
            )
            delay(12_000) // screenshot window: playing
            // The lock screen's commands call these same player functions (IosAudiobookTrackPlayer).
            player.seekForward(); delay(800); log("skipForward")
            player.seekBack(); delay(800); log("skipBack")
            player.seekToNextTrack(); delay(1_500); log("nextTrack")
            player.seekToPreviousTrack(); delay(1_500); log("previousTrack")
            provider.togglePlayPause(); delay(1_500); log("miniPause")
            delay(12_000) // screenshot window: paused
            provider.togglePlayPause(); delay(1_500); log("miniPlay")
            provider.stop(); delay(1_500); log("miniStop")
            NSLog("MINITEST done")
        }
        ParrotTheme {
            Box(Modifier.fillMaxSize().background(Ember.colors.bg).safeDrawingPadding()) {
                AnimatedMiniPlayer(
                    visible = true,
                    nowPlayingInfo = info,
                    isPlaying = playing,
                    onPlayPauseClick = provider::togglePlayPause,
                    onStopClick = provider::stop,
                    onPlayerClick = { NSLog("MINITEST opened") },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}
