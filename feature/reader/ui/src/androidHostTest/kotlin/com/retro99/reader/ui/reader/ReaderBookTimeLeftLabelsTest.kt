package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.ChapterReadingTimeInfo
import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.publication.PublicationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Contents shows the book's time left (reading time) on its own line under the header's
 * chapter and "N% of book"; the current-chapter card keeps the chapter's lines only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderBookTimeLeftLabelsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    /** 200 words a minute; [left] words left in Chapter 3, [later] in Chapter 4. */
    private fun state(
        totalProgression: Double = 0.35,
        left: Int = 3_800,
        later: Int? = 9_200,
        href: String = "c3.xhtml",
        title: String = "Chapter 3",
    ) = ReaderViewState(
        bookType = BookType.EBOOK,
        bookUuid = "book",
        bookWords = later?.let { listOf(ChapterWords("c2.xhtml", 5_000), ChapterWords("c3.xhtml", 6_000), ChapterWords("c4.xhtml", it)) },
        tableOfContents = listOf(TocItemUiModel("c2.xhtml", "Chapter 2"), TocItemUiModel("c3.xhtml", title), TocItemUiModel("c4.xhtml", "Chapter 4")),
        publicationState = PublicationState(
            publication = null,
            settings = ReaderSettingsUiModel(showBookPages = false),
            position = PositionUiModel(
                createdAt = null, href = href, type = "application/xhtml+xml", title = title,
                progression = 0.4, position = 12, totalProgression = totalProgression, chapterIndex = 2, totalChapters = 61,
            ),
        ),
        chapterInfo = ChapterInfo(currentPage = 3, totalPages = 10),
        chapterReadingTimeInfo = ChapterReadingTimeInfo(remainingMinutes = left / 200, remainingWords = left, totalWords = 6_000, wordsPerMinute = 200),
    )

    private fun show(state: ReaderViewState, width: Int = 600) = rule.setContent {
        ParrotTheme(EmberMode.Night) { Column(Modifier.width(width.dp).height(700.dp)) { ReaderContentsSheet(state, {}, {}, {}, {}, docked = true) } }
    }

    private fun nodes(text: String) = rule.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes()

    private fun count(text: String) = nodes(text).size

    private fun countContaining(text: String) =
        rule.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun cardDescription() = rule.onAllNodes(hasContentDescription("Current chapter", substring = true), useUnmergedTree = true)
        .fetchSemanticsNodes().single().config[SemanticsProperties.ContentDescription].single()

    @Test fun hoursAndMinutesHaveALineOfTheirOwnInTheHeaderOnly() {
        show(state())
        // 3 800 + 9 200 words at 200 a minute.
        assertEquals(1, count("1 h 5 min left in book"))
        assertEquals(1, count(" · 35% of book"))
        assertEquals("Current chapter, Chapter 3. Page 3 of 10 in chapter. 19 min left in chapter", cardDescription())
    }

    @Test fun underAnHourShowsMinutesOnly() {
        show(state(later = 1_200))
        assertEquals(1, count("25 min left in book"))
    }

    @Test fun onTheLastChapterTheBookLineEqualsTheChapterLine() {
        show(state(href = "c4.xhtml", title = "Chapter 4", left = 100))
        assertEquals(1, count("<1 min left in chapter"))
        assertEquals(1, count("<1 min left in book"))
        assertEquals(0, countContaining("0 min left in book"))
    }

    @Test fun nothingUntilTheWordsAreCounted() {
        show(state(later = null))
        assertEquals(1, count(" · 35% of book"))
        assertEquals(0, countContaining("in book"))
    }

    @Test fun aPdfShowsNoTimeLeft() {
        show(state(totalProgression = 0.34, href = PdfPosition.HREF))
        assertEquals(0, countContaining("left in book"))
    }

    @Test fun theBookLineSitsBelowTheChapterTitleRowAndLeavesTheTitleItsWidth() {
        val long = "Chapter 3: a chapter title long enough to fill the whole line of a phone"
        show(state(title = long), width = 360)
        val percent = nodes(" · 35% of book").single().boundsInRoot
        val book = nodes("1 h 5 min left in book").single().boundsInRoot
        val title = nodes(long).single { it.boundsInRoot.top < book.top }.boundsInRoot
        // Its own line: below the title row, which holds only the chapter title and the percent.
        assertTrue("book $book under percent $percent", book.top >= percent.bottom)
        assertTrue("title $title and percent $percent share a row", title.top == percent.top)
    }
}
