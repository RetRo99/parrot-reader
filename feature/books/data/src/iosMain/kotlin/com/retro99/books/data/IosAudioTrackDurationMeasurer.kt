package com.retro99.books.data

import kotlinx.cinterop.ExperimentalForeignApi
import org.koin.core.annotation.Single
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.duration
import platform.CoreMedia.CMTimeGetSeconds
import platform.Foundation.NSURL

@Single(binds = [AudioTrackDurationMeasurer::class])
internal class IosAudioTrackDurationMeasurer : AudioTrackDurationMeasurer {
    @OptIn(ExperimentalForeignApi::class)
    override suspend fun measureMs(path: String): Long? {
        // shortcut: the synchronous duration property can block on a slow file; move to loadValuesAsynchronously if it shows up.
        val seconds = CMTimeGetSeconds(AVURLAsset(NSURL.fileURLWithPath(path), options = null).duration)
        return if (seconds.isFinite() && seconds > 0) (seconds * 1000).toLong() else null
    }
}
