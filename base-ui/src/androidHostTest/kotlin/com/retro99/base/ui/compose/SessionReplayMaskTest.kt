package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.platform.testTag
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.base.ui.testing.isHiddenFromSessionReplay
import com.retro99.base.ui.testing.textShownInSessionReplay
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.ui.text.AnnotatedString
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.replay.LocalReplayHidesWindows
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SessionReplayMaskTest {
    val rule = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(object : TestWatcher() {
        override fun starting(description: Description) {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }).around(rule)

    @Test
    fun aMaskedComponentIsHiddenAndItsNeighbourIsNot() {
        rule.setContent {
            Box {
                Box(Modifier.testTag("text").noSessionReplay())
                Box(Modifier.testTag("chrome"))
            }
        }
        assertEquals(true, rule.onNodeWithTag("text").fetchSemanticsNode().isHiddenFromSessionReplay())
        assertEquals(false, rule.onNodeWithTag("chrome").fetchSemanticsNode().isHiddenFromSessionReplay())
    }

    @Test
    fun whatIsInsideAMaskedComponentIsHiddenToo() {
        rule.setContent { Box(Modifier.noSessionReplay()) { Box(Modifier.testTag("inside")) } }
        assertEquals(true, rule.onNodeWithTag("inside").fetchSemanticsNode().isHiddenFromSessionReplay())
    }

    @Test
    fun theTextTheReaderTypesIntoAFieldIsHidden() {
        rule.setContent { ParrotTheme(EmberMode.Day) { EmberTextField(value = "my typed secret", onValueChange = {}, label = "Server address") } }
        val clear = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { it.textShownInSessionReplay() }
        assertTrue(clear.none { "my typed secret" in it }, "typed text in the clear: $clear")
    }

    // CoilImage asks Koin for Analytics.
    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    // PostHog's image switch masks only nodes that carry a content description, so a cover without one was drawn in the clear.
    @Test
    fun everyLoadedImageIsMaskedEvenWithoutAContentDescription() {
        rule.setContent { CoilImage(data = "cover.png", cacheKey = "k", contentDescription = null, modifier = Modifier.size(10.dp).testTag("image")) }
        assertEquals(true, rule.onNodeWithTag("image").fetchSemanticsNode().isHiddenFromSessionReplay())
    }

    @Test
    fun aCoverWithoutAContentDescriptionIsMaskedWhole() {
        rule.setContent { ParrotTheme(EmberMode.Day) { EmberCover(data = "cover.png", cacheKey = "k", contentDescription = null, modifier = Modifier.size(10.dp).testTag("cover")) } }
        assertEquals(true, rule.onNodeWithTag("cover").fetchSemanticsNode().isHiddenFromSessionReplay())
    }

    @Test
    fun aCoverWithNoImageYetIsMaskedToo() {
        rule.setContent { ParrotTheme(EmberMode.Day) { EmberCover(data = null, cacheKey = null, contentDescription = "A Title", modifier = Modifier.size(10.dp).testTag("cover")) } }
        assertEquals(true, rule.onNodeWithTag("cover").fetchSemanticsNode().isHiddenFromSessionReplay())
    }

    private fun clearText(): List<String> =
        rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { it.textShownInSessionReplay() }

    // A dialog or sheet is a window of its own, so a mask on the screen under it does not reach it: opened from the reader,
    // it carries the mask itself.
    @Test
    fun aDialogOpenedFromTheReaderIsMasked() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalReplayHidesWindows provides true) {
                    EmberDialog(onDismissRequest = {}, title = "Chapter One", body = AnnotatedString("Call me Ishmael"), actions = listOf(EmberDialogAction("Close", onClick = {})))
                }
            }
        }
        assertTrue(clearText().none { "Ishmael" in it || "Chapter One" in it }, "dialog text in the clear: ${clearText()}")
    }

    @Test
    fun aSheetOpenedFromTheReaderIsMasked() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalReplayHidesWindows provides true) {
                    EmberBottomSheet(onDismiss = {}) { Text("Call me Ishmael") }
                }
            }
        }
        assertTrue(clearText().none { "Ishmael" in it }, "sheet text in the clear: ${clearText()}")
    }

    // The control: outside the reader a dialog is unchanged, so the tests above prove the local does the masking.
    @Test
    fun aDialogOutsideTheReaderIsNotCoveredByTheLocal() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                EmberDialog(onDismissRequest = {}, title = "Delete profile?", actions = listOf(EmberDialogAction("Cancel", onClick = {})))
            }
        }
        assertTrue(clearText().any { "Delete profile?" in it }, "dialog text: ${clearText()}")
    }
}
