package com.retro99.home.ui

import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.Shot
import com.retro99.base.ui.testing.captureWindow
import com.retro99.base.ui.testing.captureGallery
import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.model.BookType
import com.retro99.home.ui.home.HomeBook
import com.retro99.home.ui.home.HomeCloudNote
import com.retro99.home.ui.home.HomeContent
import com.retro99.home.ui.home.HomeGoalLine
import com.retro99.home.ui.home.HomeScreenContent
import com.retro99.home.ui.home.HomeUpNextItem
import com.retro99.home.ui.home.UpNextCaption
import com.retro99.onboarding.domain.LibraryCard
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.VoiceStatus
import com.retro99.onboarding.ui.LibraryVoiceCardContent
import org.robolectric.RobolectricTestRunner
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val SIZES = listOf(
    "phone" to "w411dp-h891dp-port-xxhdpi",
    "phoneLand" to "w832dp-h384dp-land-xxhdpi",
    "tablet" to "w800dp-h1280dp-port-xhdpi",
    "desktop" to "w1440dp-h900dp-land-mdpi",
)

private val MODES = listOf(EmberMode.Day, EmberMode.Night, EmberMode.Eink)

private val CONTINUE = HomeBook(
    "s", "b0", BookType.EBOOK, "Pride and Prejudice", null, "Jane Austen", 0.22, null, BookReadingState.Started, 9,
)

private val UP_NEXT = listOf(
    HomeUpNextItem("s", "b1", "Moby-Dick", null, UpNextCaption.Percent(41)),
    HomeUpNextItem("s", "b2", "Emma", null, UpNextCaption.Series("Austen novels")),
    HomeUpNextItem("s", "b3", "Middlemarch", null, UpNextCaption.Percent(8)),
    HomeUpNextItem("s", "b4", "Dracula", null, UpNextCaption.Percent(63)),
)

private val GOALS = HomeGoalLine(dailyMinutes = 30, todayMinutes = 18, dailyFraction = 0.6f, streakDays = 6, booksTarget = 12, booksFinished = 3, year = 2026)

/** Home with a Continue card, the goal line and Up next, every window size in Day, Night and E-ink. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class HomeScreenScreenshotTest(private val width: String, private val qualifiers: String, private val mode: EmberMode) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}_{2}")
        fun sizes() = SIZES.flatMap { (w, q) -> MODES.map { arrayOf<Any>(w, q, it) } }
    }

    @Test
    // page = false is not needed: Home is a web page too (checked against web's site column).
    fun home() = captureWindow("Home", width, qualifiers, mode) {
        HomeScreenContent(true, HomeContent(CONTINUE, UP_NEXT), GOALS, null, {}, {}, { _, _ -> }, {})
    }
}

/** The states a new or signed-out person sees, on a phone. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class HomeStatesScreenshotTest(private val mode: EmberMode) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun modes() = MODES.map { arrayOf<Any>(it) }
    }

    private val phone = "w411dp-h891dp-port-xxhdpi"

    /** Signed out, no books: the empty state and the cloud note. */
    @Test
    fun empty() = captureWindow("HomeEmpty", "phone", phone, mode) {
        HomeScreenContent(true, HomeContent(null, emptyList()), null, HomeCloudNote.SignIn, {}, {}, { _, _ -> }, {})
    }

    /** Only Up next (the shortcut is off), the session ended. */
    @Test
    fun upNextOnly() = captureWindow("HomeUpNextOnly", "phone", phone, mode) {
        HomeScreenContent(true, HomeContent(null, UP_NEXT), null, HomeCloudNote.SignInAgain, {}, {}, { _, _ -> }, {})
    }

    /** The library has not answered yet. */
    @Test
    fun loading() = captureWindow("HomeLoading", "phone", phone, mode) {
        HomeScreenContent(false, HomeContent(null, emptyList()), null, null, {}, {}, { _, _ -> }, {})
    }
}

/** Review states for the same Continue card. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeSetupVoiceGalleryTest {
    private val elliot = VoiceId("supertonic:9")

    @Test
    fun downloading() = capture("home-voice-downloading", LibraryCard.Preparing(elliot, VoiceStatus.Downloading(elliot, 41, 145)))

    @Test
    fun ready() = capture("home-voice-ready", LibraryCard.Ready(elliot))

    private fun capture(id: String, voice: LibraryCard) {
        captureGallery(id) { VoiceHome(voice) }
        captureGallery(id, Shot.PhoneNight) { VoiceHome(voice) }
    }

    @androidx.compose.runtime.Composable
    private fun VoiceHome(voice: LibraryCard) {
        val book = CONTINUE.copy(title = "Frankenstein", author = "Mary Shelley", progression = 0.07)
        HomeScreenContent(
            true, HomeContent(book, UP_NEXT.take(1)), null, null, {}, {}, { _, _ -> }, {},
            voiceControls = { LibraryVoiceCardContent(voice, onPlay = {}) },
        )
    }
}
