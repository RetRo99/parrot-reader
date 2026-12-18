package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Display preview says plainly that it is a sample, and its page keeps the pane's width. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderSettingsPreviewSampleTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun theSampleLabelSitsAtThePagesTopEndAndTheFooterNamesASampleChapter() {
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                Box(Modifier.fillMaxSize()) { ReaderSettingsPreview(ReaderSettingsDomainModel(), false) }
            }
        }
        rule.onNodeWithText("Sample chapter").assertExists()
        val pane = rule.onRoot().fetchSemanticsNode().boundsInRoot.width
        val label = rule.onNodeWithText("Sample").fetchSemanticsNode().boundsInRoot
        // At the end of a header as wide as the pane (the page once shrank to the label's width).
        assertTrue("label ends at ${label.right} of ${pane}px", label.right > pane * 0.9f)
    }

    @Test fun theSampleLabelDoesNotOverlapThePreviewPage() {
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                Box(Modifier.fillMaxSize()) { ReaderSettingsPreview(ReaderSettingsDomainModel(), false) }
            }
        }
        val label = rule.onNodeWithText("Sample").fetchSemanticsNode().boundsInRoot
        val page = rule.onNodeWithTag("readerSamplePage").fetchSemanticsNode().boundsInRoot
        assertTrue("sample label $label overlaps page $page", label.bottom <= page.top)
    }

}
