package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** QA-BUG-0822: in the Book panel the title "Contents" and the tab "Contents" are one word to a screen reader. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp")
class BookPanelAnnouncedTitleTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun contentsIsAnnouncedOnceInTheBookPanel() {
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                Column {
                    ContentsHeader(title = "Contents", chapterTitle = "", bookPercent = null, bookTime = null, onDismiss = {})
                    BookPanelTabs(BookTab.CONTENTS, marksCount = 0, onSelect = {})
                }
            }
        }
        // QA-BUG-2297: the tab is now "Chapters", so the title and the tab are two different words.
        rule.onAllNodes(hasText("Contents")).assertCountEquals(1)
        rule.onAllNodes(hasText("Chapters")).assertCountEquals(1)
    }

    @Test fun contentsOffersOneCloseActionInsideTheSheet() {
        val actions = mutableListOf<ReaderIntent>()
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                ReaderBookPanel(
                    state = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "demo", isContentsVisible = true),
                    dispatch = { actions += it },
                    onSaved = {},
                    onChapterClick = {},
                    footer = null,
                    docked = false,
                )
            }
        }
        val close = rule.onAllNodesWithContentDescription("Close").assertCountEquals(1)
        close[0].performClick()
        assertEquals(listOf(ReaderIntent.ToggleToc), actions)
    }
}
