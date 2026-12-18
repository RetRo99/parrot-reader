package com.retro99.books.data

import org.koin.core.annotation.Single

/** The web keeps no library audiobooks. */
@Single(binds = [AudioTrackDurationMeasurer::class])
internal class WebAudioTrackDurationMeasurer : AudioTrackDurationMeasurer {
    override suspend fun measureMs(path: String): Long? = null
}
