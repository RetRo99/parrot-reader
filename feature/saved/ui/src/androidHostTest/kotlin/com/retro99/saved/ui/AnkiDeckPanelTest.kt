package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.anki.AnkiDeckCheck
import com.retro99.saved.domain.anki.AnkiDeckFailure
import com.retro99.saved.domain.anki.AnkiDeckMaker
import com.retro99.saved.domain.anki.AnkiDeckProgress
import com.retro99.saved.domain.anki.AnkiVoiceProblem
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.onSubscription
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The states of the "Anki deck with audio" panel: what a person sees and what each button does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AnkiDeckPanelTest {

    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val shared = mutableListOf<String>()
    private val saved = mutableListOf<String>()
    private val sharer = object : FileSharer {
        override fun shareFile(filePath: String, mimeType: String, title: String?) { shared += "$filePath|$mimeType|$title" }
        override fun saveFileAs(fileName: String, filePath: String, mimeType: String, title: String?, onFinished: (Boolean) -> Unit) { saved += "$fileName|$filePath|$mimeType" }
        override fun shareText(text: String, title: String?) = Unit
        override fun shareTextAsFile(fileName: String, text: String, mimeType: String, title: String?) = Unit
        override suspend fun saveImage(fileName: String, png: ByteArray) = Unit
        override fun shareImage(fileName: String, png: ByteArray, text: String, title: String?) = Unit
    }

    @Before
    fun openKoin() {
        startKoin { modules(module { single<FileSharer> { sharer } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private class FakeMaker(var check: AnkiDeckCheck) : AnkiDeckMaker {
        val progress = MutableSharedFlow<AnkiDeckProgress>(extraBufferCapacity = 64)
        var makes = 0
        var subscribers = 0
        override suspend fun check(books: List<SavedItemsExport.BookNotes>) = check
        override fun make(books: List<SavedItemsExport.BookNotes>, fileName: String): Flow<AnkiDeckProgress> {
            makes++
            return progress.onSubscription { subscribers++ }
        }
    }

    private val books = listOf(SavedItemsExport.BookNotes("Book", null, emptyList()))

    private fun show(maker: AnkiDeckMaker, onWordsOnly: () -> Unit = {}, content: @Composable () -> Unit = {}) {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                AnkiDeckPanel(maker, books, "Book words.apkg", "Book", onWordsOnly)
                content()
            }
        }
        rule.waitForIdle()
    }

    private val ready = AnkiDeckCheck.Ready("Heart", words = 3, sentences = 2)

    @Test
    fun `a ready deck says its words and sentences and the voice and offers Save and Share`() {
        show(FakeMaker(ready))

        rule.onNodeWithText("3 words · 2 with a sentence").assertIsDisplayed()
        rule.onNodeWithText("Voice: Heart").assertIsDisplayed()
        rule.onNodeWithText("Save to file").assertIsDisplayed()
        rule.onNodeWithText("Share").assertIsDisplayed()
    }

    @Test
    fun `Save and Share sit side by side at equal width 12 dp apart at a normal size`() {
        show(FakeMaker(ready))

        val save = rule.onNodeWithText("Save to file").fetchSemanticsNode().boundsInRoot
        val share = rule.onNodeWithText("Share").fetchSemanticsNode().boundsInRoot
        val gap = with(rule.density) { 12.dp.toPx() }
        kotlin.test.assertEquals(save.top, share.top, 1f)
        kotlin.test.assertEquals(save.width, share.width, 1f)
        kotlin.test.assertEquals(save.right + gap, share.left, 1f)
    }

    @Test
    fun `one word reads in the singular`() {
        show(FakeMaker(AnkiDeckCheck.Ready("Heart", words = 1, sentences = 1)))
        rule.onNodeWithText("1 word · 1 with a sentence").assertIsDisplayed()
    }

    @Test
    fun `nothing saved says how to save a word and offers no button`() {
        show(FakeMaker(AnkiDeckCheck.NoWords))

        rule.onNodeWithText("No saved words here yet. Select a word in a book, save it, then export.").assertIsDisplayed()
        rule.onAllNodes(hasText("Save to file")).assertCountEquals(0)
    }

    @Test
    fun `a voice that is not downloaded is named and Words only is offered`() {
        var wordsOnly = 0
        show(FakeMaker(AnkiDeckCheck.VoiceNotReady("Bella", AnkiVoiceProblem.NotDownloaded)), onWordsOnly = { wordsOnly++ })

        rule.onNodeWithText("Bella isn’t downloaded. Download it in a book’s Voices, or choose another voice there.").assertIsDisplayed()
        rule.onAllNodes(hasText("Save to file")).assertCountEquals(0)
        rule.onNodeWithText("Words only").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, wordsOnly)
    }

    @Test
    fun `terms and a missing voice each have their own plain message`() {
        show(FakeMaker(AnkiDeckCheck.VoiceNotReady("F1 (female)", AnkiVoiceProblem.TermsNotAccepted)))
        rule.onNodeWithText("F1 (female) needs its terms accepted first. Open a book’s Voices to accept them.").assertIsDisplayed()
    }

    @Test
    fun `no voice at all says so`() {
        show(FakeMaker(AnkiDeckCheck.VoiceNotReady(null, AnkiVoiceProblem.Unavailable)))
        rule.onNodeWithText("No voice on this phone can speak right now. Choose one in a book’s Voices.").assertIsDisplayed()
    }

    @Test
    fun `sharing makes the deck with progress and then hands the file to the share sheet`() {
        val maker = FakeMaker(ready)
        show(maker)

        rule.onNodeWithText("Share").performClick()
        rule.waitForIdle()
        maker.progress.tryEmit(AnkiDeckProgress.Working(1, 2))
        rule.waitForIdle()
        rule.onNodeWithText("Making audio · 1 of 2").assertIsDisplayed()
        maker.progress.tryEmit(AnkiDeckProgress.Done("/files/exports/Book words.apkg", "Book words.apkg", 3, 2, 0, 1, 4_000))
        rule.waitForIdle()

        assertEquals(listOf("/files/exports/Book words.apkg|application/apkg|Book"), shared)
        rule.onNodeWithText("Deck ready · 3 cards").assertIsDisplayed()
        rule.onNodeWithText("1 word was saved without a sentence.").assertIsDisplayed()
        rule.onNodeWithText("Open the file in AnkiDroid, or import it in Anki on a computer.").assertIsDisplayed()
    }

    @Test
    fun `saving to a file hands the file to the save dialog under the deck name`() {
        val maker = FakeMaker(ready)
        show(maker)

        rule.onNodeWithText("Save to file").performClick()
        rule.waitForIdle()
        maker.progress.tryEmit(AnkiDeckProgress.Done("/files/exports/Book words.apkg", "Book words.apkg", 3, 3, 0, 0, 4_000))
        rule.waitForIdle()

        assertEquals(listOf("Book words.apkg|/files/exports/Book words.apkg|application/apkg"), saved)
        assertEquals(emptyList(), shared)
    }

    @Test
    fun `sentences that could not be voiced are counted in the result`() {
        val maker = FakeMaker(ready)
        show(maker)
        rule.onNodeWithText("Share").performClick()
        rule.waitForIdle()

        maker.progress.tryEmit(AnkiDeckProgress.Done("/p.apkg", "p.apkg", 3, 1, 2, 0, 10))
        rule.waitForIdle()

        rule.onNodeWithText("2 sentences couldn’t be spoken, so their cards have no audio.").assertIsDisplayed()
    }

    @Test
    fun `Cancel stops the run and returns to Save and Share`() {
        val maker = FakeMaker(ready)
        show(maker)
        rule.onNodeWithText("Share").performClick()
        rule.waitForIdle()
        maker.progress.tryEmit(AnkiDeckProgress.Working(0, 2))
        rule.waitForIdle()
        assertEquals(1, maker.progress.subscriptionCount.value)

        rule.onNodeWithContentDescription("Cancel making the deck").assertHeightIsAtLeast(48.dp).performClick()
        rule.waitForIdle()

        assertEquals(0, maker.progress.subscriptionCount.value, "the maker's flow is no longer collected")
        rule.onNodeWithText("Share").assertIsDisplayed()
        assertEquals(emptyList(), shared)
    }

    @Test
    fun `a failure says why in plain words and Retry makes the deck again`() {
        val maker = FakeMaker(ready)
        show(maker)
        rule.onNodeWithText("Share").performClick()
        rule.waitForIdle()
        maker.progress.tryEmit(AnkiDeckProgress.Failed(AnkiDeckFailure.Storage))
        rule.waitForIdle()

        rule.onNodeWithText("There isn’t enough free space to make the deck. Free some space and try again.").assertIsDisplayed()
        rule.onNodeWithText("Retry").performClick()
        rule.waitForIdle()

        assertEquals(2, maker.makes)
    }

    @Test
    fun `the voice failing says to check the voice`() {
        val maker = FakeMaker(ready)
        show(maker)
        rule.onNodeWithText("Save to file").performClick()
        rule.waitForIdle()
        maker.progress.tryEmit(AnkiDeckProgress.Failed(AnkiDeckFailure.VoiceNotReady))
        rule.waitForIdle()

        rule.onNodeWithText("The voice stopped working, so no deck was made. Check it in a book’s Voices and try again.").assertIsDisplayed()
    }
}
