package com.retro99.books.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.testing.Frame
import com.retro99.base.ui.testing.Shot
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.ui.detail.BookCopySheets
import com.retro99.books.ui.detail.BookCopyViewState
import com.retro99.books.ui.detail.CopyFormatOption
import com.retro99.books.ui.detail.CopyProgress
import com.retro99.books.ui.detail.CopyServerTarget
import com.retro99.books.ui.detail.CopyStage
import com.retro99.books.ui.detail.CopyStep
import com.retro99.books.ui.detail.ServerTargetStatus
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** R3: "Copy to…" Audiobookshelf's own states (design/CROSS_SERVER_COPY_DESIGN.md N17, N26-N29, N47-N64). No phone-upright shots. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CopyToAudiobookshelfScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = listOf(Shot.PhoneLandNight, Shot.TabletNight, Shot.DesktopNight).map { arrayOf<Any>(it) }

    }

    private fun row(status: ServerTargetStatus) = CopyServerTarget("abs-1", ABS, 20_000_000, status, CopySource.Audiobookshelf)

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private fun sheet(name: String, state: BookCopyViewState) = shot.capture(name) { BookCopySheets(state) {} }

    @Test
    fun noPermission() = sheet("CopyTargetAbsNoPermission", library.copy(step = CopyStep.Targets, servers = listOf(row(ServerTargetStatus.NoPermission))))

    @Test
    fun tooBigForWeb() = sheet("CopyTargetAbsTooBigWeb", library.copy(step = CopyStep.Targets, servers = listOf(row(ServerTargetStatus.TooBigForWeb))))

    @Test
    fun formats() = sheet(
        "CopyFormatsAbs",
        library.copy(
            step = CopyStep.Formats,
            formats = listOf(
                CopyFormatOption(BookType.EBOOK, 1_100_000, keepable = true),
                CopyFormatOption(BookType.READALOUD, 4_200_000, keepable = true),
                CopyFormatOption(BookType.AUDIOBOOK, 310_000_000, keepable = false),
            ),
            selectedFormat = BookType.EBOOK,
        ),
    )

    @Test
    fun folderExists() = sheet("CopyAbsFolderExists", library.copy(step = CopyStep.FolderExists))
}

private const val ABS = "Audiobookshelf"

private val library = BookCopyViewState(
    title = "Pride and Prejudice",
    sourceKind = "Parrot Cloud",
    targetKind = ABS,
    fromLibrary = true,
)

private fun progress(stage: CopyStage, sent: Long? = null, restarted: Boolean = false) =
    CopyProgress("job-3", stage, sentBytes = sent, totalBytes = sent?.let { 1_100_000 }, restarted = restarted, targetKind = ABS)

/** The four ABS progress rows (N54, N56, N60-N64) in book details, tablet and desktop: the row is in view. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CopyToAudiobookshelfRowScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = listOf(Shot.TabletNight, Shot.DesktopNight).map { arrayOf<Any>(it) }
    }

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private fun row(name: String, progress: CopyProgress) = shot.capture(name) {
        copyDetailContent(library.copy(progress = progress))
    }

    @Test
    fun waiting() = row("CopyAbsWaiting", progress(CopyStage.WaitingForTarget))

    @Test
    fun restarted() = row("CopyAbsRestarted", progress(CopyStage.Sending, sent = 120_000, restarted = true))

    @Test
    fun notLinked() = row("CopyAbsNotLinked", progress(CopyStage.NotLinked))

    @Test
    fun cancelled() = row("CopyAbsCancelled", progress(CopyStage.Cancelled))
}

/** The same rows phone sideways, where book details is scrolled to the row first (R3 fix round 1, F5). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CopyToAudiobookshelfRowPhoneLandScreenshotTest {
    private val shot = Shot.PhoneLandNight

    init { shot.prepare() } // before the rule starts its activity

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private fun row(name: String, progress: CopyProgress, text: String) {
        rule.activity.actionBar?.hide()
        rule.setContent { Frame(shot.mode) { bookDetailContent(copy = library.copy(progress = progress)) } }
        rule.onNodeWithText(text, substring = true, useUnmergedTree = true).performScrollTo()
        // The title is at the bottom edge now; a little more shows the row's body and buttons whole.
        rule.onNode(hasScrollAction() and hasAnyDescendant(hasText(text, substring = true)))
            .performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy -> scrollBy(0f, 450f) }
        rule.waitForIdle()
        captureScreenRoboImage("src/androidHostTest/screenshots/${name}_${shot.width}_${shot.mode.name.lowercase()}.png")
    }

    @Test
    fun waiting() = row("CopyAbsWaiting", progress(CopyStage.WaitingForTarget), "Waiting for $ABS to add it")

    @Test
    fun restarted() = row("CopyAbsRestarted", progress(CopyStage.Sending, sent = 120_000, restarted = true), "Started again")

    @Test
    fun notLinked() = row("CopyAbsNotLinked", progress(CopyStage.NotLinked), "not marked as the same book yet")

    @Test
    fun cancelled() = row("CopyAbsCancelled", progress(CopyStage.Cancelled), "Copy to $ABS cancelled")
}
