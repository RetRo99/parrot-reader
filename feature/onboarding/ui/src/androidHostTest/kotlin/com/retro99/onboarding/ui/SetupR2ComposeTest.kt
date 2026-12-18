package com.retro99.onboarding.ui

import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.OwnBook
import com.retro99.onboarding.domain.StarterBooks
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.Variant
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal val OWN_BOOK = OwnBook("book-7", "My Book", "my-book.epub", 831_488)

/**
 * setup-r2: the Welcome sample plays, the book step starts with one free classic, the Ready step starts reading. 390x844, Night.
 * Every step is shown inside the real shell ([OnboardingContent]) so the main button and the header are the ones the person sees.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-port-xxhdpi")
class SetupR2ComposeTest : ListenComposeBase() {
    private var startReading = 0
    private var library = 0

    private fun showStep(step: StepId, file: FileStatus = FileStatus.Idle, setup: (OnboardingController) -> Unit = {}): OnboardingController {
        val c = testController().also { setup(it); it.go(step) }
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                OnboardingContent(
                    c, onMode = c::setMode, onOpenLibrary = { library++ }, onStartReading = { startReading++ },
                    bookStep = { s, k -> BookStepContent(s, k, file = file, onAddFile = {}, onChoose = c::chooseBook) },
                    listenPlayer = { fake },
                )
            }
        }
        return c
    }

    private fun text(t: String) = compose.onNodeWithText(t)
    private fun count(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().size

    // ---- Book step (2 of 5)

    @Test
    fun theBookStepAsksToStartWithAFreeClassicAndHasOnePrimaryAction() {
        showStep(StepId.Book)
        text("Start with a free classic").assertExists()
        assertEquals(1, count("Start with Frankenstein"))
        text("Or bring your own").assertExists()
        text("Add from your phone").assertExists()
        text("Connect a library or server").assertExists()
        listOf("Free classics", "I’ll add one later", "Keep reading Frankenstein?", "Yes, start with this one").forEach { assertEquals(it, 0, count(it)) }
        compose.onAllNodesWithTag("book-tiles").assertCountEquals(0)
    }

    @Test
    fun theBookStepPreviewIsTheRealFirstPageOfFrankensteinFromLetter1() {
        showStep(StepId.Book)
        text("Mary Shelley").assertExists()
        text("Letter 1").assertExists()
        compose.onNode(hasText("You will rejoice to hear", substring = true)).assertExists()
        compose.onNode(hasText("my dear sister of my welfare and increasing confidence", substring = true)).assertExists()
        assertEquals("Chapter 1", 0, count("Chapter 1"))
    }

    @Test
    fun aChosenFileShowsItsCardOneContinueActionAndTheOtherWays() {
        showStep(StepId.Book, file = FileStatus.Added) { it.chooseOwnBook(OWN_BOOK) }
        text("Start with your book").assertExists()
        text("My Book").assertExists()
        assertEquals("the file name is not the title", 0, count("my-book.epub"))
        text("EPUB · 812 KB").assertExists()
        assertEquals(1, count("Continue with this book"))
        text("Use Frankenstein instead").assertExists()
        text("Other ways to start").assertExists()
        text("Choose a different file").assertExists()
        text("Connect a library or server").assertExists()
        assertEquals(0, count("Start with Frankenstein"))
    }

    @Test
    fun useFrankensteinInsteadPutsTheStarterBack() {
        val c = showStep(StepId.Book, file = FileStatus.Added) { it.chooseOwnBook(OWN_BOOK) }
        text("Use Frankenstein instead").performClick()
        compose.waitForIdle()
        assertNull(c.state.value.ownBook)
        assertEquals(Variant.Fr, c.state.value.book)
        text("Start with a free classic").assertExists()
    }

    @Test
    fun aFileThatCannotBeAddedSaysWhatIsNeeded() {
        showStep(StepId.Book, file = FileStatus.Failed)
        text("Choose a nonempty EPUB or PDF file.").assertExists()
        assertEquals(1, count("Start with Frankenstein"))
    }

    // ---- Ready step (5 of 5)

    @Test
    fun readyHasBackNoSkipAndStartReadingWithAnotherWayToTheLibrary() {
        showStep(StepId.Done)
        text("Ready to read").assertExists()
        text("Back").assertExists()
        text("Skip setup").assertDoesNotExist()
        text("Start reading").assertExists()
        text("Go to my library").assertExists()
        listOf("Open my library", "Ready to play").forEach { assertEquals(it, 0, count(it)) }
    }

    @Test
    fun startReadingOpensTheBookAndPlaysNothing() {
        showStep(StepId.Done); settle()
        text("Start reading").performClick()
        compose.waitForIdle()
        assertEquals(1, startReading)
        assertEquals(0, library)
        assertFalse("nothing may play", fake.isPlaying)
    }

    /** QA-BUG-2873: the sample must be silent from the press, while the starter import still runs and the screen is still up. */
    private fun playThenPress(button: String) {
        showStep(StepId.Done); settle()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        assertTrue("the sample plays before the press", fake.isPlaying)
        text(button).performClick()
        compose.waitForIdle()
        assertFalse("$button stops the sample at once", fake.isPlaying)
    }

    @Test
    fun startReadingStopsAPlayingSampleAtOnce() = playThenPress("Start reading")

    @Test
    fun goToMyLibraryStopsAPlayingSampleAtOnce() = playThenPress("Go to my library")

    @Test
    fun backFromReadyStopsAPlayingSampleAtOnce() = playThenPress("Back")

    @Test
    fun goToMyLibraryGoesToTheLibraryAndNotToTheBook() {
        showStep(StepId.Done)
        text("Go to my library").performClick()
        compose.waitForIdle()
        assertEquals(1, library)
        assertEquals(0, startReading)
    }

    @Test
    fun backOnReadyReturnsToTheStepBefore() {
        val c = showStep(StepId.Done)
        text("Back").performClick()
        compose.waitForIdle()
        assertEquals(StepId.Look, c.state.value.stepId)
    }

    @Test
    fun theSummaryHasVoiceTextSizeAndModeOnlyEachWithChange() {
        showStep(StepId.Done) { it.setTextSize(20) }
        listOf("Voice", "Text size", "Mode", "Medium (20)", "Night").forEach { text(it).assertExists() }
        listOf("Book", "Plan").forEach { assertEquals(it, 0, count(it)) }
        assertEquals(3, count("Change"))
    }

    @Test
    fun theDefaultTextSizeIsNamedToo() {
        showStep(StepId.Done)
        text("Small (18)").assertExists()
    }

    @Test
    fun thePreviewNamesTheBookTheVoiceAndTheSpeed() {
        showStep(StepId.Done)
        text("Mary Shelley").assertExists()
        text("Read aloud by Heart at 1x").assertExists()
        text("Letter 1").assertExists()
        assertEquals("Chapter 1", 0, count("Chapter 1"))
    }

    @Test
    fun thePreviewShowsAtLeastFiveLinesOfTheBookAt390x844() {
        showStep(StepId.Done); settle()
        val node = compose.onNodeWithTag("book-card-excerpt")
        node.assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!.invoke(results)
        val r = results.single()
        val viewport = compose.onNodeWithTag("book-card-viewport").fetchSemanticsNode().size.height
        assertPassageGate("Ready at 390x844", r, viewport, StarterBooks.of(Variant.Fr).text.joinToString(" "))
    }

    @Test
    fun theReadySampleIsIdleThenPlaysWithTheSentenceMarkedAndPauses() {
        showStep(StepId.Done); settle()
        compose.onAllNodesWithTag("sample-reading").assertCountEquals(0)
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        assertTrue(fake.isPlaying)
        compose.onNodeWithTag("sample-reading").assertExists()
        compose.onNodeWithTag("listen-play").performClick(); settle()
        assertFalse(fake.isPlaying)
    }

    /** QA-BUG-2876: the own-book card is as tall as its content and the summary follows it: no empty band between them. */
    @Test
    fun theOwnBookCardShrinksToItsContentWithNoGapAboveTheSummary() {
        showStep(StepId.Done) { it.chooseOwnBook(OWN_BOOK) }; settle()
        val card = compose.onNodeWithTag("book-card").fetchSemanticsNode().boundsInRoot
        val summary = compose.onNodeWithTag("done-summary").fetchSemanticsNode().boundsInRoot
        val gapDp = (summary.top - card.bottom) / compose.density.density
        assertTrue("the summary starts ${gapDp}dp under the card", gapDp in 0f..24f)
    }

    @Test
    fun anOwnBookIsTheHeroWithNoListenControlAndStartReadingOpensIt() {
        showStep(StepId.Done) { it.chooseOwnBook(OWN_BOOK) }; settle()
        text("My Book").assertExists()
        compose.onAllNodesWithTag("listen-play").assertCountEquals(0)
        compose.onAllNodesWithTag("book-card-excerpt").assertCountEquals(0)
        assertEquals(0, count("Read aloud by Heart at 1x"))
        text("Start reading").performClick()
        assertEquals(1, startReading)
    }

    // ---- Welcome (1 of 5)

    @Test
    fun theWelcomeSampleHasNoHighlightWhileIdlePlaysOnTapAndPausesOnTheNextTap() {
        showStep(StepId.Welcome); settle()
        compose.onNodeWithTag("sample-idle").assertExists()
        compose.onAllNodesWithTag("sample-reading").assertCountEquals(0)
        compose.onNodeWithTag("listen-play").performClick(); settle()
        assertTrue("the play button must play", fake.isPlaying)
        compose.onNodeWithTag("sample-reading").assertExists()
        compose.onNodeWithTag("listen-play").performClick(); settle()
        assertFalse("a second tap pauses", fake.isPlaying)
    }

    @Test
    fun continueStopsTheWelcomeSample() {
        val c = showStep(StepId.Welcome); settle()
        compose.onNodeWithTag("listen-play").performClick(); settle()
        assertTrue(fake.isPlaying)
        compose.onNodeWithTag("onboarding-main").performClick(); settle()
        assertEquals(StepId.Book, c.state.value.stepId)
        assertFalse(fake.isPlaying)
    }

    // ---- Words

    @Test
    fun noOnboardingStringSaysChapter1AndFrankensteinOpensWithLetter1() {
        val strings = File("../../../translations/src/commonMain/composeResources/values/strings.xml").readText()
        val bad = Regex("""<string name="(onboarding_[a-z0-9_]+)"[^>]*>([^<]*)</string>""").findAll(strings)
            .filter { it.groupValues[2].contains("Chapter 1") }.map { it.groupValues[1] }.toList()
        assertTrue("strings with Chapter 1: $bad", bad.isEmpty())
        assertEquals("Letter 1", StarterBooks.of(Variant.Fr).where)
    }
}
