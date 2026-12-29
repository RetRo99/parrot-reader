package com.retro99.catalogue.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalColumnAlignment
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.SiteColumnAlignment
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.catalogue.ui.browse.CatalogueBookRow
import com.retro99.catalogue.ui.browse.CatalogueBrowseActions
import com.retro99.catalogue.ui.browse.CatalogueBrowseContent
import com.retro99.catalogue.ui.browse.CatalogueBrowseContentScreen
import com.retro99.catalogue.ui.browse.CatalogueBrowseState
import com.retro99.catalogue.ui.sources.CataloguePreset
import com.retro99.catalogue.ui.sources.CatalogueSourcesContent
import com.retro99.catalogue.ui.sources.CatalogueSourcesViewState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/**
 * QA-BUG-3251: on wide web a catalogue page's content column sits in the middle of the window like
 * Library, Saved and Settings (CentredPage), not at the site column's left edge. The title bar stays on the site column.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1440dp-h900dp-mdpi")
class CatalogueCentredColumnTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** Web's frame: SiteFrame's 1248 column in a 1440 window, so the site column starts at 96 and a 720 column centred starts at 360. */
    private fun onWeb(content: @Composable () -> Unit) = rule.setContent {
        CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded, LocalColumnAlignment provides SiteColumnAlignment(1248)) {
            ParrotTheme(EmberMode.Day, content = content)
        }
    }

    @Test
    fun `a catalogue's book list starts in the centred column and its title stays on the site column`() {
        val book = CatalogueBookRow("b", "Great Expectations", "Charles Dickens", null, false, null)
        onWeb {
            CatalogueBrowseContentScreen(
                CatalogueBrowseState(catalogueName = "Gutenberg", content = CatalogueBrowseContent.Loaded(books = listOf(book))),
                CatalogueBrowseActions(),
            )
        }
        val row = rule.onAllNodesWithText("Great Expectations", useUnmergedTree = true).onFirst().getUnclippedBoundsInRoot()
        assertTrue(row.left.value >= 360f, "the book row starts at ${row.left.value}, left of the centred column (360)")
        val title = rule.onAllNodesWithText("Gutenberg", useUnmergedTree = true).onFirst().getUnclippedBoundsInRoot()
        assertTrue(title.left.value < 200f, "the title starts at ${title.left.value}, off the site column")
    }

    @Test
    fun `the Catalogues list starts in the centred column`() {
        val gutenberg = CataloguePreset("gutenberg", "Project Gutenberg", "https://www.gutenberg.org/ebooks.opds/", "", "Classics in the public domain.", "No account needed", false, null)
        onWeb {
            CatalogueSourcesContent(
                viewState = CatalogueSourcesViewState(presets = listOf(gutenberg), isLoadingPresets = false),
                onBack = {}, onDownloads = {}, onCatalogueClick = {}, onPublicCatalogue = {}, onPresetClick = {}, onConnectClick = {}, modifier = Modifier,
            )
        }
        val row = rule.onAllNodesWithText("Project Gutenberg", useUnmergedTree = true).onFirst().getUnclippedBoundsInRoot()
        assertTrue(row.left.value >= 360f, "the row starts at ${row.left.value}, left of the centred column (360)")
    }
}
