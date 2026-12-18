package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.centerY
import androidx.compose.ui.test.down
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.up
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Listen dock and the scrubber: they keep the controls up while used, never drop a seek, and read well to TalkBack. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ListenDockTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val range = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    private fun dock(state: ListenState, title: String, text: String, playing: Boolean = false, play: String = "Play from here", fix: String? = null) =
        ListenDockUi(ListenLine(state, title, text), isPlaying = playing, isLoading = false, progress = 0.3f, playLabel = play, fixLabel = fix)

    private fun panel(dock: ListenDockUi?, mode: EmberMode = EmberMode.Day, onInteraction: () -> Unit = {}, onScrubbing: (Boolean) -> Unit = {}, onSeek: (Float) -> Unit = {}) = rule.setContent {
        ParrotTheme(mode) {
            ReaderReadingPanel(
                dock = dock, isEink = mode == EmberMode.Eink, onContents = {}, onSearch = {}, onPlay = {}, onOpenListen = {}, onFix = {},
                onDisplay = {}, onSeek = onSeek, onAsk = {}, scrubber = ScrubberUi(0.2f, "Page 1", "10 min", "20%"),
                onInteraction = onInteraction, onScrubbing = onScrubbing,
            )
        }
    }

    // --- Item 1: a slow drag survives the idle timeout ---------------------------------------------------------

    @Test fun aSeekIsNotDroppedWhenThePanelHidesDuringADrag() {
        var visible by mutableStateOf(true)
        val seeks = mutableListOf<Float>()
        rule.setContent {
            ParrotTheme(EmberMode.Day) { if (visible) ReaderScrubber(0.2f, "Page 1", "10 min", "20%", onSeek = { seeks += it }) }
        }
        rule.onNode(range).performTouchInput { down(Offset(width * 0.1f, centerY)); moveTo(Offset(width * 0.8f, centerY)) }
        rule.runOnIdle { visible = false } // the idle clock ran out mid-drag
        rule.waitForIdle()
        assertEquals(1, seeks.size, "the jump was silently dropped")
        assertTrue(seeks.single() > 0.6f, "sought to ${seeks.single()}, not where the thumb was left")
    }

    @Test fun theScrubberHoldsTheControlsWhilePressedAndLetsGoAfter() {
        val holds = mutableListOf<Boolean>()
        val seeks = mutableListOf<Float>()
        var interactions = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderScrubber(0.2f, "Page 1", "10 min", "20%", onSeek = { seeks += it }, onInteraction = { interactions++ }, onScrubbing = { holds += it })
            }
        }
        rule.onNode(range).performTouchInput { down(Offset(width * 0.1f, centerY)); moveTo(Offset(width * 0.5f, centerY)) }
        rule.runOnIdle { assertEquals(true, holds.lastOrNull(), "controls not held while the scrubber is pressed: $holds") }
        assertTrue(interactions > 0, "the idle clock was not reset by the drag")
        rule.onNode(range).performTouchInput { up() }
        rule.runOnIdle {
            assertEquals(false, holds.lastOrNull(), "controls still held after release: $holds")
            assertEquals(1, seeks.size)
        }
    }

    @Test fun everyDockControlResetsTheIdleClock() {
        var interactions = 0
        panel(dock(ListenState.ERROR, "Can’t start Ava", "No internet", fix = "Use phone voice"), onInteraction = { interactions++ })
        rule.onNode(hasContentDescription("Play from here")).performClick()
        assertEquals(1, interactions, "Play")
        rule.onNode(hasContentDescription("Show listening controls")).performClick()
        assertEquals(2, interactions, "chevron")
        rule.onNodeWithText("Can’t start Ava").performClick()
        assertEquals(3, interactions, "title")
        rule.onNodeWithText("Use phone voice").performClick()
        assertEquals(4, interactions, "fix button")
    }

    // --- Item 2: what TalkBack reads -------------------------------------------------------------------------------

    private fun label(node: androidx.compose.ui.semantics.SemanticsNode): String =
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: ""

    @Test fun theTitleAndTheStateLineAndChevronShareOneNamedButton() {
        panel(dock(ListenState.PLAYING, "Chapter 1", "Playing · 1.25×", playing = true, play = "Pause"))
        rule.onNode(hasText("Chapter 1")).assertTextEquals("Chapter 1", "Playing · 1.25×")
        val open = rule.onNode(hasContentDescription("Show listening controls")).fetchSemanticsNode()
        assertEquals(Role.Button, open.config[SemanticsProperties.Role])
        assertTrue(open.config.contains(SemanticsActions.OnClick))
    }

    @Test fun anErrorReadsItsReasonAndOffersTheFixAfterIt() {
        panel(dock(ListenState.ERROR, "Can’t start Ava", "No internet, this chapter isn’t on the phone yet", fix = "Use phone voice"))
        rule.onNode(hasText("Can’t start Ava"))
            .assertTextEquals("Can’t start Ava", "No internet, this chapter isn’t on the phone yet")
        val order = rule.onAllNodes(hasClickAction() or hasText("Can’t start Ava")).fetchSemanticsNodes().map(::label).take(3)
        assertEquals(
            listOf("Play from here", "Show listening controls", "Use phone voice"),
            order,
        )
    }

    private fun liveRegion(state: ListenState, title: String = "Chapter 1"): LiveRegionMode? {
        panel(dock(state, title, "x"))
        return rule.onNode(hasText(title)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion)
    }

    @Test fun pausedIsAnnouncedPolitely() = assertEquals(LiveRegionMode.Polite, liveRegion(ListenState.PAUSED))

    @Test fun startingIsAnnouncedPolitely() = assertEquals(LiveRegionMode.Polite, liveRegion(ListenState.LOADING))

    // The minutes-left text changes every minute while playing: that is no state change to speak.
    @Test fun playingIsNotAnnouncedOnEveryTick() = assertEquals(null, liveRegion(ListenState.PLAYING))

    @Test fun theErrorIsAnnouncedWhenItAppears() {
        panel(dock(ListenState.ERROR, "Can’t start Ava", "No internet"))
        assertEquals(LiveRegionMode.Polite, rule.onNode(hasText("Can’t start Ava")).fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
    }

    // --- German at font scale 1.3 on a 320 dp wide screen (the Fold's outer screen): nothing cut off -------------------

    @Test fun theScrubberWordsAreNotCutOffInGermanAtFontScale13() {
        val start = "Seite 4 von 109 im Kapitel"
        val end = "Noch 1 Std. 8 Min. im Kapitel"
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(2.625f, fontScale = 1.3f),
            ) {
                ParrotTheme(EmberMode.Day) {
                    androidx.compose.foundation.layout.Box(Modifier.width(320.dp)) { ReaderScrubber(0.1f, start, end, "10 %", onSeek = {}) }
                }
            }
        }
        for (words in listOf(start, end)) {
            val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            rule.onNodeWithText(words).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            assertTrue(results.isNotEmpty() && !results.single().hasVisualOverflow, "'$words' is cut off")
        }
    }

    @Config(qualifiers = "w400dp-h700dp-xhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun wrappedDockStatusDoesNotStartWithASeparator() {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.3f)) {
                ParrotTheme(EmberMode.Day) {
                    Box(Modifier.width(228.dp)) {
                        ListenDock(
                            dock(ListenState.IDLE, "Listen from here", "System voice · phone voice · ready offline"),
                            isEink = false, onPlay = {}, onOpen = {}, onFix = {},
                        )
                    }
                }
            }
        }

        val node = rule.onNodeWithText("ready offline", substring = true, useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val layout = results.single()
        assertEquals(2, layout.lineCount)
        val secondLine = layout.layoutInput.text.text
            .substring(layout.getLineStart(1), layout.getLineEnd(1, visibleEnd = true))
            .trim()
        assertTrue(!secondLine.startsWith("·"), "The second line starts with a separator: $secondLine")
    }

    // --- Item 4: the scrubber on E-ink --------------------------------------------------------------------------------

    @Test fun onEinkTheScrubberTrackIsOutlinedNotSolid() {
        panel(null, EmberMode.Eink)
        rule.onNodeWithTag("scrubber-track-outline", useUnmergedTree = true).assertExists()
    }

    @Test fun inDayTheScrubberKeepsTheNormalTrack() {
        panel(null, EmberMode.Day)
        rule.onNodeWithTag("scrubber-track-outline", useUnmergedTree = true).assertDoesNotExist()
    }
}
