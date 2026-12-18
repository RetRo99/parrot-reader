package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.reader.comic.ComicUiState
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp")
class ComicContentsReturnTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun comicContentsDispatchesBackAndThenForward() {
        val origin = page(2)
        val destination = page(4)
        var history by mutableStateOf(ReturnHistory(back = listOf(ReturnPoint(origin, JumpKind.PAGE))))
        val actions = mutableListOf<ReaderIntent>()
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                ComicReader(
                    ReaderViewState(
                        bookType = BookType.EBOOK,
                        bookUuid = "comic",
                        bookKind = BookKind.COMIC,
                        bookTitle = "Little Nemo",
                        comic = ComicUiState(pages = (1..6).map { "p$it.jpg" }, page = 3, rightToLeft = false),
                        isContentsVisible = true,
                        returnHistory = history,
                    ),
                    IntentDispatcher { intent ->
                        when (intent) {
                            ReaderIntent.ReturnBack -> {
                                actions += intent
                                history = checkNotNull(history.goBack(destination)).history
                            }
                            ReaderIntent.ReturnForward -> {
                                actions += intent
                                history = checkNotNull(history.goForward(origin)).history
                            }
                            else -> Unit
                        }
                    },
                )
            }
        }
        rule.onNodeWithText("Pages").assertIsDisplayed()
        rule.onNodeWithText("Back to page 2").assertIsDisplayed().performClick()
        rule.onNodeWithText("Forward to page 4").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(listOf(ReaderIntent.ReturnBack, ReaderIntent.ReturnForward), actions) }
    }

    private fun page(position: Int) = PositionUiModel(
        createdAt = null, href = "p$position.jpg", type = "image/jpeg", title = null,
        progression = 0.0, position = position, totalProgression = null, chapterIndex = null, totalChapters = null,
    )
}
