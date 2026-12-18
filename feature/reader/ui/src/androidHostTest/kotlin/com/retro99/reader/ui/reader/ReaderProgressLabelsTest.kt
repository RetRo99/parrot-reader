package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.ChapterProgressDisplayMode
import com.retro99.reader.domain.model.ProgressBarPosition
import com.retro99.reader.domain.model.ProgressIndicatorMode
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.ChapterReadingTimeInfo
import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.publication.PublicationState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The footer and Contents show one set of progress numbers, each saying what it counts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderProgressLabelsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val settings = ReaderSettingsUiModel(showBookPages = false)

    private val state = ReaderViewState(
        bookType = BookType.EBOOK,
        bookUuid = "book",
        tableOfContents = listOf(TocItemUiModel("c2.xhtml", "Chapter 2"), TocItemUiModel("c3.xhtml", "Chapter 3")),
        publicationState = PublicationState(
            publication = null,
            settings = settings,
            position = PositionUiModel(
                createdAt = null, href = "c3.xhtml", type = "application/xhtml+xml", title = "Chapter 3",
                progression = 0.4, position = 12, totalProgression = 0.07, chapterIndex = 2, totalChapters = 61,
            ),
        ),
        chapterInfo = ChapterInfo(currentPage = 3, totalPages = 10),
        chapterReadingTimeInfo = ChapterReadingTimeInfo(remainingMinutes = 19, remainingWords = 4000, totalWords = 6000, wordsPerMinute = 210),
    )

    /** The footer as ReaderOverlay feeds it, from the view state's own fields. */
    @androidx.compose.runtime.Composable
    private fun Footer(
        settings: ReaderSettingsUiModel,
        currentTime: String,
        wide: Boolean,
        position: PositionUiModel? = state.currentPosition,
    ) = AnimatedProgressBar(
        settings = settings,
        areControlsVisible = true,
        position = ProgressBarPosition.BOTTOM,
        lastKnownPosition = position,
        chapterTitle = "Chapter 3",
        chapterReadingTimeInfo = state.chapterReadingTimeInfo,
        chapterInfo = state.chapterInfo,
        bookPage = state.bookPage,
        currentTime = currentTime,
        wide = wide,
    )

    private fun count(text: String) = rule.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun countContaining(text: String) =
        rule.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().size

    @Test fun footerAndContentsShowTheSameNumbersEachWithItsScope() {
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                Column {
                    Footer(settings, currentTime = "", wide = false)
                    Column(Modifier.height(700.dp)) {
                        ReaderContentsSheet(state, {}, {}, {}, {}, docked = true)
                    }
                }
            }
        }
        // Each number once in the footer and once in Contents, worded the same.
        assertEquals(2, count("Page 3 of 10 in chapter"))
        assertEquals(2, count("19 min left in chapter"))
        assertEquals(2, countContaining("7% of book"))
    }

    @Test fun theProgressBarSaysWhatItCounts() {
        rule.setContent { ParrotTheme(EmberMode.Night) { Footer(settings, currentTime = "", wide = false) } }
        val bar = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo), useUnmergedTree = true)
            .fetchSemanticsNodes().single()
        assertEquals(listOf("40% of chapter"), bar.config[SemanticsProperties.ContentDescription])
    }

    @Test fun wideFooterShowsTheClockAndBookProgressWhenTheSettingsAreOn() {
        rule.setContent { ParrotTheme(EmberMode.Night) { Footer(settings, currentTime = "16:44", wide = true) } }
        assertEquals(1, countContaining("16:44"))
        assertEquals(1, countContaining("7% of book"))
    }

    @Test fun wideFooterDropsTheClockAndBookProgressWhenTheSettingsAreOff() {
        // The view model leaves currentTime empty when Show the time is off.
        rule.setContent {
            ParrotTheme(EmberMode.Night) { Footer(settings.copy(showTotalProgress = false), currentTime = "", wide = true) }
        }
        assertEquals(0, countContaining("of book"))
        assertEquals(0, countContaining("%"))
        assertEquals(1, countContaining("19 min left in chapter"))
    }

    @Test fun aPdfSaysOfBookEverywhereBecauseItsChapterIsTheBook() {
        val pdf = state.currentPosition!!.copy(href = PdfPosition.HREF, progression = 0.1, totalProgression = 0.34)
        val pdfSettings = settings.copy(
            chapterProgressDisplayMode = ChapterProgressDisplayMode.PERCENTAGE,
            progressIndicatorMode = ProgressIndicatorMode.CHAPTER,
        )
        rule.setContent { ParrotTheme(EmberMode.Night) { Footer(pdfSettings, currentTime = "", wide = false, position = pdf) } }
        assertEquals(0, countContaining("of chapter"))
        assertEquals(1, countContaining("34% of book"))
        val bar = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo), useUnmergedTree = true)
            .fetchSemanticsNodes().single()
        assertEquals(listOf("34% of book"), bar.config[SemanticsProperties.ContentDescription])
    }

    @Test fun contentsHeaderNeverCutsThePercent() {
        val long = state.copy(
            tableOfContents = listOf(TocItemUiModel("c3.xhtml", "Chapter 3: a chapter title long enough to fill the whole line of a phone")),
        )
        rule.setContent {
            ParrotTheme(EmberMode.Night) { Column(Modifier.width(360.dp).height(700.dp)) { ReaderContentsSheet(long, {}, {}, {}, {}, docked = true) } }
        }
        // The percent is a Text of its own: the title gives way to it (Robolectric measures a character as a pixel, so the cut itself is checked on a phone).
        assertEquals(1, count(" · 7% of book"))
    }

    @Test fun theCurrentChapterCardDescribesWhatItShows() {
        rule.setContent {
            ParrotTheme(EmberMode.Night) { Column(Modifier.height(700.dp)) { ReaderContentsSheet(state, {}, {}, {}, {}, docked = true) } }
        }
        val card = rule.onAllNodes(hasContentDescription("Current chapter", substring = true), useUnmergedTree = true)
            .fetchSemanticsNodes().single()
        assertEquals(
            listOf("Current chapter, Chapter 3. Page 3 of 10 in chapter. 19 min left in chapter"),
            card.config[SemanticsProperties.ContentDescription],
        )
    }
}
