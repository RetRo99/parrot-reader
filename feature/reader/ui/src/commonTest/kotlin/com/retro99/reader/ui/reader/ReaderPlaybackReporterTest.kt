package com.retro99.reader.ui.reader

import com.retro99.analytics.testing.RecordingAnalytics
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * QA-BUG-0100, the half `tts_playback_operation` did not cover: each reader screen kept its
 * own "was playing", so two screens open on one book (one per Home tab) logged every
 * `playback_started` and `playback_paused` twice, and a screen opened while the book was
 * reading aloud logged a start nobody made.
 */
class ReaderPlaybackReporterTest {

    private val analytics = RecordingAnalytics()
    private val reports = NarrationPlaybackReports()

    @Test
    fun two_readers_of_one_book_report_one_start_and_one_pause() {
        val first = ReaderPlaybackReporter(reports, analytics, BOOK)
        val second = ReaderPlaybackReporter(reports, analytics, BOOK)

        first.report(true)
        second.report(true)
        first.report(false)
        second.report(false)

        assertEquals(listOf("playback_started", "playback_paused"), analytics.names)
    }

    @Test
    fun a_reader_opened_while_the_book_reads_aloud_reports_no_start() {
        ReaderPlaybackReporter(reports, analytics, BOOK).report(true)

        // The second screen's collector receives the controller's current state on subscribe.
        ReaderPlaybackReporter(reports, analytics, BOOK).report(true)

        assertEquals(listOf("playback_started"), analytics.names)
    }

    @Test
    fun one_reader_reports_every_start_and_pause() {
        val reporter = ReaderPlaybackReporter(reports, analytics, BOOK)

        reporter.report(false)
        reporter.report(true)
        reporter.report(false)
        reporter.report(true)

        assertEquals(
            listOf("playback_started", "playback_paused", "playback_started"),
            analytics.names,
        )
    }

    @Test
    fun each_book_reports_its_own_start() {
        ReaderPlaybackReporter(reports, analytics, BOOK).report(true)
        ReaderPlaybackReporter(reports, analytics, "book-2").report(true)

        assertEquals(listOf("playback_started", "playback_started"), analytics.names)
    }

    private companion object {
        const val BOOK = "book-1"
    }
}

private val RecordingAnalytics.names get() = events.map { it.name }
