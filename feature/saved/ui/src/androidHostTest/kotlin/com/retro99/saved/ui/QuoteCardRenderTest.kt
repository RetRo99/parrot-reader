package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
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
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** What the card draws: its ground, and the size its text settles on after the format changes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class QuoteCardRenderTest {

    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val quote = "It is a truth universally acknowledged."

    private fun textSizeSp(): Float {  // line height in px, which follows the font size
        val node = rule.onNodeWithText(quote).fetchSemanticsNode()
        val result = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(result)
        // Auto-size does not report its size in the style; a line's height is 1.42 times it.
        return result.single().let { it.getLineBottom(0) - it.getLineTop(0) }
    }

    @Test
    fun `the card paints its own ground at the bottom middle in every design`() {
        val style = mutableStateOf(QuoteCardStyle.Paper)
        rule.setContent {
            ParrotTheme(EmberMode.Night) { QuoteCard(quote, "Pride and Prejudice", "Jane Austen", null, null, style.value, 300.dp) }
        }
        for (design in listOf(QuoteCardStyle.Paper, QuoteCardStyle.Night, QuoteCardStyle.Ember)) {
            style.value = design
            rule.waitForIdle()
            val image = rule.onRoot().captureToImage()
            val pixels = IntArray(image.width * image.height).also { image.readPixels(it) }
            val middle = pixels[(image.height - 8) * image.width + image.width / 2] // below the footer, clear of the text
            assertEquals(design.ground.toArgb(), middle, "${design.name} ground at the bottom middle")
        }
    }

    @Test
    fun `the text goes back to the Square size after Story and back`() {
        val format = mutableStateOf(QuoteCardFormat.Square)
        rule.setContent {
            ParrotTheme(EmberMode.Night) { QuoteCard(quote, "Pride and Prejudice", "Jane Austen", null, null, QuoteCardStyle.Paper, 300.dp, format = format.value) }
        }
        rule.waitForIdle()
        val square = textSizeSp()
        format.value = QuoteCardFormat.Story
        rule.waitForIdle()
        val story = textSizeSp()
        format.value = QuoteCardFormat.Square
        rule.waitForIdle()
        assertNotEquals(square, story, "the text size did not follow the format (Square $square, Story $story)")
        assertTrue(story > square, "story $story square $square")
        assertEquals(square, textSizeSp(), "Square after Story keeps Story's $story")
    }
}
