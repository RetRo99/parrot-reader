package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import com.retro99.saved.ui.SAVED_ITEM_ROW_TAG
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import com.retro99.saved.domain.model.SavedFilter

import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.publication.PublicationState
import com.retro99.reader.ui.reader.saved.ReaderSavedState
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.model.TextAnchor
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import kotlin.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * QA-BUG-2446, 2448, 2449: in a short window the Contents and Marks lists and the Listen panel must stay usable.
 * One set of checks, run sideways (891x411 dp), in a short wide window (1000x450) and in split-screen (411x450).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class ShortWindowSheetsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val here = PositionUiModel(
        createdAt = null, href = "c2.xhtml", type = "application/xhtml+xml", title = "Chapter 2",
        progression = 0.4, position = 12, totalProgression = 0.1, chapterIndex = 1, totalChapters = 20,
    )

    // The worst case seen on the S24: the prepare card, the audio line and a Back chip all show.
    private val state = ReaderViewState(
        bookType = BookType.EBOOK,
        bookUuid = "book",
        tableOfContents = (1..20).map { TocItemUiModel("c$it.xhtml", "Chapter $it") },
        publicationState = PublicationState(publication = null, settings = com.retro99.reader.ui.model.ReaderSettingsUiModel(), position = here),
        prepareNextHrefs = listOf("c3.xhtml", "c4.xhtml", "c5.xhtml"),
        preparedChapterStatuses = mapOf("c1.xhtml" to PreparedChapterStatus.Ready()),
        returnHistory = ReturnHistory().jumped(here, JumpKind.CONTENTS),
    )

    private fun show(onChapter: (String) -> Unit = {}) = rule.setContent {
        ParrotTheme(EmberMode.Night) {
            Box(Modifier.fillMaxSize()) {
                ReaderContentsSheet(
                    state = state, onChapterClick = onChapter, onSaved = {}, onToggleGroup = {}, onDismiss = {},
                    hostSheet = false,
                    tabs = { BookPanelTabs(BookTab.CONTENTS, marksCount = 2, onSelect = {}) },
                    belowTabs = { ReturnChips(state.returnHistory, null, {}, {}, horizontalInset = 24.dp) },
                )
            }
        }
    }

    private fun shownChapters() = (1..20).count { rule.onNode(hasText("Chapter $it")).isDisplayed() }

    @Test fun threeChapterRowsShowSideways() {
        show()
        rule.waitForIdle()
        assertTrue("only ${shownChapters()} chapter rows show", shownChapters() >= 3)
    }

    @Test fun aChapterRowCanBeTappedSideways() {
        val picked = mutableListOf<String>()
        show { picked += it }
        rule.waitForIdle()
        val row = (1..20).first { rule.onNode(hasText("Chapter $it")).isDisplayed() }
        rule.onNode(hasText("Chapter $row")).assertHasClickAction().performClick()
        assertEquals(listOf("c$row.xhtml"), picked)
    }

    private fun mark(n: Int) = SavedItem(
        id = "m$n", book = SavedBookRef(key = "library:b", uuid = "b", title = "Book", author = null),
        type = SavedItemType.Highlight,
        location = SavedLocation("c$n.xhtml", null, 0.5, n / 20.0, null, "Chapter $n"),
        anchor = TextAnchor(null, "Quote number $n", null), color = HighlightColor.Default, note = null, audio = null,
        snippetPending = false, createdAt = Instant.fromEpochMilliseconds(0), updatedAt = Instant.fromEpochMilliseconds(0),
        remoteRevision = null,
    )

    private fun showMarks(marks: ReaderViewState) = rule.setContent {
        ParrotTheme(EmberMode.Night) {
            Box(Modifier.fillMaxSize()) {
                ReaderContentsSheet(
                    state = marks, onChapterClick = {}, onSaved = {}, onToggleGroup = {}, onDismiss = {}, hostSheet = false,
                    tabs = { BookPanelTabs(BookTab.MARKS, marksCount = 12, onSelect = {}) },
                    belowTabs = { ReturnChips(marks.returnHistory, null, {}, {}, horizontalInset = 24.dp) },
                )
            }
        }
    }

    private val twelveMarks get() = state.copy(returnHistory = ReturnHistory(), contentsTab = ContentsTab.SAVED, saved = ReaderSavedState(items = (1..12).map(::mark)))

    private fun markList() = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))

    // QA-BUG-2449: Marks sideways showed about one row. Fully shown: the whole row (its tagged node) sits inside the list's bounds.
    @Test fun threeMarkRowsAreFullyShownSideways() {
        showMarks(twelveMarks)
        rule.waitForIdle()
        // Marks opens at the top (chips first); after one scroll past them the rows fill the list.
        markList().performScrollToIndex(1)
        rule.waitForIdle()
        val list = markList().getBoundsInRoot()
        val nodes = rule.onAllNodes(hasTestTag(SAVED_ITEM_ROW_TAG), useUnmergedTree = true)
        val inside = nodes.fetchSemanticsNodes().indices.count {
            val b = nodes[it].getBoundsInRoot()
            b.top >= list.top && b.bottom <= list.bottom
        }
        assertTrue("only $inside mark rows are fully inside the list $list", inside >= 3)
    }

    // The Edit and Export pills were cut at the bottom of the Marks footer.
    @Test fun footerButtonsSitInsideTheSheet() {
        showMarks(twelveMarks)
        rule.waitForIdle()
        val root = rule.onRoot().getBoundsInRoot()
        val list = markList().getBoundsInRoot()
        for (label in listOf("Edit", "Export")) {
            rule.onNode(hasText(label)).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val b = rule.onNode(hasText(label)).getBoundsInRoot()
            assertTrue("$label $b is not inside the sheet $root", b.top >= list.bottom && b.bottom <= root.bottom && b.left >= root.left && b.right <= root.right)
        }
    }

    // An active filter shows when Marks opens: the list starts at its top, not past the chips.
    @Test fun marksOpenAtTheTopWhenAFilterIsActive() {
        showMarks(twelveMarks.copy(saved = twelveMarks.saved.copy(filter = SavedFilter.Highlights)))
        rule.waitForIdle()
        val list = markList().getBoundsInRoot()
        val chip = rule.onNode(hasText("Highlights") and isSelectable()).getBoundsInRoot()
        assertTrue("the active filter chip $chip is not inside the list $list", chip.top >= list.top && chip.bottom <= list.bottom)
    }

    // 12 marks, filter on All: opens at item 0, the chips whole inside the list.
    @Test fun marksOpenAtTheTopWithTwelveMarksAndAllFilter() {
        showMarks(twelveMarks)
        rule.waitForIdle()
        val list = markList().getBoundsInRoot()
        val chip = rule.onNode(hasText("All") and isSelectable()).getBoundsInRoot()
        assertTrue("the All chip $chip is not inside the list $list", chip.top >= list.top && chip.bottom <= list.bottom)
    }

    // With only a few marks the list cannot scroll past the chips: it stays at the top, the chips whole.
    @Test fun aFewMarksShowTheChipsWhole() {
        showMarks(twelveMarks.copy(saved = ReaderSavedState(items = (1..2).map(::mark))))
        rule.waitForIdle()
        val list = markList().getBoundsInRoot()
        val chip = rule.onNode(hasText("All") and isSelectable()).getBoundsInRoot()
        assertTrue("the All chip $chip is cut by the list $list", chip.top >= list.top)
    }

    @Test fun contentsHeaderButtonsAre48dp() {
        show()
        rule.waitForIdle()
        rule.onNode(hasContentDescription("Close")).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
    }

    private fun listenSheet(chapterLabel: String = "Chapter 1", onBack: () -> Unit = {}) {
        val ui = AudioSheetUi(
            isNarration = false, chapterLabel = chapterLabel, isAwayFromVoice = false, isPlaying = true, isLoading = false,
            positionMs = 0, totalMs = null, sentencePosition = TtsSentencePosition(108, 482), speed = 1f, rate = 1f, pitch = 1f,
            voice = null, isVoicePreparing = false, preparationProgress = null, voiceDownloadFailed = false,
            sleepRemainingMs = null, isAudioOnly = false, isEink = false,
        )
        // The Listen page registers its own dismiss as what the scrim, Escape and Back mean.
        val actions = AudioSheetActions(
            onDismiss = onBack, onStop = {}, onPlayPause = {}, onSeek = {}, onSkipBack = {}, onSkipForward = {},
            onPreviousChapter = {}, onNextChapter = {}, onSpeed = {}, onRate = {}, onPitch = {},
            onChangeVoice = {}, onSelectSource = {}, onAudioOnly = {}, onStartSleepTimer = {}, onCancelSleepTimer = {},
        )
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                ListenPanel(ListenPanelState.Listen, isEink = false, onBack = onBack) { ReaderAudioSheet(ui, false, false, actions) }
            }
        }
        rule.waitForIdle()
    }

    // QA-BUG-2448: the Listen panel sideways clipped the play/pause button.
    @Test fun listenPanelPlayButtonIsFullyShownAndTheTopOfThePageStaysVisible() {
        listenSheet()
        rule.onNode(hasContentDescription("Pause")).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val b = rule.onNode(hasContentDescription("Pause")).getBoundsInRoot()
        val panel = rule.onNode(isDialog()).getBoundsInRoot()
        assertTrue("pause $b outside the panel $panel", b.bottom <= panel.bottom - 8.dp && b.top >= panel.top)
        assertTrue("panel only ${panel.bottom - panel.top} tall", panel.bottom - panel.top >= 300.dp)
        assertTrue("the panel $panel covers the top of the page", panel.top >= LISTEN_PANEL_TOP_GAP)
    }

    @Test fun aLongChapterTitleLeavesRoomToScrollToPlayback() {
        listenSheet(chapterLabel = "A very long chapter title that wraps over many lines ".repeat(30))
        rule.onNode(hasContentDescription("Pause")).performScrollTo().assertIsDisplayed()
    }

    // A tap on the scrim strip above the panel (below the status bar) dismisses it.
    @Test fun tappingTheScrimAboveTheListenPanelDismissesIt() {
        var back = 0
        listenSheet { back++ }
        rule.onRoot().performTouchInput { click(Offset(width / 2f, (LISTEN_PANEL_TOP_GAP / 2).toPx())) }
        rule.waitForIdle()
        assertEquals(1, back)
    }

    @Test fun listenPanelLeavesTheStatusBarAndAGapOnAShortWindow() {
        assertEquals(363.dp, listenPanelHeight(411.dp, 24.dp))
        assertEquals(400.dp, listenPanelHeight(800.dp, 24.dp))
    }

    @Test fun aSidewaysPhoneIsShortAndAnUprightOneIsNot() {
        assertTrue(sheetIsShort(411f))
        assertTrue(!sheetIsShort(800f))
    }
}

@Config(sdk = [34], qualifiers = "w891dp-h411dp-land-mdpi")
class ContentsSheetSidewaysTest : ShortWindowSheetsTest()

@Config(sdk = [34], qualifiers = "w1000dp-h450dp-land-mdpi")
class ShortWideWindowSheetsTest : ShortWindowSheetsTest()

@Config(sdk = [34], qualifiers = "w411dp-h450dp-port-mdpi")
class SplitScreenSheetsTest : ShortWindowSheetsTest()
