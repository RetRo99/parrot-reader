package com.retro99.onboarding.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val LONG = "Of my grandfather Verus I have learned to be gentle and meek, and to refrain from all anger and passion. " +
    "From the fame and memory of him that begot me I have learned both shamefastness and manlike behaviour. " +
    "Of my mother I have learned to be religious, and bountiful, and to forbear not only to do, but to intend a wrong. " +
    "Of my great-grandfather, both to frequent public schools and auditories, and to get me good teachers at home. " +
    "Of him that brought me up, not to be fond of either of the green or the blue at the circus games."
private const val OTHER = "It was a bright cold day in April, and the clocks were striking thirteen. Winston Smith, his chin nuzzled into his breast " +
    "in an effort to escape the vile wind, slipped quickly through the glass doors of Victory Mansions, though not quickly enough to prevent " +
    "a swirl of gritty dust from entering along with him. The hallway smelt of boiled cabbage and old rag mats. At one end of it a coloured " +
    "poster, too large for indoor display, had been tacked to the wall. It depicted simply an enormous face, more than a metre wide."
private const val SHORT = "She was tired of sitting by her sister on the bank."

private fun model(text: String) = BookCardModel(
    "My Book", "An Author", "EPUB · 1 MB", "One", null, null, PreviewText.Lines("One", text), listOf(text),
)

/**
 * own-book-r1 fix round 3 (M2): the book card measures the whole passage once and cuts it from that, keyed on the text, the style, the font scale and the
 * width. The card is the real [BookCard] in a box of a fixed size, its model and font scale changed while it stands. Every expectation comes from [assertPassageGate].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi")
class BookCardCutComposeTest : ListenComposeBase() {
    @Before
    fun provideAnalytics() { startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) } }

    @After
    fun closeKoin() = stopKoin()

    private var current by mutableStateOf(model(LONG))
    private var fontScale by mutableStateOf(1f)

    private fun show(heightDp: Int = 330, settled: Boolean = true) {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                ParrotTheme(EmberMode.Day) { Box(Modifier.size(360.dp, heightDp.dp)) { BookCard(current, Modifier.fillMaxSize(), fills = true) } }
            }
        }
        if (settled) settle()
    }

    private fun change(what: () -> Unit) { compose.runOnIdle(what); settle() }

    private fun layout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("book-card-excerpt", useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!.invoke(results)
        return results.single()
    }

    private fun assertGate(label: String, passage: String, minLines: Int = 1) {
        val viewport = compose.onNodeWithTag("book-card-viewport", useUnmergedTree = true).fetchSemanticsNode().size.height
        assertPassageGate(label, layout(), viewport, passage, minLines)
    }

    @Test
    fun aLongOpeningIsCutOnAWholeLineAtThisHeight() {
        show()
        assertGate("long", LONG)
    }

    @Test
    fun aLongOpeningReplacedByAShortOneAtTheSameWidthIsShownWholeWithNoEllipsis() {
        show()
        assertGate("long", LONG)
        change { current = model(SHORT) }
        assertGate("short after long", SHORT)
    }

    @Test
    fun aShortOpeningReplacedByALongOneAtTheSameWidthIsCutFromTheLongOne() {
        current = model(SHORT)
        show()
        assertGate("short", SHORT)
        change { current = model(LONG) }
        assertGate("long after short", LONG)
    }

    @Test
    fun oneLongOpeningReplacedByAnotherAtTheSameWidthIsCutFromTheNewOne() {
        show()
        change { current = model(OTHER) }
        assertGate("other after long", OTHER)
        change { current = model(LONG) }
        assertGate("long after other", LONG)
    }

    @Test
    fun aCutThatNowEndsASentenceLosesItsEllipsisAndGetsItBack() {
        show()
        assertGate("long", LONG)
        val first = layout()
        val input = first.layoutInput
        val whole = androidx.compose.ui.text.TextMeasurer(input.fontFamilyResolver, input.density, input.layoutDirection)
            .measure(androidx.compose.ui.text.AnnotatedString(OTHER), input.style, constraints = androidx.compose.ui.unit.Constraints(maxWidth = input.constraints.maxWidth))
        // OTHER with a full stop where its cut falls: the same cut of the same number of lines, now on a sentence end.
        val end = whole.getLineEnd(first.lineCount - 1, visibleEnd = true)
        val endsASentence = OTHER.substring(0, end).trimEnd(',', ';', ':', ' ', '-') + "." + OTHER.substring(end)
        change { current = model(endsASentence) }
        assertGate("sentence end after mid-sentence", endsASentence)
        org.junit.Assert.assertTrue("no ellipsis on a cut that ends a sentence", !layout().isLineEllipsized(layout().lineCount - 1))
        change { current = model(LONG) }
        assertGate("mid-sentence after sentence end", LONG)
        org.junit.Assert.assertTrue("an ellipsis on a cut inside a sentence", layout().isLineEllipsized(layout().lineCount - 1))
    }

    @Test
    fun theFontScaleChangingAtTheSameWidthCutsAgainFromTheNewLines() {
        show()
        assertGate("scale 1", LONG)
        change { fontScale = 1.3f }
        assertGate("scale 1.3", LONG, minLines = 1)
        change { fontScale = 1f }
        assertGate("scale 1 again", LONG)
    }

    @Test
    fun theFirstFrameIsTheFinalCut() {
        compose.mainClock.autoAdvance = false
        show(settled = false)
        val first = compose.onNodeWithTag("book-card-viewport", useUnmergedTree = true).fetchSemanticsNode().size.height
        compose.mainClock.autoAdvance = true
        settle()
        val last = compose.onNodeWithTag("book-card-viewport", useUnmergedTree = true).fetchSemanticsNode().size.height
        org.junit.Assert.assertEquals("the viewport of the first frame is the settled one", last, first)
    }
}
