package com.retro99.onboarding.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.StepId
import com.retro99.base.ui.testing.assertFitsScreen
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * QA-BUG-2874: the Ready and Book steps on a 360x640 phone at font scale 1.3 (the window is 600 dp high: a real 640 dp phone loses about
 * 40 dp to the status and gesture bars). Where the step does not fit, the content scrolls above the main button: the passage keeps
 * at least three whole lines and every row can be scrolled fully into view above the button.
 */
abstract class ReadyLargeTextBase : ListenComposeBase() {
    private var density by mutableStateOf<Density?>(null)

    protected fun showStep(step: StepId, mode: EmberMode, setup: (OnboardingController) -> Unit = {}) {
        val c = testController().also { setup(it); it.go(step) }
        compose.setContent {
            ParrotTheme(mode) {
                density = LocalDensity.current
                OnboardingContent(
                    c, onMode = c::setMode, onOpenLibrary = {},
                    bookStep = { s, k -> BookStepContent(s, k, file = FileStatus.Idle, onAddFile = {}, onChoose = c::chooseBook) },
                    listenPlayer = { fake },
                )
            }
        }
        settle()
    }

    private fun mainTop() = compose.onNodeWithTag("onboarding-main").fetchSemanticsNode().boundsInRoot.top

    private fun assertWholeAboveMain(node: SemanticsNodeInteraction, name: String) {
        val n = node.fetchSemanticsNode()
        val b = n.boundsInRoot // clipped by the scrolling page: a node cut at the edge is shorter than its own size
        assertTrue("$name shows ${b.height} of ${n.size.height} px, top ${b.top} bottom ${b.bottom}, main top ${mainTop()}", b.height >= n.size.height - 1f)
        assertTrue("$name bottom ${b.bottom} is under the main button at ${mainTop()}", b.bottom <= mainTop() + 1f)
    }

    protected fun assertWholeLines(passageTag: String, viewportTag: String, textSp: Float, lines: Int) {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag(passageTag).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!.invoke(results)
        val count = results.single().lineCount
        val viewport = compose.onNodeWithTag(viewportTag).fetchSemanticsNode().boundsInRoot.height
        val needed = with(density!!) { lines * (textSp * 1.5f).sp.toPx() }
        assertTrue("the passage has $count lines", count >= lines)
        assertTrue("$viewportTag shows ${viewport}px, $lines whole lines need $needed", viewport >= needed - 1f)
    }

    private fun readyKeepsThreeLinesAndEveryRowReachable(mode: EmberMode) {
        showStep(StepId.Done, mode)
        assertWholeLines("book-card-excerpt", "book-card-viewport", textSp = 18f, lines = 3)
        listOf("Voice", "Text size", "Mode").forEach { label ->
            val change = compose.onNodeWithContentDescription("Change $label")
            change.performScrollTo()
            assertWholeAboveMain(compose.onNodeWithText(label), "$mode $label")
            assertWholeAboveMain(change, "$mode Change $label")
        }
    }

    @Test fun readyInDayKeepsThreeWholePassageLinesAndEverySummaryRowReachable() = readyKeepsThreeLinesAndEveryRowReachable(EmberMode.Day)
    @Test fun readyInNightKeepsThreeWholePassageLinesAndEverySummaryRowReachable() = readyKeepsThreeLinesAndEveryRowReachable(EmberMode.Night)
    @Test fun readyInEinkKeepsThreeWholePassageLinesAndEverySummaryRowReachable() = readyKeepsThreeLinesAndEveryRowReachable(EmberMode.Eink)

    @Test
    fun theBookStepKeepsThreeWholeExcerptLinesAndBothAddRowsReachable() {
        showStep(StepId.Book, EmberMode.Day)
        assertWholeLines("book-card-excerpt", "book-card-viewport", textSp = 17f, lines = 3)
        listOf("book-add-file", "book-connect").forEach { tag ->
            compose.onNodeWithTag(tag).performScrollTo()
            assertWholeAboveMain(compose.onNodeWithTag(tag), tag)
        }
    }
}

/** K1 (setup-r2 fix round 2): this proof replaces the "step-scroll" exemption in StepFitComposeTest, at both large scales and two short windows. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h600dp-port-xxhdpi", fontScale = 1.3f)
class ReadyLargeTextComposeTest : ReadyLargeTextBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h600dp-port-xxhdpi", fontScale = 1.15f)
class ReadyLargeText115W360ComposeTest : ReadyLargeTextBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h700dp-port-xxhdpi", fontScale = 1.3f)
class ReadyLargeText130W390ComposeTest : ReadyLargeTextBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h700dp-port-xxhdpi", fontScale = 1.15f)
class ReadyLargeText115W390ComposeTest : ReadyLargeTextBase()

/**
 * QA-BUG-2923: at font 1.0 the Ready step fits one screen on a 360x740 and a 390x844 phone (the card gives way first, down to its three
 * whole passage lines), and the page scrolls only when even three lines do not fit (the 360x600 window of a 640 dp phone).
 */
abstract class ReadyFitsBase(private val widthDp: Int, private val heightDp: Int) : ReadyLargeTextBase() {
    private fun readyFits(mode: EmberMode) {
        val c = testController().also { it.go(StepId.Done) }
        assertFitsScreen(
            widthDp = widthDp, heightDp = heightDp, bottomActionTag = "onboarding-main", mode = mode,
            innerScrollTags = setOf("listen-passage", "book-card-viewport", "sample-viewport"),
        ) {
            ParrotTheme(mode) {
                OnboardingContent(
                    c, onMode = c::setMode, onOpenLibrary = {},
                    bookStep = { s, k -> BookStepContent(s, k, file = FileStatus.Idle, onAddFile = {}, onChoose = c::chooseBook) },
                    listenPlayer = { fake },
                )
            }
        }
    }

    @Test fun readyFitsWithoutScrollingInDay() = readyFits(EmberMode.Day)
    @Test fun readyFitsWithoutScrollingInNight() = readyFits(EmberMode.Night)
    @Test fun readyFitsWithoutScrollingInEink() = readyFits(EmberMode.Eink)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xxhdpi")
class ReadyFits360x740ComposeTest : ReadyFitsBase(360, 740)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-port-xxhdpi")
class ReadyFits390x844ComposeTest : ReadyFitsBase(390, 844)

/** Font 1.0 on the 360x600 window of a 640 dp phone: the page scrolls, with three whole lines and every row reachable. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h600dp-port-xxhdpi")
class ReadyLargeText100W360ComposeTest : ReadyLargeTextBase()
