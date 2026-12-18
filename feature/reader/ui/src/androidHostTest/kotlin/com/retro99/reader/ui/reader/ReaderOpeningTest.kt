package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** QA-BUG-2326: while a book opens, the screen says which one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderOpeningTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun hideActionBar() {
        rule.runOnUiThread { rule.activity.actionBar?.hide() }
    }

    @Test
    fun theOpeningScreenNamesTheBookAndItsAuthor() {
        var closed = false
        rule.setContent { ParrotTheme(EmberMode.Day) { ReaderOpening("Pride and Prejudice", "Jane Austen", onBack = { closed = true }) } }
        rule.onNodeWithText("Pride and Prejudice").assertIsDisplayed()
        rule.onNodeWithText("Jane Austen").assertIsDisplayed()
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertDoesNotExist()
        rule.onNodeWithText("Back").assertIsDisplayed().performClick()
        rule.runOnIdle { assertTrue(closed) }
    }

    @Test
    fun anEinkWaitWithNoTitleStillShowsStatus() {
        rule.mainClock.autoAdvance = false
        val title = mutableStateOf("")
        rule.setContent { ParrotTheme(EmberMode.Eink) { ReaderOpening(title.value, "Jane Austen", onBack = {}) } }
        rule.onNodeWithText("Jane Austen").assertDoesNotExist()
        rule.onNodeWithText("Still opening…").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(1_100)
        rule.onNodeWithText("Still opening…").assertIsDisplayed()
        rule.onNodeWithText("Back").assertIsDisplayed()
        rule.runOnIdle { title.value = "Pride and Prejudice" }
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("Pride and Prejudice").assertIsDisplayed()
        rule.onNodeWithText("Still opening…").assertIsDisplayed()
        captureScreenRoboImage("src/androidHostTest/screenshots/ReaderOpeningWaiting_phone_eink.png")
    }

    @Test
    fun aLongerWaitAddsStatusBelowTheTitle() {
        rule.mainClock.autoAdvance = false
        rule.setContent { ParrotTheme(EmberMode.Night) { ReaderOpening("Pride and Prejudice", "Jane Austen", onBack = {}) } }
        val title = rule.onNodeWithText("Pride and Prejudice").assertIsDisplayed()
        val back = rule.onNodeWithText("Back").assertIsDisplayed()
        val titleBounds = title.fetchSemanticsNode().boundsInRoot
        val backBounds = back.fetchSemanticsNode().boundsInRoot
        rule.mainClock.advanceTimeBy(900)
        rule.onNodeWithText("Still opening…").assertDoesNotExist()
        captureScreenRoboImage("src/androidHostTest/screenshots/ReaderOpening_phone_night.png")

        rule.mainClock.advanceTimeBy(200)
        val status = rule.onNodeWithText("Still opening…").assertIsDisplayed()
        assertEquals(titleBounds, title.fetchSemanticsNode().boundsInRoot)
        assertEquals(backBounds, back.fetchSemanticsNode().boundsInRoot)
        assertTrue(status.fetchSemanticsNode().boundsInRoot.top > titleBounds.bottom)
        captureScreenRoboImage("src/androidHostTest/screenshots/ReaderOpeningWaiting_phone_night.png")
    }
}
