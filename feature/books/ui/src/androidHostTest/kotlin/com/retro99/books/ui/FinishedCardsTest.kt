package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.BookLength
import com.retro99.books.ui.components.BookGridCard
import com.retro99.books.ui.components.BookItemCard
import com.retro99.books.ui.components.bookProgressText
import com.retro99.books.ui.model.BookProgressInfoUiModel
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Item 1: a finished book's row, card and hover text say Finished, not its raw percent. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FinishedCardsTest {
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
    private val at46 = BookProgressInfoUiModel(book.uuid, 0.46, null, hasAnyCached = true)

    @Test
    fun theListRowSaysFinished() {
        rule.setContent { ParrotTheme(EmberMode.Night) { BookItemCard(book, false, {}, {}, progressInfo = at46, finished = true) } }
        rule.onNodeWithText("Finished").assertExists()
        rule.onNodeWithText("46%").assertDoesNotExist()
    }

    @Test
    fun theGridCardSaysFinished() {
        rule.setContent { ParrotTheme(EmberMode.Night) { BookGridCard(book, false, {}, {}, progressInfo = at46, finished = true) } }
        rule.onNodeWithText("Finished", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("46 percent", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun theHoverTextSaysFinishedOrTheStoryPercent() {
        val magi = BookLength(words = 5_115, backMatterWords = 2_908)
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                Text(listOfNotNull(bookProgressText(finished = true, shown = 0.46), bookProgressText(false, at46.copy(length = magi, localProgression = 0.2).shownProgression), bookProgressText(false, null)).joinToString("|"))
            }
        }
        rule.onNodeWithText("Finished|46 percent").assertExists()
    }
}
