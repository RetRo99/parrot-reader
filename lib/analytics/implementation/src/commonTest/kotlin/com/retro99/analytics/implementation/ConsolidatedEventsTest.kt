package com.retro99.analytics.implementation

import com.retro99.analytics.api.AppScreen
import com.retro99.analytics.api.FeatureAction
import com.retro99.analytics.api.FeatureName
import com.retro99.analytics.api.FeatureUsed
import com.retro99.analytics.api.ScreenNavigationMethod
import com.retro99.analytics.api.ScreenView
import com.retro99.analytics.api.ScreenViewTracker
import com.retro99.analytics.api.SettingChanged
import com.retro99.analytics.api.SettingScope
import com.retro99.analytics.testing.RecordingAnalytics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The three consolidated events: screen_view, feature_used and setting_changed. */
class ConsolidatedEventsTest {
    private fun RecordingAnalytics.screens() = events.filterIsInstance<ScreenView>()
        .map { Triple(it.screen, it.previousScreen, it.method) }

    @Test
    fun firstScreenIsALaunchAndTheNextAnOpenWithItsPreviousScreen() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)

        tracker.show(AppScreen.Splash)
        tracker.show(AppScreen.BooksLibrary)

        assertEquals(
            listOf(
                Triple(AppScreen.Splash, null, ScreenNavigationMethod.Launch),
                Triple(AppScreen.BooksLibrary, AppScreen.Splash, ScreenNavigationMethod.Open),
            ),
            analytics.screens(),
        )
    }

    @Test
    fun theSameKeyAgainOrAnotherPageOfTheSameScreenSendsNothing() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)

        tracker.show(AppScreen.BookDetail, key = "book-a")
        tracker.show(AppScreen.BookDetail, key = "book-a")
        tracker.show(AppScreen.BookDetail, key = "book-b")

        assertEquals(1, analytics.events.size)
    }

    @Test
    fun stepsInsideOneScreenNeverNameThatScreenAsTheirPrevious() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)

        tracker.show(AppScreen.BooksLibrary)
        tracker.show(AppScreen.Catalogue, key = "sources", inferred = ScreenNavigationMethod.Tab)
        tracker.show(AppScreen.Catalogue, key = "browse", inferred = ScreenNavigationMethod.Open)
        tracker.show(AppScreen.Catalogue, key = "publication", inferred = ScreenNavigationMethod.Open)
        tracker.show(AppScreen.Catalogue, key = "sources", inferred = ScreenNavigationMethod.Back)
        tracker.show(AppScreen.AppSettings, key = "settings", inferred = ScreenNavigationMethod.Tab)
        tracker.show(AppScreen.AppSettings, key = "section", inferred = ScreenNavigationMethod.Open)
        tracker.show(AppScreen.BooksLibrary, inferred = ScreenNavigationMethod.Tab)

        assertEquals(
            listOf(
                Triple(AppScreen.BooksLibrary, null, ScreenNavigationMethod.Launch),
                Triple(AppScreen.Catalogue, AppScreen.BooksLibrary, ScreenNavigationMethod.Tab),
                Triple(AppScreen.AppSettings, AppScreen.Catalogue, ScreenNavigationMethod.Tab),
                Triple(AppScreen.BooksLibrary, AppScreen.AppSettings, ScreenNavigationMethod.Tab),
            ),
            analytics.screens(),
        )
    }

    @Test
    fun recreatingTheScreensWithAnOverlayOpenSendsNothingNew() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)
        tracker.show(AppScreen.BooksLibrary, key = "library")
        tracker.show(AppScreen.Reader, key = "reader", inferred = ScreenNavigationMethod.Open)
        tracker.showOverlay(AppScreen.ReaderSettings)

        // Rotation: the base page and then the reader's panel report themselves again.
        tracker.show(AppScreen.Reader, key = "reader")
        tracker.showOverlay(AppScreen.ReaderSettings)
        tracker.closeOverlay()

        assertEquals(
            listOf(
                Triple(AppScreen.BooksLibrary, null, ScreenNavigationMethod.Launch),
                Triple(AppScreen.Reader, AppScreen.BooksLibrary, ScreenNavigationMethod.Open),
                Triple(AppScreen.ReaderSettings, AppScreen.Reader, ScreenNavigationMethod.Open),
                Triple(AppScreen.Reader, AppScreen.ReaderSettings, ScreenNavigationMethod.Back),
            ),
            analytics.screens(),
        )
    }

    @Test
    fun anExpectationForAPageAlreadyShownIsDroppedNotPassedOn() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)

        tracker.show(AppScreen.BooksLibrary, key = "library")
        tracker.expect(ScreenNavigationMethod.Back)
        tracker.show(AppScreen.BooksLibrary, key = "library")
        tracker.show(AppScreen.Statistics, key = "statistics", inferred = ScreenNavigationMethod.Tab)

        assertEquals(
            listOf(ScreenNavigationMethod.Launch, ScreenNavigationMethod.Tab),
            analytics.screens().map { it.third },
        )
    }

    @Test
    fun anExpectationForAPageWaitsForThatPage() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)

        // Cold start: the deep link is expected before the first library report.
        tracker.expect(ScreenNavigationMethod.DeepLink, key = "reader-x")
        tracker.show(AppScreen.BooksLibrary, key = "library")
        tracker.show(AppScreen.Reader, key = "reader-x", inferred = ScreenNavigationMethod.Open)
        tracker.show(AppScreen.BooksLibrary, key = "library", inferred = ScreenNavigationMethod.Back)
        tracker.show(AppScreen.Reader, key = "reader-x", inferred = ScreenNavigationMethod.Open)

        assertEquals(
            listOf(
                ScreenNavigationMethod.Launch,
                ScreenNavigationMethod.DeepLink,
                ScreenNavigationMethod.Back,
                ScreenNavigationMethod.Open,
            ),
            analytics.screens().map { it.third },
        )
    }

    @Test
    fun anExpectedMethodWinsOnceThenInferenceResumes() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)

        tracker.show(AppScreen.BooksLibrary)
        tracker.expect(ScreenNavigationMethod.DeepLink)
        tracker.show(AppScreen.Reader, inferred = ScreenNavigationMethod.Open)
        tracker.show(AppScreen.BooksLibrary, inferred = ScreenNavigationMethod.Back)

        assertEquals(
            listOf(ScreenNavigationMethod.Launch, ScreenNavigationMethod.DeepLink, ScreenNavigationMethod.Back),
            analytics.screens().map { it.third },
        )
    }

    @Test
    fun closingAnOverlayReportsThePageUnderItReachedByBack() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)

        tracker.show(AppScreen.Reader)
        tracker.closeOverlay()
        tracker.showOverlay(AppScreen.ReaderSettings)
        tracker.showOverlay(AppScreen.ReaderSettings)
        tracker.closeOverlay()
        tracker.closeOverlay()

        assertEquals(
            listOf(
                Triple(AppScreen.Reader, null, ScreenNavigationMethod.Launch),
                Triple(AppScreen.ReaderSettings, AppScreen.Reader, ScreenNavigationMethod.Open),
                Triple(AppScreen.Reader, AppScreen.ReaderSettings, ScreenNavigationMethod.Back),
            ),
            analytics.screens(),
        )
    }

    @Test
    fun reselectingATabResendsTheVisibleScreen() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)

        tracker.reselectTab()
        tracker.show(AppScreen.Statistics)
        tracker.reselectTab()

        assertEquals(
            listOf(ScreenNavigationMethod.Launch, ScreenNavigationMethod.TabReselect),
            analytics.screens().map { it.third },
        )
        assertEquals(AppScreen.Statistics, analytics.screens().last().second)
    }

    @Test
    fun reselectingATabUnderAnOverlayReportsTheTabsPage() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)

        tracker.show(AppScreen.BooksLibrary)
        tracker.showOverlay(AppScreen.Search)
        tracker.reselectTab()
        tracker.closeOverlay()

        assertEquals(
            listOf(
                Triple(AppScreen.BooksLibrary, null, ScreenNavigationMethod.Launch),
                Triple(AppScreen.Search, AppScreen.BooksLibrary, ScreenNavigationMethod.Open),
                Triple(AppScreen.BooksLibrary, AppScreen.Search, ScreenNavigationMethod.TabReselect),
            ),
            analytics.screens(),
        )
    }

    @Test
    fun backIsAStackPoppedToAPrefixAndEverythingElseIsAnOpen() {
        assertNull(ScreenNavigationMethod.between(null, listOf("a")))
        assertEquals(ScreenNavigationMethod.Back, ScreenNavigationMethod.between(listOf("a", "b"), listOf("a")))
        assertEquals(ScreenNavigationMethod.Open, ScreenNavigationMethod.between(listOf("a"), listOf("a", "b")))
        assertEquals(ScreenNavigationMethod.Open, ScreenNavigationMethod.between(listOf("a", "b"), listOf("c")))
    }

    @Test
    fun screenViewKeepsOnlyBoundedScreenDimensions() {
        val sanitized = sanitizeAnalyticsParameters(
            ScreenView(AppScreen.BookDetail, AppScreen.BooksLibrary, ScreenNavigationMethod.Open).parameters +
                mapOf("book_uuid" to "private-book", "screen_title" to "Private Title"),
        )

        assertEquals(
            mapOf(
                "screen_name" to "book_detail",
                "screen_class" to "library",
                "previous_screen" to "books_library",
                "navigation_method" to "open",
            ),
            sanitized,
        )
        assertEquals(emptyMap(), sanitizeAnalyticsParameters(mapOf("screen_name" to "private_screen")))
    }

    @Test
    fun everyAppScreenAndMethodSurvivesSanitization() {
        AppScreen.entries.forEach { screen ->
            ScreenNavigationMethod.entries.forEach { method ->
                val event = ScreenView(screen, screen, method)
                assertEquals(event.parameters, sanitizeAnalyticsParameters(event.parameters))
            }
        }
    }

    @Test
    fun featureUsedKeepsBoundedFeatureActionScreenAndOption() {
        val sanitized = sanitizeAnalyticsParameters(
            FeatureUsed(
                feature = FeatureName.LibraryFilter,
                action = FeatureAction.Enabled,
                screen = AppScreen.BooksLibrary,
                option = "has_audiobook",
                mediaType = "audiobook",
            ).parameters,
        )

        assertEquals(
            mapOf(
                "feature_name" to "library_filter",
                "action" to "enabled",
                "screen" to "books_library",
                "option" to "has_audiobook",
                "media_type" to "audiobook",
            ),
            sanitized,
        )
    }

    @Test
    fun featureUsedDropsUnknownOptionsAndMediaTypes() {
        val sanitized = sanitizeAnalyticsParameters(
            FeatureUsed(
                feature = FeatureName.LibrarySort,
                action = FeatureAction.Changed,
                screen = AppScreen.BooksLibrary,
                option = "private search text",
                mediaType = "private-type",
            ).parameters,
        )

        assertEquals(
            mapOf("feature_name" to "library_sort", "action" to "changed", "screen" to "books_library"),
            sanitized,
        )
    }

    @Test
    fun everyFeatureNameAndActionSurvivesSanitization() {
        FeatureName.entries.forEach { feature ->
            FeatureAction.entries.forEach { action ->
                val event = FeatureUsed(feature, action, AppScreen.Reader)
                assertEquals(event.parameters, sanitizeAnalyticsParameters(event.parameters))
            }
        }
    }

    @Test
    fun settingChangedBucketsTheValueAndNeverForwardsIt() {
        val theme = sanitizeAnalyticsParameters(
            SettingChanged(SettingScope.Reader, "theme", newValue = "DARK", isRetry = true).parameters,
        )
        val toggle = sanitizeAnalyticsParameters(
            SettingChanged(SettingScope.App, "file_logging", isEnabled = true).parameters,
        )

        assertEquals(
            mapOf(
                "setting_scope" to "reader",
                "setting_name" to "theme",
                "value_bucket" to "dark",
                "is_undo" to false,
                "is_retry" to true,
            ),
            theme,
        )
        assertEquals(
            mapOf(
                "setting_scope" to "app",
                "setting_name" to "file_logging",
                "is_enabled" to true,
                "is_undo" to false,
                "is_retry" to false,
            ),
            toggle,
        )
    }

    @Test
    fun voiceRateAndPitchAreBucketed() {
        fun bucket(name: String, value: String) =
            sanitizeAnalyticsParameters(SettingChanged(SettingScope.Tts, name, newValue = value).parameters)["value_bucket"]

        assertEquals("slower", bucket("tts_rate", "0.5"))
        assertEquals("normal", bucket("tts_rate", "1.0"))
        assertEquals("faster", bucket("tts_rate", "1.75"))
        assertEquals("lower", bucket("tts_pitch", "0.8"))
        assertEquals("normal", bucket("tts_pitch", "1.0"))
        assertEquals("higher", bucket("tts_pitch", "1.3"))
        assertNull(bucket("tts_rate", "99"))
    }

    @Test
    fun bubbleSideIsStartOrEnd() {
        fun bucket(value: String) = sanitizeAnalyticsParameters(
            SettingChanged(SettingScope.ContinueReading, "continue_reading_bubble_side", newValue = value).parameters,
        )["value_bucket"]

        assertEquals("start", bucket("start"))
        assertEquals("end", bucket("end"))
        assertNull(bucket("middle"))
    }

    @Test
    fun readAloudAndSearchTogglesKeepTheirNameAndAnOnOffBucket() {
        listOf("hide_search_results_ahead", "save_audio_while_listening", "prepare_upcoming_while_charging").forEach { name ->
            val on = sanitizeAnalyticsParameters(SettingChanged(SettingScope.Reader, name, newValue = "true").parameters)
            val off = sanitizeAnalyticsParameters(SettingChanged(SettingScope.Reader, name, newValue = "false").parameters)
            val odd = sanitizeAnalyticsParameters(SettingChanged(SettingScope.Reader, name, newValue = "private").parameters)

            assertEquals(name, on["setting_name"])
            assertEquals("enabled", on["value_bucket"])
            assertEquals("disabled", off["value_bucket"])
            assertTrue("value_bucket" !in odd && "new_value" !in odd)
        }
    }

    @Test
    fun unknownSettingNamesSendNoNameOrValue() {
        val sanitized = sanitizeAnalyticsParameters(
            SettingChanged(SettingScope.Reader, "private_setting", newValue = "private").parameters,
        )

        assertTrue("setting_name" !in sanitized && "value_bucket" !in sanitized && "new_value" !in sanitized)
        assertEquals("reader", sanitized["setting_scope"])
    }
}
