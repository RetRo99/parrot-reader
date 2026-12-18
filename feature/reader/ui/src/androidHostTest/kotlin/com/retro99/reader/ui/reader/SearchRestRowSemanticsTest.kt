package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** "Search the rest of the book" is one control for TalkBack: the clickable node carries the spoiler warning too. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SearchRestRowSemanticsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun theClickableNodeCarriesTheWarning() {
        var taps = 0
        rule.setContent { ParrotTheme(EmberMode.Day) { SearchRestRow { taps++ } } }
        rule.onNode(hasClickAction() and hasContentDescription("May contain spoilers", substring = true)).assertExists()
        val accessible = SemanticsMatcher.keyNotDefined(SemanticsProperties.HideFromAccessibility)
        rule.onAllNodes(accessible and (hasText("May contain spoilers") or hasContentDescription("May contain spoilers", substring = true))).assertCountEquals(1)
        rule.onNode(hasClickAction()).performClick()
        assertEquals(1, taps)
    }
}
