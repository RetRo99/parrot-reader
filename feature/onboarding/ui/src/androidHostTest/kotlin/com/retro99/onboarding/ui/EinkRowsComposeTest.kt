package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.StarterBooks
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.Variant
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
import org.robolectric.annotation.GraphicsMode

/** Counts how many rows ask the ambient indication for a node. A row that passes `indication = null` never does. */
private class ProbeIndication : IndicationNodeFactory {
    var created = 0
    override fun create(interactionSource: InteractionSource): DelegatableNode {
        created++
        return object : Modifier.Node(), DrawModifierNode {
            override fun ContentDrawScope.draw() = drawContent()
        }
    }
    override fun equals(other: Any?) = other === this
    override fun hashCode() = System.identityHashCode(this)
}

/** Spec 5: no ripples in E-ink. Renders the real step list rows and classic tiles and fails if either asks for an indication there. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w900dp-h700dp")
class EinkRowsComposeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun createdIn(mode: EmberMode): Int {
        val probe = ProbeIndication()
        val shell = ShellModel(
            step = StepId.Look, counter = null, showBack = true, showSkip = false,
            stepList = listOf(
                StepListItem(StepId.Welcome, current = false, tappable = true),
                StepListItem(StepId.Book, current = false, tappable = true),
                StepListItem(StepId.Look, current = true, tappable = true),
            ),
        )
        compose.setContent {
            ParrotTheme(mode) {
                CompositionLocalProvider(LocalIndication provides probe) {
                    StepList(shell, onGo = {})
                    ThemeTiles(com.retro99.onboarding.domain.OnboardingTheme.Night, suggested = null, onSelect = {})
                }
            }
        }
        compose.waitForIdle()
        // Compose makes the indication node on the first interaction when a row has no interaction source of its own.
        compose.onNodeWithText("Welcome").performClick()
        compose.onNodeWithText("Your first book").performClick()
        compose.onAllNodes(isSelectable()).fetchSemanticsNodes().indices.forEach { compose.onAllNodes(isSelectable())[it].performClick() }
        compose.waitForIdle()
        return probe.created
    }

    @Test
    fun einkRowsAskForNoIndication() = assertEquals(0, createdIn(EmberMode.Eink))

    @Test
    fun theProbeSeesTheRowsInDay() = assertTrue("the probe must see the rows in Day or the E-ink result proves nothing", createdIn(EmberMode.Day) >= 4)
}
