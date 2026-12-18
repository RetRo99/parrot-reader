package com.retro99.reader.ui.reader

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.ReaderAnalyticsEvent
import org.koin.core.annotation.Single

/**
 * Which books' narration was last reported playing.
 *
 * App-wide like the narration engine, which keeps reading after the reader closes: a reader
 * opened again on a book that is still reading aloud reports no new start. Every reader screen
 * open on one book watches the same narration, so the started/paused transition belongs to the
 * book, not to the screen (QA-BUG-0100, TTS-F10). A pause made while no reader of the book is
 * open is reported when one opens next.
 *
 * Reader screens live on the main thread, so this is not synchronised.
 */
@Single
class NarrationPlaybackReports {

    private val playing = mutableSetOf<String>()

    /** True when [isPlaying] differs from what was last reported for [bookUuid], and records it. */
    fun claim(bookUuid: String, isPlaying: Boolean): Boolean =
        if (isPlaying) playing.add(bookUuid) else playing.remove(bookUuid)
}

/**
 * One `playback_started` per start and one `playback_paused` per pause of a book's narration,
 * however many reader screens are watching it.
 */
internal class ReaderPlaybackReporter(
    private val reports: NarrationPlaybackReports,
    private val analytics: Analytics,
    private val bookUuid: String,
) {

    fun report(isPlaying: Boolean) {
        if (!reports.claim(bookUuid, isPlaying)) return
        analytics.logEvent(
            if (isPlaying) {
                ReaderAnalyticsEvent.PlaybackStarted(bookUuid = bookUuid)
            } else {
                ReaderAnalyticsEvent.PlaybackPaused(bookUuid = bookUuid)
            },
        )
    }
}
