package com.retro99.catalogue.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.catalogue.ui.access.ServerAccessSection
import com.retro99.server.api.ServerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** QA-BUG-2369: on the login form "Advanced" lines up with the field labels above it and leaves room before its card. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-mdpi")
class AdvancedLabelAlignmentTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun advancedStartsWhereTheFieldLabelsStartAndSitsClearOfItsCard() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                Column(Modifier.padding(horizontal = 22.dp)) {
                    EmberSectionLabel("Password")
                    ServerAccessSection(ServerType.Audiobookshelf, "https://abs.example", emptyList(), null, true, {}, {}, embedded = true)
                }
            }
        }
        val label = rule.onNodeWithText("Password").fetchSemanticsNode().boundsInRoot
        val advanced = rule.onNodeWithText("Advanced").fetchSemanticsNode().boundsInRoot
        val firstRow = rule.onNodeWithText("Local address").fetchSemanticsNode().boundsInRoot
        assertEquals("Advanced starts at the same x as the other labels", label.left, advanced.left, 0.5f)
        // It was flush on its card (0 dp); the other labels keep 8 dp before their field.
        val gap = firstRow.top - advanced.bottom
        assertTrue("only ${gap}px between Advanced and the first row", gap >= with(rule.density) { 8.dp.toPx() })
    }
}
