package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.TocItemUiModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What TalkBack is told by the Contents tabs and the in-book find bar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderA11yTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val state = ReaderViewState(
        bookType = BookType.EBOOK,
        bookUuid = "book",
        tableOfContents = listOf(TocItemUiModel("c1.xhtml", "Arrival"), TocItemUiModel("c2.xhtml", "Departure")),
        bookSearchQuery = "tea",
        bookSearchResults = listOf(0, 1).map {
            ReaderSearchResult("c1.xhtml", "text/html", "Arrival", 0.5, null, 0.25, "a cup of ", "tea", " later", it, "{}")
        },
        bookSearchComplete = true,
        bookSearchCount = 2,
        selectedSearchIndex = 0,
    )

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    @Test fun contentsTabsSaySelectedAndRole() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderContentsSheet(state = state, onChapterClick = {}, onSaved = {}, onToggleGroup = {}, onDismiss = {})
            }
        }
        rule.onNodeWithText("Chapters").assert(role(Role.Tab)).assertIsSelected()
        rule.onNodeWithText("Saved · 0").assert(role(Role.Tab)).assertIsNotSelected()
        rule.onNodeWithText("Contents").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test fun findBarReadsQueryAndPositionAndAnnouncesSteps() {
        rule.setContent { ParrotTheme(EmberMode.Day) { ReaderFindBar(state, {}) } }
        val node = rule.onNodeWithText("“tea”").fetchSemanticsNode()
        // No description replaces the visible query and "1 of 2"; the action is named instead.
        assertNull(node.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals("Show search results", node.config[SemanticsActions.OnClick].label)
        rule.onNodeWithText("“tea”").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
    }

    private fun dock(state: ListenState, title: String, text: String, playing: Boolean = false, play: String = "Play from here") =
        ListenDockUi(ListenLine(state, title, text), isPlaying = playing, isLoading = false, progress = 0.3f, playLabel = play)

    private fun panel(dock: ListenDockUi?) = rule.setContent {
        ParrotTheme(EmberMode.Day) {
            ReaderReadingPanel(
                dock = dock, isEink = false, onContents = {}, onSearch = {}, onPlay = {}, onOpenListen = {}, onFix = {},
                onDisplay = {}, onSeek = {}, onAsk = {},
            )
        }
    }

    private fun assertToolsAreFixed(d: ListenDockUi?) {
        panel(d)
        listOf("Contents", "Search", "Ask", "Display").forEach { rule.onNodeWithText(it).assert(role(Role.Button)) }
        // QA-BUG-0582: no tile is called Listen, Audio or Listening whatever plays.
        listOf("Listen", "Audio", "Listening").forEach { rule.onNodeWithText(it).assertDoesNotExist() }
        // "Aa" is decoration: the Display tile reads its label alone.
        rule.onNodeWithText("Aa", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theFourToolsAreFixedWithNoDock() = assertToolsAreFixed(null)

    @Test fun theFourToolsAreFixedWhileIdle() =
        assertToolsAreFixed(dock(ListenState.IDLE, "Listen from here", "Ava · natural voice"))

    @Test fun theFourToolsAreFixedWhilePlaying() =
        assertToolsAreFixed(dock(ListenState.PLAYING, "Chapter 1", "Playing · 1×", playing = true, play = "Pause"))

    @Test fun theFourToolsAreFixedWhilePaused() =
        assertToolsAreFixed(dock(ListenState.PAUSED, "Chapter 1", "Paused", play = "Play"))

    @Test fun thePlayButtonNamesItselfAndTheWordsSayTheState() {
        panel(dock(ListenState.IDLE, "Listen from here", "Ava · natural voice · ready offline"))
        rule.onNode(hasContentDescription("Play from here")).assertExists()
        // The state is read once, with the title, not again on the button.
        rule.onNodeWithText("Listen from here").assertTextEquals("Listen from here", "Ava · natural voice · ready offline")
        assertEquals(Role.Button, rule.onNodeWithContentDescription("Show listening controls").fetchSemanticsNode().config[SemanticsProperties.Role])
    }

    @Test fun theOpenControlKeepsItsNameWhilePlaying() {
        panel(dock(ListenState.PLAYING, "Chapter 1", "Playing · 1.25×", playing = true, play = "Pause"))
        rule.onNodeWithContentDescription("Show listening controls").assertExists()
        rule.onNode(hasContentDescription("Pause")).assertExists()
        rule.onNodeWithText("Chapter 1").assertTextEquals("Chapter 1", "Playing · 1.25×")
    }

    @Test fun anErrorOffersItsFixAsAButton() {
        panel(dock(ListenState.ERROR, "Can’t start Ava", "No internet").copy(fixLabel = "Use phone voice"))
        rule.onNodeWithText("Use phone voice").assert(role(Role.Button))
    }

    private fun pageNode(on: Boolean, state: ReaderViewState, sent: MutableList<ReaderIntent>) = run {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                Box(Modifier.size(100.dp).testTag("page").screenReaderPageTurns(on, state) { sent += it })
            }
        }
        rule.onNodeWithTag("page").fetchSemanticsNode().config
    }

    @Test fun pageTurnsAreScreenReaderActionsAndTheNewPageIsAnnounced() {
        val sent = mutableListOf<ReaderIntent>()
        val page = pageNode(true, state.copy(chapterInfo = ChapterInfo(currentPage = 3, totalPages = 10)), sent)
        assertEquals(listOf("Page 3 of 10 in chapter"), page[SemanticsProperties.ContentDescription])
        assertEquals(LiveRegionMode.Polite, page[SemanticsProperties.LiveRegion])
        val actions = page[SemanticsActions.CustomActions]
        assertEquals(listOf("Next page", "Previous page"), actions.map { it.label })
        actions.forEach { it.action() }
        assertEquals(listOf(ReaderIntent.GoToNextPage, ReaderIntent.GoToPreviousPage), sent)
    }

    @Test fun pageTurnsStayQuietOverPlayingAudio() {
        val page = pageNode(true, state.copy(isPlaying = true, bookTitle = "Emma"), mutableListOf())
        assertEquals(listOf("Emma"), page[SemanticsProperties.ContentDescription])
        assertNull(page.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test fun pageTurnsAreLeftOutWithoutAScreenReader() {
        val page = pageNode(false, state, mutableListOf())
        assertNull(page.getOrNull(SemanticsActions.CustomActions))
        assertNull(page.getOrNull(SemanticsProperties.ContentDescription))
    }
}
