package com.retro99.onboarding.ui

import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.OwnBook
import com.retro99.onboarding.domain.SetupSource
import com.retro99.onboarding.domain.StarterBooks
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.Variant
import com.retro99.onboarding.domain.VoiceStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val MEDITATIONS = OwnBook("book-1", "The Meditations", "meditations.pdf", 2_202_009)
private val LONG_TITLE = OwnBook("book-2", "The Meditations of Marcus Aurelius Antoninus Translated from the Greek by Meric Casaubon", "meditations-long.pdf", 2_202_009)
private val HOLMES = OwnBook("book-3", "The Adventures of Sherlock Holmes", "holmes.epub", 626_688)
private const val OPENING = "Of my grandfather Verus I have learned to be gentle and meek, and to refrain from all anger and passion. From the fame and memory of him that begot me I have learned both shamefastness and manlike behaviour."
private val PDF_PREVIEW = OwnBookPreview(author = "Marcus Aurelius", text = PreviewText.Lines("The First Book", OPENING))

/**
 * own-book-r1 (QA-BUG-2877): the book card of step 2 and step 5 is one card, for Frankenstein and for a book the person added. 390x844, Day,
 * every step inside the real shell.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-port-xxhdpi")
class OwnBookCardComposeTest : ListenComposeBase() {
    // The cover asks Koin for Analytics when it loads an image.
    @Before
    fun provideAnalytics() { startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) } }

    @After
    fun closeKoin() = stopKoin()

    private fun showStep(
        step: StepId, own: OwnBook? = null, preview: OwnBookPreview? = null, file: FileStatus = if (own != null) FileStatus.Added else FileStatus.Idle,
        pending: OwnBook? = null, voiceStatus: VoiceStatus? = null, fontScale: Float = 1f, connected: List<SetupSource> = emptyList(),
    ): OnboardingController {
        val c = testController().also { if (own != null) it.chooseOwnBook(own); it.go(step) }
        compose.setContent {
            val d = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, fontScale),
            ) {
                ParrotTheme(EmberMode.Day) {
                    OnboardingContent(
                        c, onMode = c::setMode, onOpenLibrary = {}, voiceStatus = voiceStatus, ownPreview = preview,
                        bookStep = { s, k -> BookStepContent(s, k, file = file, onAddFile = {}, onChoose = c::chooseBook, ownPreview = preview, pending = pending, connected = connected) },
                        listenPlayer = { fake },
                    )
                }
            }
        }
        settle()
        return c
    }

    private fun SemanticsNode.texts(): String = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()

    /** The card's own parts, by name, as the person reads them. */
    private fun cardParts(): Map<String, String> = listOf("title", "byline", "details", "section", "excerpt").mapNotNull { part ->
        compose.onAllNodesWithTag("book-card-$part", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.let { part to it.texts() }
    }.toMap()

    private fun layoutOf(tag: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!.invoke(results)
        return results.single()
    }

    private fun count(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().size

    // ---- one card on both steps

    @Test
    fun bothStepsRenderTheSameCardForTheSameOwnBook() {
        val c = showStep(StepId.Book, MEDITATIONS, PDF_PREVIEW)
        val onBook = cardParts()
        c.go(StepId.Done); settle()
        assertEquals(onBook, cardParts())
        assertEquals(setOf("title", "byline", "details", "section", "excerpt"), onBook.keys)
        assertEquals("The Meditations", onBook["title"])
        assertEquals("Marcus Aurelius", onBook["byline"])
        assertEquals("PDF · 2.1 MB", onBook["details"])
        assertEquals("The First Book", onBook["section"])
        assertEquals(OPENING, onBook["excerpt"])
    }

    @Test
    fun bothStepsRenderTheSameCardForFrankenstein() {
        val c = showStep(StepId.Book)
        val onBook = cardParts()
        c.go(StepId.Done); settle()
        assertEquals(onBook, cardParts())
        assertEquals("Frankenstein", onBook["title"])
        assertEquals("Mary Shelley", onBook["byline"])
        assertEquals("Letter 1", onBook["section"])
        assertTrue(onBook["excerpt"]!!.startsWith("You will rejoice to hear"))
    }

    // ---- an own book

    @Test
    fun anOwnPdfShowsItsWholeTitleWrappedAndItsFirstLines() {
        showStep(StepId.Book, LONG_TITLE, PDF_PREVIEW)
        val title = layoutOf("book-card-title")
        assertTrue("wraps over lines: ${title.lineCount}", title.lineCount >= 2)
        assertTrue("no line is cut with an ellipsis", (0 until title.lineCount).none { title.isLineEllipsized(it) })
        assertEquals(LONG_TITLE.title, title.layoutInput.text.text)
        compose.onNodeWithTag("book-card-excerpt", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(0, count("meditations-long.pdf"))
    }

    @Test
    fun anEpubWithACoverShowsItsCoverItsAuthorAndItsFirstLines() {
        val preview = OwnBookPreview("Arthur Conan Doyle", "file:///nonexistent/cover.jpg", PreviewText.Lines("A Scandal in Bohemia", "To Sherlock Holmes she is always the woman."))
        showStep(StepId.Book, HOLMES, preview)
        compose.onNodeWithTag("book-card-cover", useUnmergedTree = true).assertExists()
        assertEquals("Arthur Conan Doyle", cardParts()["byline"])
        assertEquals("EPUB · 612 KB", cardParts()["details"])
        assertEquals("A Scandal in Bohemia", cardParts()["section"])
    }

    @Test
    fun aBookWithNoCoverGetsATileWithTheFirstSignificantWordsLetter() {
        showStep(StepId.Book, MEDITATIONS, PDF_PREVIEW)
        assertEquals("M", compose.onNodeWithTag("book-card-initial", useUnmergedTree = true).fetchSemanticsNode().texts())
    }

    @Test
    fun aScannedPdfSaysTheTextPreviewIsUnavailable() {
        showStep(StepId.Book, MEDITATIONS, OwnBookPreview(text = PreviewText.Unavailable))
        compose.onNodeWithText("Text preview unavailable").assertExists()
        compose.onAllNodesWithTag("book-card-excerpt", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithTag("book-card-initial", useUnmergedTree = true).assertExists()
        assertEquals(1, count("Continue with this book"))
    }

    @Test
    fun whileTheTextIsBeingReadTheCardSaysItIsPreparing() {
        showStep(StepId.Book, MEDITATIONS, OwnBookPreview(text = PreviewText.Preparing))
        compose.onNodeWithText("Preparing the text preview").assertExists()
        compose.onAllNodesWithTag("book-card-excerpt", useUnmergedTree = true).assertCountEquals(0)
        assertEquals("The Meditations", cardParts()["title"])
    }

    @Test
    fun whileTheFileIsImportingTheCardShowsItsTitleAndPreparing() {
        showStep(StepId.Book, file = FileStatus.Importing, pending = OwnBook(null, "The Meditations", "meditations.pdf", null), preview = OwnBookPreview(text = PreviewText.Preparing))
        assertEquals("The Meditations", cardParts()["title"])
        compose.onNodeWithText("Preparing the text preview").assertExists()
    }

    private fun assertNoPageLabelOnBothSteps(preview: OwnBookPreview) {
        val c = showStep(StepId.Book, MEDITATIONS, preview)
        listOf(StepId.Book, StepId.Done).forEach { step ->
            c.go(step); settle()
            fun walk(n: SemanticsNode): List<String> = listOf(n.texts()) + n.children.flatMap(::walk)
            val shown = walk(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode())
            assertFalse("page label on $step: $shown", shown.any { Regex("(?i)\\bpage\\s*\\d+").containsMatchIn(it) })
        }
    }

    @Test
    fun noLabelOnThePdfCardNamesAPageNumber() = assertNoPageLabelOnBothSteps(PDF_PREVIEW)

    @Test
    fun noLabelOnACardWithNoSectionNamesAPageNumber() = assertNoPageLabelOnBothSteps(OwnBookPreview(text = PreviewText.Lines(null, OPENING)))

    // ---- step 5

    @Test
    fun stepFiveOwnBookHasNoListenAndHasTheVoiceRowWithItsDownloadStatus() {
        showStep(StepId.Done, MEDITATIONS, PDF_PREVIEW, voiceStatus = VoiceStatus.Idle(null))
        compose.onAllNodesWithTag("listen-play").assertCountEquals(0)
        assertEquals(0, count("Read aloud by Heart at 1x"))
        compose.onNodeWithText("Voice").assertExists()
        compose.onNodeWithTag("voice-status").assertExists()
        compose.onNodeWithText("Small (18)").assertExists()
        compose.onNodeWithText("Mode").assertExists()
    }

    @Test
    fun stepFiveFrankensteinKeepsItsListenControlAndNamesTheVoice() {
        showStep(StepId.Done)
        compose.onNodeWithTag("listen-play").assertExists()
        compose.onNodeWithText("Read aloud by Heart at 1x").assertExists()
    }

    // ---- step 2 around the card

    @Test
    fun otherWaysToStartAreOneGroupWithTheThreeRowsInIt() {
        showStep(StepId.Book, MEDITATIONS, PDF_PREVIEW)
        compose.onNodeWithText("Other ways to start").assertExists()
        listOf("Use Frankenstein instead", "Choose a different file", "Connect a library or server").forEach { row ->
            compose.onNode(hasText(row) and hasAnyAncestor(hasTestTag("book-add-rows")), useUnmergedTree = true).assertExists()
        }
    }

    @Test
    fun theFrankensteinStepKeepsOrBringYourOwnAndNoUseFrankensteinRow() {
        showStep(StepId.Book)
        compose.onNodeWithText("Or bring your own").assertExists()
        assertEquals(0, count("Use Frankenstein instead"))
    }

    @Test
    fun aLargeTextPhoneScrollsTheStepAndKeepsContinuePinned() {
        showStep(StepId.Book, LONG_TITLE, PDF_PREVIEW, fontScale = 1.3f)
        compose.onNodeWithTag("onboarding-main").assertIsDisplayed()
        val main = compose.onNodeWithTag("onboarding-main").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("book-add-rows").performScrollTo().assertIsDisplayed()
        assertEquals("Continue stays where it was", main, compose.onNodeWithTag("onboarding-main").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag("book-card-title", useUnmergedTree = true).performScrollTo()
    }

    // ---- a card that ends on a whole line (the owner's Xiaomi: connected rows cut the passage mid-line)

    private fun assertFrankensteinPassageEndsOnAWholeLine(rows: Int) {
        showStep(StepId.Book, connected = SetupSource.forSetup.take(rows))
        val lineHeight = layoutOf("book-card-excerpt").let { it.getLineBottom(0) - it.getLineTop(0) }
        val viewport = compose.onNodeWithTag("book-card-viewport", useUnmergedTree = true).fetchSemanticsNode().size.height
        val lines = viewport / lineHeight
        assertTrue("$rows connected rows: the viewport shows ${viewport / lineHeight} lines of $lineHeight px (viewport $viewport px)", lines >= 1f && kotlin.math.abs(lines - Math.round(lines)) < 0.01f)
    }

    @Test
    fun withOneConnectedRowTheClassicPassageEndsOnAWholeLineAt390x844() = assertFrankensteinPassageEndsOnAWholeLine(1)

    @Test
    fun withTwoConnectedRowsTheClassicPassageEndsOnAWholeLineAt390x844() = assertFrankensteinPassageEndsOnAWholeLine(2)

    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi")
    @Test
    fun withOneConnectedRowTheClassicPassageEndsOnAWholeLineAt360x640() = assertFrankensteinPassageEndsOnAWholeLine(1)

    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi")
    @Test
    fun withTwoConnectedRowsTheClassicPassageEndsOnAWholeLineAt360x640() = assertFrankensteinPassageEndsOnAWholeLine(2)

    // ---- fix round 1 (K7): the card takes the free height; no empty gap above the footer; room under the last line

    private val LONG_OPENING = (
        "Of my grandfather Verus I have learned to be gentle and meek, and to refrain from all anger and passion. " +
            "From the fame and memory of him that begot me I have learned both shamefastness and manlike behaviour. " +
            "Of my mother I have learned to be religious, and bountiful, and to forbear not only to do, but to intend a wrong. " +
            "Of my great-grandfather, both to frequent public schools and auditories, and to get me good teachers at home. " +
            "Of him that brought me up, not to be fond of either of the green or the blue at the circus games. " +
            "Of Diognetus, not to busy myself about vain things, and not to give credit to what is commonly said by miracle-workers."
        ).also { check(it.length in 600..900) }

    private fun assertCardTakesTheFreeHeight(step: StepId, opening: String = LONG_OPENING) {
        showStep(step, MEDITATIONS, OwnBookPreview(author = "Marcus Aurelius", text = PreviewText.Lines("The First Book", opening)), voiceStatus = VoiceStatus.Idle(null))
        val d = compose.density.density
        // Placed bounds, not clipped ones: a node scrolled out of the step still has its place.
        fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { androidx.compose.ui.geometry.Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }
        val controls = bounds(if (step == StepId.Book) "book-add-rows" else "done-summary")
        val gapAboveFooter = (bounds("onboarding-main").top - controls.bottom) / d
        val card = bounds("book-card")
        val viewport = bounds("book-card-viewport")
        val under = (card.bottom - viewport.bottom) / d
        val lineHeight = layoutOf("book-card-excerpt").let { it.getLineBottom(0) - it.getLineTop(0) }
        val lines = viewport.height / lineHeight
        assertTrue("$step: the card ends ${controls.bottom / d} dp down and the main button starts ${bounds("onboarding-main").top / d} dp: a gap of $gapAboveFooter dp (32 allowed)", gapAboveFooter <= 32f)
        assertTrue("$step: $under dp under the last line, 12 needed", under >= 12f - 0.01f)
        assertTrue("$step: the viewport shows ${lines} lines, not a whole number", kotlin.math.abs(lines - Math.round(lines)) < 0.01f)
    }

    @Test fun ownBookStep2TakesTheFreeHeightAt390x844() = assertCardTakesTheFreeHeight(StepId.Book)
    @Test fun ownBookStep5TakesTheFreeHeightAt390x844() = assertCardTakesTheFreeHeight(StepId.Done)

    @Config(qualifiers = "w412dp-h915dp-port-xxhdpi") @Test fun ownBookStep2TakesTheFreeHeightAt412x915() = assertCardTakesTheFreeHeight(StepId.Book)
    @Config(qualifiers = "w412dp-h915dp-port-xxhdpi") @Test fun ownBookStep5TakesTheFreeHeightAt412x915() = assertCardTakesTheFreeHeight(StepId.Done)

    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun ownBookStep2TakesTheFreeHeightAt360x640() = assertCardTakesTheFreeHeight(StepId.Book)
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun ownBookStep5TakesTheFreeHeightAt360x640() = assertCardTakesTheFreeHeight(StepId.Done)

    // The opening as the reader gave it before this round (about 280 characters): the card still takes the free height, so no gap shows above the footer.
    private val SHORT_OPENING = LONG_OPENING.take(270).substringBeforeLast(' ') + "."

    @Test fun ownBookStep2WithAShortOpeningHasNoGapAt390x844() = assertCardTakesTheFreeHeight(StepId.Book, SHORT_OPENING)
    @Test fun ownBookStep5WithAShortOpeningHasNoGapAt390x844() = assertCardTakesTheFreeHeight(StepId.Done, SHORT_OPENING)
    @Config(qualifiers = "w412dp-h915dp-port-xxhdpi") @Test fun ownBookStep2WithAShortOpeningHasNoGapAt412x915() = assertCardTakesTheFreeHeight(StepId.Book, SHORT_OPENING)
    @Config(qualifiers = "w412dp-h915dp-port-xxhdpi") @Test fun ownBookStep5WithAShortOpeningHasNoGapAt412x915() = assertCardTakesTheFreeHeight(StepId.Done, SHORT_OPENING)
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun ownBookStep2WithAShortOpeningHasNoGapAt360x640() = assertCardTakesTheFreeHeight(StepId.Book, SHORT_OPENING)
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun ownBookStep5WithAShortOpeningHasNoGapAt360x640() = assertCardTakesTheFreeHeight(StepId.Done, SHORT_OPENING)

    // ---- fix round 2 (L4): a card too short for the whole opening ends its last whole line with an ellipsis

    private fun assertCutOpeningEndsWithAnEllipsis(step: StepId) {
        showStep(step, MEDITATIONS, OwnBookPreview(author = "Marcus Aurelius", text = PreviewText.Lines("The First Book", LONG_OPENING)), voiceStatus = VoiceStatus.Idle(null))
        val layout = layoutOf("book-card-excerpt")
        val viewport = compose.onNodeWithTag("book-card-viewport", useUnmergedTree = true).fetchSemanticsNode().size.height
        assertTrue("$step: the card shows ${layout.lineCount} lines and the last is not ended with an ellipsis", layout.isLineEllipsized(layout.lineCount - 1))
        assertEquals("$step: the viewport ends on the last shown line", kotlin.math.ceil(layout.getLineBottom(layout.lineCount - 1)).toInt(), viewport)
    }

    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun aCutOpeningEndsItsLastLineWithAnEllipsisOnStep2At360x640() = assertCutOpeningEndsWithAnEllipsis(StepId.Book)
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun aCutOpeningEndsItsLastLineWithAnEllipsisOnStep5At360x640() = assertCutOpeningEndsWithAnEllipsis(StepId.Done)

    @Test
    fun anOpeningThatFitsWholeHasNoEllipsis() {
        showStep(StepId.Book, MEDITATIONS, OwnBookPreview(author = "Marcus Aurelius", text = PreviewText.Lines("The First Book", SHORT_OPENING)), voiceStatus = VoiceStatus.Idle(null))
        val layout = layoutOf("book-card-excerpt")
        assertTrue((0 until layout.lineCount).none { layout.isLineEllipsized(it) })
        assertEquals(SHORT_OPENING, layout.layoutInput.text.text)
    }

    // ---- fix round 3 (M1): the Frankenstein card ends on a whole line, measured against the whole passage (PassageGate.kt)

    private val FRANKENSTEIN = StarterBooks.of(Variant.Fr).text.joinToString(" ")

    // 5 lines on a tall phone (the old minimum); a 360x640 phone keeps the 3 whole lines its step guarantees (passageCardMin), the step scrolls for more (QA-BUG-2920).
    private fun assertFrankensteinGate(step: StepId, rows: Int = 0, minLines: Int = 5, fontScale: Float = 1f) {
        showStep(step, connected = SetupSource.forSetup.take(rows), fontScale = fontScale)
        val viewport = compose.onNodeWithTag("book-card-viewport", useUnmergedTree = true).fetchSemanticsNode().size.height
        assertPassageGate("$step with $rows connected rows", layoutOf("book-card-excerpt"), viewport, FRANKENSTEIN, minLines)
    }

    @Test fun frankensteinStep2With0RowsGateAt390x844() = assertFrankensteinGate(StepId.Book, 0)
    @Test fun frankensteinStep2With1RowGateAt390x844() = assertFrankensteinGate(StepId.Book, 1)
    @Test fun frankensteinStep2With2RowsGateAt390x844() = assertFrankensteinGate(StepId.Book, 2)
    @Test fun frankensteinStep5GateAt390x844() = assertFrankensteinGate(StepId.Done)

    @Config(qualifiers = "w412dp-h915dp-port-xxhdpi") @Test fun frankensteinStep2With0RowsGateAt412x915() = assertFrankensteinGate(StepId.Book, 0)
    @Config(qualifiers = "w412dp-h915dp-port-xxhdpi") @Test fun frankensteinStep2With1RowGateAt412x915() = assertFrankensteinGate(StepId.Book, 1)
    @Config(qualifiers = "w412dp-h915dp-port-xxhdpi") @Test fun frankensteinStep2With2RowsGateAt412x915() = assertFrankensteinGate(StepId.Book, 2)
    @Config(qualifiers = "w412dp-h915dp-port-xxhdpi") @Test fun frankensteinStep5GateAt412x915() = assertFrankensteinGate(StepId.Done)

    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun frankensteinStep2With0RowsGateAt360x640() = assertFrankensteinGate(StepId.Book, 0, minLines = 3)
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun frankensteinStep2With1RowGateAt360x640() = assertFrankensteinGate(StepId.Book, 1, minLines = 3)
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun frankensteinStep2With2RowsGateAt360x640() = assertFrankensteinGate(StepId.Book, 2, minLines = 3)
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun frankensteinStep5GateAt360x640() = assertFrankensteinGate(StepId.Done, minLines = 3)

    // ---- QA-BUG-2920: on a 360x640 phone the card keeps at least three whole lines of the page; the step scrolls (its button stays) for the rest

    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun frankensteinStep2KeepsThreeLinesAt360x640Font13() = assertFrankensteinGate(StepId.Book, 2, minLines = 3, fontScale = 1.3f)
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun frankensteinStep5KeepsThreeLinesAt360x640Font13() = assertFrankensteinGate(StepId.Done, minLines = 3, fontScale = 1.3f)

    private fun assertOwnBookKeepsThreeLines(step: StepId, fontScale: Float) {
        showStep(step, MEDITATIONS, OwnBookPreview(author = "Marcus Aurelius", text = PreviewText.Lines("The First Book", LONG_OPENING)), voiceStatus = VoiceStatus.Idle(null), fontScale = fontScale)
        val viewport = compose.onNodeWithTag("book-card-viewport", useUnmergedTree = true).fetchSemanticsNode().size.height
        assertPassageGate("$step own book at font $fontScale", layoutOf("book-card-excerpt"), viewport, LONG_OPENING, minLines = 3)
    }

    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun ownBookStep2KeepsThreeLinesAt360x640() = assertOwnBookKeepsThreeLines(StepId.Book, 1f)
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun ownBookStep5KeepsThreeLinesAt360x640() = assertOwnBookKeepsThreeLines(StepId.Done, 1f)
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun ownBookStep2KeepsThreeLinesAt360x640Font13() = assertOwnBookKeepsThreeLines(StepId.Book, 1.3f)
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun ownBookStep5KeepsThreeLinesAt360x640Font13() = assertOwnBookKeepsThreeLines(StepId.Done, 1.3f)

    /** Every row under the card is reachable by scrolling the step, and the main button has not moved. */
    private fun assertRowsReachable(step: StepId, fontScale: Float, rows: List<String>) {
        showStep(step, MEDITATIONS, PDF_PREVIEW, voiceStatus = VoiceStatus.Idle(null), fontScale = fontScale, connected = SetupSource.forSetup.take(2))
        val main = compose.onNodeWithTag("onboarding-main").fetchSemanticsNode().boundsInRoot
        rows.forEach { row -> compose.onAllNodes(hasText(row), useUnmergedTree = true).onFirst().performScrollTo().assertIsDisplayed() }
        assertEquals("the main button stays where it was", main, compose.onNodeWithTag("onboarding-main").fetchSemanticsNode().boundsInRoot)
    }

    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun everyRowOfStep2IsReachableAt360x640() = assertRowsReachable(StepId.Book, 1f, listOf("Use Frankenstein instead", "Choose a different file", "Connect a library or server"))
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun everyRowOfStep2IsReachableAt360x640Font13() = assertRowsReachable(StepId.Book, 1.3f, listOf("Use Frankenstein instead", "Choose a different file", "Connect a library or server"))
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun everyRowOfStep5IsReachableAt360x640() = assertRowsReachable(StepId.Done, 1f, listOf("Voice", "Mode"))
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun everyRowOfStep5IsReachableAt360x640Font13() = assertRowsReachable(StepId.Done, 1.3f, listOf("Voice", "Mode"))

    // ---- QA-BUG-2902: the Welcome sample page fills its card on a tall phone (no empty gap under the passage)

    private fun assertWelcomePassageFillsItsCard() {
        showStep(StepId.Welcome)
        val d = compose.density.density
        fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { androidx.compose.ui.geometry.Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }
        val gap = (bounds("sample-viewport").bottom - bounds("sample-passage").bottom) / d
        assertTrue("the passage ends $gap dp above the bottom of its card (32 allowed)", gap <= 32f)
    }

    @Test fun theWelcomePassageFillsItsCardAt390x844() = assertWelcomePassageFillsItsCard()
    @Config(qualifiers = "w412dp-h915dp-port-xxhdpi") @Test fun theWelcomePassageFillsItsCardAt412x915() = assertWelcomePassageFillsItsCard()
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi") @Test fun theWelcomePassageFillsItsCardAt360x640() = assertWelcomePassageFillsItsCard()

    /** Listen starts the highlight: the passage is then whole (it scrolls to the sentence): no ellipsis, every line, the whole text. */
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi")
    @Test
    fun startingListenOnFrankensteinShowsTheWholePassageWithNoEllipsis() {
        showStep(StepId.Done)
        val idle = layoutOf("book-card-excerpt")
        assertTrue("the idle card is cut at 360x640 (else this test shows nothing)", idle.isLineEllipsized(idle.lineCount - 1))
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        compose.onNodeWithTag("sample-reading").assertExists()
        val shown = layoutOf("book-card-excerpt")
        assertEquals(FRANKENSTEIN, shown.layoutInput.text.text)
        assertTrue("no line is ellipsized", (0 until shown.lineCount).none { shown.isLineEllipsized(it) })
        assertFalse("the whole passage is laid out", shown.didOverflowHeight)
        val full = androidx.compose.ui.text.TextMeasurer(shown.layoutInput.fontFamilyResolver, shown.layoutInput.density, shown.layoutInput.layoutDirection)
            .measure(androidx.compose.ui.text.AnnotatedString(FRANKENSTEIN), shown.layoutInput.style, constraints = androidx.compose.ui.unit.Constraints(maxWidth = shown.layoutInput.constraints.maxWidth))
        assertEquals("every line of the passage", full.lineCount, shown.lineCount)
    }
}
