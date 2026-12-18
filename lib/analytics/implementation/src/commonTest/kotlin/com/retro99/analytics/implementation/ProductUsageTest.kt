package com.retro99.analytics.implementation

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.FeatureExposureTracker
import com.retro99.analytics.api.ProductAnalyticsEvent
import com.retro99.analytics.api.ProductOutcome
import com.retro99.analytics.api.ReaderOpenTracker
import com.retro99.analytics.api.UsageEndReason
import com.retro99.analytics.api.UsageFeature
import com.retro99.analytics.api.UsageMode
import com.retro99.analytics.api.UsageSession
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProductUsageTest {
    @Test
    fun providerFailureDoesNotBreakSessionsOrReplayTheirDeltas() {
        var calls = 0
        val analytics = object : Analytics {
            override fun logEvent(event: AnalyticsEvent) { calls++; error("provider unavailable") }
            override fun logException(throwable: Throwable, message: String?) = Unit
            override fun setUserId(userId: String?) = Unit
        }
        var clock = 0L
        val session = UsageSession(analytics, { error("activation unavailable") }) { clock }
        session.update(UsageMode.Reading, true)
        clock = 120_000
        session.finish(UsageEndReason.Closed)
        session.finish(UsageEndReason.Cleared)
        session.checkpoint()
        assertEquals(1, calls)
        val open = ReaderOpenTracker(analytics, "ebook", "book_detail")
        open.complete(ProductOutcome.Succeeded)
        open.complete(ProductOutcome.Cancelled)
        assertEquals(2, calls)
    }

    @Test
    fun checkpointsAreDeltasAndFinishingTwiceDoesNotDuplicate() {
        val analytics = RecordingAnalytics()
        var clock = 0L
        val activated = mutableListOf<UsageMode>()
        val session = UsageSession(analytics, activated::add) { clock }
        session.update(UsageMode.Reading, true)
        clock = 60_000
        session.checkpoint()
        session.update(UsageMode.Tts, true)
        clock = 90_000
        session.update(UsageMode.Tts, false)
        clock = 120_000
        session.finish(UsageEndReason.Closed)
        session.finish(UsageEndReason.Cleared)
        clock = 180_000
        session.update(UsageMode.Reading, true)
        session.checkpoint()

        val summaries = analytics.events.filterIsInstance<ProductAnalyticsEvent.ReadingSessionSummary>()
        assertEquals(2, summaries.size)
        assertEquals(60_000L, summaries.sumOf { it.readingMs })
        assertEquals(60_000L, summaries.sumOf { it.ttsMs })
        assertEquals(90_000L, summaries.sumOf { it.foregroundMs })
        assertEquals(30_000L, summaries.sumOf { it.backgroundMs })
        assertEquals(listOf(UsageMode.Tts), activated)
        assertEquals(60_000L, analytics.events.filterIsInstance<ProductAnalyticsEvent.PlaybackSessionSummary>().sumOf { it.playingMs })
    }

    @Test
    fun sourceSwitchRetainsReadingTotalsButSeparatesPlaybackSources() {
        val analytics = RecordingAnalytics()
        var clock = 0L
        val session = UsageSession(analytics, {}) { clock }
        session.update(UsageMode.ReadAloud, true)
        clock = 10_000
        session.update(UsageMode.Tts, true)
        clock = 30_000
        session.finish(UsageEndReason.Closed)
        val reading = analytics.events.filterIsInstance<ProductAnalyticsEvent.ReadingSessionSummary>().single()
        assertEquals(10_000L, reading.readAloudMs)
        assertEquals(20_000L, reading.ttsMs)
        val playback = analytics.events.filterIsInstance<ProductAnalyticsEvent.PlaybackSessionSummary>()
        assertEquals(listOf(UsageMode.ReadAloud, UsageMode.Tts), playback.map { it.mode })
        assertEquals(listOf(10_000L, 20_000L), playback.map { it.playingMs })
    }

    @Test
    fun loadingAndInactiveTimeDoNotCountTowardActivation() {
        val analytics = RecordingAnalytics()
        var clock = 0L
        var activations = 0
        val session = UsageSession(analytics, { activations++ }) { clock }
        session.update(null, false, buffering = true, listeningMode = UsageMode.Audiobook)
        clock = 180_000
        session.checkpoint()
        assertEquals(0, activations)
        assertTrue(analytics.events.none { it is ProductAnalyticsEvent.ReadingSessionSummary })
        assertEquals(180_000L, analytics.events.filterIsInstance<ProductAnalyticsEvent.PlaybackSessionSummary>().single().bufferingMs)
        session.update(UsageMode.Audiobook, false)
        clock += 120_000
        session.checkpoint()
        session.update(null, false)
        clock += 300_000
        session.finish(UsageEndReason.Closed)
        assertEquals(1, activations)
        assertEquals(120_000L, analytics.events.filterIsInstance<ProductAnalyticsEvent.ReadingSessionSummary>().sumOf { it.audiobookMs })
    }

    @Test
    fun openResultsAreExactlyOncePerAttemptIncludingRetryAndCancellation() {
        val analytics = RecordingAnalytics()
        var clock = 0L
        val tracker = ReaderOpenTracker(analytics, "ebook", "book_detail") { clock }
        clock = 500
        tracker.complete(ProductOutcome.Failed, "publication_open_failed")
        tracker.complete(ProductOutcome.Cancelled)
        tracker.retry()
        clock = 900
        tracker.complete(ProductOutcome.Succeeded)
        tracker.complete(ProductOutcome.Cancelled)
        val results = analytics.events.filterIsInstance<ProductAnalyticsEvent.ReaderOpenCompleted>()
        assertEquals(listOf(ProductOutcome.Failed, ProductOutcome.Succeeded), results.map { it.outcome })
        assertEquals(listOf(500L, 400L), results.map { it.durationMs })
        assertEquals(listOf(false, true), results.map { it.isRetry })
    }

    @Test
    fun exposureIsDeduplicatedPerVisitAndAvailability() {
        val analytics = RecordingAnalytics()
        val tracker = FeatureExposureTracker(analytics, "reader")
        tracker.expose(UsageFeature.Tts, false)
        tracker.expose(UsageFeature.Tts, false)
        tracker.expose(UsageFeature.Tts, true)
        tracker.reset()
        tracker.expose(UsageFeature.Tts, true)
        assertEquals(3, analytics.events.size)
    }

    @Test
    fun activationPersistsAcrossManagerInstances() {
        val analytics = RecordingAnalytics()
        val preferences = InMemoryPreferences()
        val manager = ProductUsageManager(analytics, preferences)
        manager.appLaunched()
        val launch = preferences.getLong(PreferencesKey.AnalyticsFirstLaunch)
        manager.appLaunched()
        assertEquals(launch, preferences.getLong(PreferencesKey.AnalyticsFirstLaunch))
        manager.meaningfulSession(UsageMode.Reading)
        ProductUsageManager(analytics, preferences).meaningfulSession(UsageMode.Tts)
        assertEquals(1, analytics.events.filterIsInstance<ProductAnalyticsEvent.FirstMeaningfulSession>().size)
    }

    @Test
    fun completionsIgnoreAlreadyFinishedOpensAndPersistPerProfile() {
        val analytics = RecordingAnalytics()
        val preferences = InMemoryPreferences()
        val manager = ProductUsageManager(analytics, preferences)
        manager.observeCompletion("private-server:private-book", completed = true, UsageMode.Reading, initial = true)
        manager.observeCompletion("private-server:private-book", completed = true, UsageMode.Reading)
        assertEquals(0, analytics.events.size)
        manager.observeCompletion("private-server:private-book", completed = false, UsageMode.Reading)
        manager.observeCompletion("private-server:private-book", completed = true, UsageMode.Reading)
        ProductUsageManager(analytics, preferences).observeCompletion("private-server:private-book", completed = true, UsageMode.Tts)
        assertEquals(1, analytics.events.size)
        preferences.putString(PreferencesKey.ActiveProfileId, "another-private-profile")
        manager.observeCompletion("private-server:private-book", completed = true, UsageMode.Tts)
        assertEquals(2, analytics.events.size)
        assertTrue(analytics.events.all { it.parameters.values.none { value -> value.toString().contains("private") } })
    }

    @Test
    fun theCallerDecidesCompletedSoAStoryFinishedEarlyByWordsCounts() {
        // The reader passes BookFinish's answer: 71% raw of a book whose last 2908 of 5115 words are a licence.
        val analytics = RecordingAnalytics()
        ProductUsageManager(analytics, InMemoryPreferences()).observeCompletion("server:book", completed = true, UsageMode.Reading)
        assertEquals(1, analytics.events.filterIsInstance<ProductAnalyticsEvent.BookCompleted>().size)
    }
}
