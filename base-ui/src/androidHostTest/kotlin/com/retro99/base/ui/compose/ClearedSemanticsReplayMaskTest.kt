package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.base.ui.testing.unmaskedClearedNodes
import com.retro99.translations.StringRes
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import resources.translations.copy_done
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The PostHog SDK blanks only what carries Text, EditableText or a content description (or sits under its mask), and reads
 * the merged tree. A `clearAndSetSemantics {}` strips the Text, so the words it wraps would be recorded in the clear.
 * Each shared component that clears words must be masked in front of the clear.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClearedSemanticsReplayMaskTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(content: @Composable () -> Unit) = rule.setContent { ParrotTheme(EmberMode.Day) { content() } }

    private fun escaping() = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { it.unmaskedClearedNodes() }

    @Test
    fun aBareClearOverWordsIsFound() {
        show { Box(Modifier.clearAndSetSemantics {}) { Text("words") } }
        assertEquals(1, escaping().size)
    }

    @Test
    fun aMaskInFrontOfTheClearHidesIt() {
        show { Box(Modifier.noSessionReplay().clearAndSetSemantics {}) { Text("words") } }
        assertEquals(emptyList(), escaping())
    }

    @Test
    fun aMaskBehindTheClearIsErasedByIt() {
        show { Box(Modifier.clearAndSetSemantics {}.noSessionReplay()) { Text("words") } }
        assertEquals(1, escaping().size)
    }

    @Test
    fun theFieldLabelAndItsNoteAreMasked() {
        show { EmberTextField(value = "", onValueChange = {}, label = "Server address", labelNote = "12 / 40") }
        assertEquals(emptyList(), escaping())
    }

    @Test
    fun theStatusHeadlineThatAnotherNodeReadsAndItsBarAreMasked() {
        show {
            StatusLine(
                StatusLineSpec<Unit>(StatusKind.Working, Icons.Outlined.CheckCircleOutline, StatusText(StringRes.copy_done), bar = StatusBar.Fraction(0.4f)),
                {},
                readHeadline = false,
            )
        }
        assertEquals(emptyList(), escaping())
    }

    @Test
    fun theStepperSymbolsAreMasked() {
        show { EmberStepper("Speed", "1.0x", canDecrease = true, canIncrease = true, onDecrease = {}, onIncrease = {}) }
        assertEquals(emptyList(), escaping())
    }

    @Test
    fun theCoverInitialsAreMasked() {
        show { EmberCover(data = null, cacheKey = null, contentDescription = "A Book", fallbackLabel = "Secret Title") }
        assertEquals(emptyList(), escaping())
    }
}
