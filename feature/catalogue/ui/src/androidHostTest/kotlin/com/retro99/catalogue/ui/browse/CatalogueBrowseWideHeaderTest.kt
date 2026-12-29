package com.retro99.catalogue.ui.browse

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** QA-BUG-3216: on a wide window a catalogue's search stays in the page's column and Save catalogue is the top bar's action. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp")
class CatalogueBrowseWideHeaderTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(state: CatalogueBrowseState) = rule.setContent {
        CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded) {
            ParrotTheme(EmberMode.Day) { CatalogueBrowseContentScreen(state, CatalogueBrowseActions()) }
        }
    }

    @Test
    fun `the search field does not run the full window width`() {
        show(CatalogueBrowseState(catalogueName = "Gutenberg", searchText = "austen", searchQuery = "austen", isPublicPreview = true))
        val field = rule.onNode(hasSetTextAction()).getBoundsInRoot()
        // The 720 dp column of a 1280 dp window runs from 280 to 1000.
        assertTrue(field.right <= 1000.dp, "the search field runs to ${field.right}")
    }

    @Test
    fun `Save catalogue sits at the right of the top bar`() {
        show(CatalogueBrowseState(catalogueName = "Gutenberg", isPublicPreview = true))
        val save = rule.onNodeWithText("Save catalogue").getBoundsInRoot()
        assertTrue(save.left > 640.dp, "Save catalogue starts at ${save.left}, in the left half")
    }
}
