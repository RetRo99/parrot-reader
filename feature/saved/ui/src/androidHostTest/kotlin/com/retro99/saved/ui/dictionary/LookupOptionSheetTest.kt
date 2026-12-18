package com.retro99.saved.ui.dictionary

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** "Look up words with" (QA-BUG-2343, QA-BUG-2484): rows of at least 56 dp in a radio group, the chosen one marked and one tap away from another. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LookupOptionSheetTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val options = listOf(
        LookupOption("parrot", "Parrot dictionary", "Opens inside the reader"),
        LookupOption("app:a", "Ask Aard", "Aard", iconId = "process:a/b"),
        LookupOption("app:c", "Colour Dict", null, iconId = "process:c/d"),
    )

    private fun rows() = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).fetchSemanticsNodes()

    private fun show(onPick: (String) -> Unit = {}) {
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                var chosen by remember { mutableStateOf("app:a") }
                OptionSheet("Look up words with", options, selected = chosen, onPick = { chosen = it; onPick(it) })
            }
        }
        rule.waitForIdle()
    }

    @Test fun `each row is at least 56 dp tall and reads its title and subtitle`() {
        show()
        val min = with(rule.density) { 56.dp.toPx() }
        val rows = rows()
        assertEquals(3, rows.size)
        rows.zip(options).forEach { (row, option) ->
            val text = row.config[SemanticsProperties.Text].joinToString(" ")
            assertTrue(option.label in text && (option.help == null || option.help in text), "row reads \"$text\"")
            assertTrue(row.boundsInRoot.height >= min - 0.5f, "\"${option.label}\" row is ${row.boundsInRoot.height} px, under 56 dp ($min px)")
        }
    }

    @Test fun `only the chosen row is selected`() {
        show()
        val selected = rows().filter { it.config[SemanticsProperties.Selected] }
        assertEquals(1, selected.size)
        assertTrue("Ask Aard" in selected.single().config[SemanticsProperties.Text].joinToString(" "))
    }

    @Test fun `tapping another row picks it`() {
        val picked = mutableListOf<String>()
        show { picked += it }
        rule.onNodeWithText("Colour Dict").performClick()
        rule.waitForIdle()
        assertEquals(listOf("app:c"), picked)
        assertTrue("Colour Dict" in rows().single { it.config[SemanticsProperties.Selected] }.config[SemanticsProperties.Text].joinToString(" "))
    }

    @Test fun `the rows sit in one radio group`() {
        show()
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)).assertExists()
    }

    @Test fun `the Translate sheet has no In Parrot heading`() {
        val translators = listOf(LookupOption("a", "DeepL"), LookupOption("b", "Google Translate"))
        rule.setContent { ParrotTheme(EmberMode.Night) { OptionSheet("Translate with", translators, selected = "a", onPick = {}) } }
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText("In Parrot").fetchSemanticsNodes().size)
        assertEquals(2, rows().size)
    }
}
