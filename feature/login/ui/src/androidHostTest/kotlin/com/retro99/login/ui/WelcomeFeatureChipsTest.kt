package com.retro99.login.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import com.retro99.base.ui.compose.WelcomeFeatureChips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** QA-BUG-0404: the three feature chips on the welcome screen show their whole text in every app language on a phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class WelcomeFeatureChipsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun assertNoChipIsCutOff(fontScale: Float = 1f) {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    ProvideWindowWidthClass {
                        Box(Modifier.size(411.dp, 891.dp)) { WelcomeFeatureChips() }
                    }
                }
            }
        }
        val texts = compose.onAllNodes(
            SemanticsMatcher("has text layout") { it.config.contains(SemanticsActions.GetTextLayoutResult) },
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertEquals("three chips", 3, texts.size)
        texts.forEach { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            val layout = results.single()
            assertFalse(
                "\"${layout.layoutInput.text}\" is cut off",
                (0 until layout.lineCount).any { layout.isLineEllipsized(it) },
            )
        }
    }

    @Test @Config(qualifiers = "de-w411dp-h891dp-port-xxhdpi")
    fun germanChipsAreNotCutOff() = assertNoChipIsCutOff()

    // The device cut German off; Robolectric's narrower font needs the system font size at 130% to show it.
    @Test @Config(qualifiers = "de-w411dp-h891dp-port-xxhdpi")
    fun germanChipsAreNotCutOffAtLargeFont() = assertNoChipIsCutOff(fontScale = 1.3f)

    @Test @Config(qualifiers = "es-w411dp-h891dp-port-xxhdpi")
    fun spanishChipsAreNotCutOff() = assertNoChipIsCutOff()

    @Test @Config(qualifiers = "fr-w411dp-h891dp-port-xxhdpi")
    fun frenchChipsAreNotCutOff() = assertNoChipIsCutOff()

    @Test
    fun englishChipsAreNotCutOff() = assertNoChipIsCutOff()
}
