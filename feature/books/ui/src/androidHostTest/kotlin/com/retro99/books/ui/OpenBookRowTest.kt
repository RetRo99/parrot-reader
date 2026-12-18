package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalListPaneSelection
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.ui.components.BookGridCard
import com.retro99.books.ui.components.BookItemCard
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A10 round 1: the book open in the side panel is the selected row or card of the Library list (rule 4). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OpenBookRowTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val book = BooksScreenshotTest.book

    @Test
    fun theOpenBooksRowIsSelected() {
        rule.setContent { ParrotTheme(EmberMode.Night) { CompositionLocalProvider(LocalListPaneSelection provides book.uuid) { BookItemCard(book, false, {}, {}) } } }
        rule.onNode(hasClickAction() and hasText(book.title)).assertIsSelected()
    }

    @Test
    fun theOpenBooksGridCardIsSelected() {
        rule.setContent { ParrotTheme(EmberMode.Night) { CompositionLocalProvider(LocalListPaneSelection provides book.uuid) { BookGridCard(book, false, {}, {}) } } }
        rule.onNode(hasClickAction() and hasText(book.title)).assertIsSelected()
    }

    @Test
    fun anotherBooksRowIsNotSelected() {
        rule.setContent { ParrotTheme(EmberMode.Night) { CompositionLocalProvider(LocalListPaneSelection provides "other") { BookItemCard(book, false, {}, {}) } } }
        rule.onNode(hasClickAction() and hasText(book.title)).assert(isSelected().not())
    }

    @Test
    fun theSameGridTitleWrapsTheSameWayInDayAndNight() {
        val mode = mutableStateOf(EmberMode.Night)
        val sample = book.copy(title = "Pride and Prejudice")
        rule.setContent {
            ParrotTheme(mode.value) {
                BookGridCard(sample, false, {}, {}, modifier = Modifier.width(140.dp))
            }
        }
        fun titleLayout(): TextLayoutResult {
            val result = mutableListOf<TextLayoutResult>()
            rule.onNode(hasText(sample.title), useUnmergedTree = true).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action!!(result)
            return result.single()
        }
        val night = titleLayout()
        rule.runOnIdle { mode.value = EmberMode.Day }
        val day = titleLayout()
        assertEquals(night.layoutInput.style.fontWeight, day.layoutInput.style.fontWeight)
        assertEquals(night.lineCount, day.lineCount)
    }

}
