package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.testing.textShownInSessionReplay
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.cast.CastQuoteHit
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.recap.RecapProse
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Session replay is a screenshot, and PostHog blanks only what carries the `ph-no-capture` semantics. Every reader surface that
 * shows the book's own words (owner, 2026-11-15) is rendered here with a planted sentence, and the walk fails on any node that
 * would be drawn in the clear. The surfaces that cannot be rendered in a host test are pinned by source below.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SessionReplayBookTextTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    /** What is shown in the clear on every root (the page and each sheet), minus nothing: all text. */
    private fun textInTheClear(): List<String> = rule.onAllNodes(isRoot(), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { it.textShownInSessionReplay() }

    private fun assertBookTextHidden(vararg planted: String) {
        val clear = textInTheClear()
        planted.forEach { word -> assertTrue(clear.none { word in it }, "\"$word\" is drawn in the clear in a session recording: $clear") }
    }

    @Test
    fun chapterTitlesInTheContentsSheetAreHidden() {
        val state = ReaderViewState(
            bookType = BookType.EBOOK,
            bookUuid = "book",
            tableOfContents = listOf(TocItemUiModel("c1.xhtml", "Chapter of Secret Arrival"), TocItemUiModel("c2.xhtml", "Chapter of Secret Departure")),
        )
        rule.setContent {
            ParrotTheme(EmberMode.Day) { ReaderContentsSheet(state = state, onChapterClick = {}, onSaved = {}, onToggleGroup = {}, onDismiss = {}) }
        }
        assertBookTextHidden("Secret Arrival", "Secret Departure")
    }

    @Test
    fun chapterSearchResultsAreHidden() {
        val item = TocItemUiModel("c1.xhtml", "Chapter of Secret Arrival")
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ContentsSearchResults(listOf(item), listOf(TocMatch(0, item, null, 11..16)), isEink = false, onNavigateToHref = {})
            }
        }
        assertBookTextHidden("Secret Arrival")
    }

    @Test
    fun theQuotedSentenceOfThisIsIsHidden() {
        val hit = CastQuoteHit("c1.xhtml", 0, 20, "“The quoted sentence from the book,” she said.", characterId = null)
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CastThisIsSheet(CastThisIs.Pick(hit), roster = emptyList(), isEink = false, onChoose = { _, _ -> }, onClose = {})
            }
        }
        assertBookTextHidden("quoted sentence from the book")
    }

    @Test
    fun theRecapProseAndItsStoppedAtLineAreHidden() {
        rule.setContent { ParrotTheme(EmberMode.Day) { RecapProse("The heroes crossed the Misty Pass at dawn.\n\nStopped at: the gate of Karth.") } }
        assertBookTextHidden("Misty Pass", "gate of Karth")
    }

    @Test
    fun theRecapSheetHidesItsWholeBody() {
        assertTrue("Column(Modifier.noSessionReplay()" in source("commonMain/kotlin/com/retro99/reader/ui/recap/ReaderRecapBanner.kt"))
    }

    @Test
    fun thePdfPageIsMaskedInComposeAndTheAndroidViewIsTagged() {
        val pdf = source("androidMain/kotlin/com/retro99/reader/ui/reader/PdfReaderView.android.kt")
        assertTrue("modifier = modifier.noSessionReplay().fillMaxSize()" in pdf, "the Compose mask")
        assertTrue("SESSION_REPLAY_NO_CAPTURE_TAG" in pdf, "the view tag")
    }

    @Test
    fun comicPagesAreMasked() {
        assertTrue("noSessionReplay()" in source("commonMain/kotlin/com/retro99/reader/ui/reader/ComicReader.kt"))
    }

    private fun source(path: String) = File("src/$path").readText()
}
