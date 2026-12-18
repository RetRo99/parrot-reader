package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.SetupSource
import com.retro99.onboarding.domain.StepId
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import com.retro99.base.ui.testing.assertRowsActionable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** R7: "Your first book" connects no server; one quiet link lists every source equally. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-port-xxhdpi")
class R7BookStepComposeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val sources = listOf("Storyteller", "Audiobookshelf", "OPDS catalogues", "Dropbox")

    private val picked = mutableListOf<SetupSource>()

    private fun show() {
        val c = testController().also { it.go(StepId.Book) }
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                    BookStepContent(c.state.value, LayoutKind.Phone, file = FileStatus.Idle, onAddFile = {}, onChoose = c::chooseBook, onSource = { picked += it })
                }
            }
        }
    }

    @Test
    fun theAddAndConnectCardSpansTheSameWidthAsTheBookPageAbove() {
        show()
        val card = compose.onNodeWithTag("book-add-rows").fetchSemanticsNode().boundsInRoot
        val tiles = compose.onNodeWithTag("book-card").fetchSemanticsNode().boundsInRoot
        assertEquals("left edge", tiles.left, card.left, 1f)
        assertEquals("right edge", tiles.right, card.right, 1f)
    }

    @Test
    fun theBookStepOffersFrankensteinAsTheOneClassicAndNoMobyDickOrJaneEyre() {
        show()
        assertTrue(compose.onAllNodesWithText("Frankenstein", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals(0, compose.onAllNodesWithText("Pride and Prejudice", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Moby-Dick", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Jane Eyre", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun addAndConnectAreOneCardOfActionableRows() {
        show()
        compose.assertRowsActionable("book-add-rows")
        compose.onNodeWithText("Add from your phone").assertExists()
        compose.onNodeWithText("Connect a library or server").assertExists()
    }

    @Test
    fun theBookStepHasNoTextFieldAndNoStorytellerAddress() {
        show()
        assertEquals(0, compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetText)).fetchSemanticsNodes().size)
        compose.onNodeWithText("Storyteller server address").assertDoesNotExist()
    }

    @Test
    fun theConnectLinkOpensASheetWithEverySourceAndNoFootnote() {
        show()
        sources.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithTag("book-connect").performScrollTo().performClick()
        compose.waitForIdle()
        sources.forEach { compose.onNodeWithText(it).assertExists() }
        listOf("Parrot Cloud", "KOReader sync").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText("After setup", substring = true).assertDoesNotExist()
    }

    @Test
    fun everySourceRowIsAButtonWithItsSubtitleAndOpensThatSource() {
        show()
        SetupSource.forSetup.forEach { source ->
            compose.onNodeWithTag("book-connect").performScrollTo().performClick()
            compose.waitForIdle()
            val row = compose.onNodeWithTag("source-${source.id}")
            row.assertHasClickAction()
            assertEquals(Role.Button, row.fetchSemanticsNode().config[SemanticsProperties.Role])
            row.performClick()
        }
        assertEquals(SetupSource.forSetup, picked)
        compose.onNodeWithTag("book-connect").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Signs in with Dropbox.").assertExists()
        compose.onNodeWithText("Read and listen with synced audio from your Storyteller server").assertExists()
        compose.onNodeWithText("Audiobooks from your Audiobookshelf server").assertExists()
    }
}
