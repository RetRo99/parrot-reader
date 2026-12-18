package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.ui.model.TocItemUiModel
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

/** The one field in Chapters (QA-BUG-2297, 2397): typing filters chapters by title, and the first row searches the book. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChaptersFindTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val toc = listOf(
        TocItemUiModel("c1.xhtml", "The Hill Road"),
        TocItemUiModel("c2.xhtml", "A Night at the Inn"),
        TocItemUiModel("c3.xhtml", "Over the Hill"),
    )
    private val searched = mutableListOf<String>()
    private val opened = mutableListOf<String>()

    private fun show(eink: Boolean = false) {
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                ChaptersFind(toc, isEink = eink, onSearchBook = { searched += it }, onNavigateToHref = { opened += it }) {
                    Text("the whole chapter list")
                }
            }
        }
        rule.waitForIdle()
    }

    private fun type(text: String) {
        rule.onNode(hasSetTextAction()).performTextInput(text)
        rule.waitForIdle()
    }

    @Test fun `with nothing typed the chapter list shows and there is no search row`() {
        show()
        rule.onNodeWithText("the whole chapter list").assertExists()
        rule.onAllNodesWithText("Search the book for", substring = true).assertCountEquals(0)
    }

    @Test fun `typing filters the chapters by title as you go`() {
        show()
        type("hill")
        rule.onAllNodesWithText("the whole chapter list").assertCountEquals(0)
        rule.onNodeWithText("2 chapters").assertExists()
        rule.onNodeWithText("The Hill Road").assertExists()
        rule.onNodeWithText("Over the Hill").assertExists()
        rule.onAllNodesWithText("A Night at the Inn").assertCountEquals(0)
    }

    @Test fun `a chapter title found this way opens that chapter`() {
        show()
        type("inn")
        rule.onNodeWithText("1 chapter").assertExists()
        rule.onNodeWithText("A Night at the Inn").performClick()
        assertEquals(listOf("c2.xhtml"), opened)
    }

    @Test fun `the first row under the field searches the book for what was typed`() {
        show()
        type("hill")
        val row = rule.onNodeWithText("Search the book for “hill”")
        row.assertExists()
        val searchTop = row.fetchSemanticsNode().boundsInRoot.top
        val firstChapterTop = rule.onNodeWithText("The Hill Road").fetchSemanticsNode().boundsInRoot.top
        assertTrue(searchTop < firstChapterTop, "search row at $searchTop, first chapter at $firstChapterTop")
    }

    @Test fun `the search row opens the book search with the query`() {
        show()
        type("hill")
        rule.onNodeWithText("Search the book for “hill”").performClick()
        assertEquals(listOf("hill"), searched)
        assertTrue(opened.isEmpty())
    }

    @Test fun `a word in no chapter title still offers the book search`() {
        show()
        type("dragon")
        rule.onNodeWithText("No matching chapters found").assertExists()
        rule.onNodeWithText("Search the book for “dragon”").performClick()
        assertEquals(listOf("dragon"), searched)
    }

    @Test fun `on e-ink typing does not filter and submitting does`() {
        show(eink = true)
        type("inn")
        rule.onNodeWithText("the whole chapter list").assertExists()
        rule.onNodeWithText("Search the book for “inn”").assertExists()
        rule.onNode(hasSetTextAction()).performImeAction()
        rule.waitForIdle()
        rule.onAllNodesWithText("the whole chapter list").assertCountEquals(0)
        rule.onNodeWithText("A Night at the Inn").assertExists()
        rule.onAllNodesWithText("The Hill Road").assertCountEquals(0)
        assertTrue(searched.isEmpty())
    }
}
