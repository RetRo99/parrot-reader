package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The book title in the reader's top bar opens the book's details page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderTitleDetailsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun button() = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    private fun saysBookDetails() = SemanticsMatcher("click label is Book details") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == "Book details"
    }

    @Test fun phoneTitleOpensDetailsAndIsAnAccessibleButton() {
        var opened = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderOverlayToolbar(
                    bookTitle = "Emma", bookAuthor = "Jane Austen", isBookmarked = false,
                    onBack = {}, onBookmark = {}, onOpenDetails = { opened++ },
                )
            }
        }
        rule.onNodeWithText("Emma").assert(button()).assert(saysBookDetails()).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, opened)
    }

    @Test fun titleWithoutADetailsActionIsNotAButton() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderOverlayToolbar(bookTitle = "Emma", bookAuthor = "", isBookmarked = false, onBack = {}, onBookmark = {})
            }
        }
        assertNull(rule.onNodeWithText("Emma").fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick))
    }

    @Config(sdk = [34], qualifiers = "w1280dp-h800dp")
    @Test fun wideTitleOpensDetailsAndIsAnAccessibleButton() {
        var opened = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderWideTopBar(
                    bookTitle = "Emma", chapterTitle = "Chapter 1", isBookmarked = false,
                    onBack = {}, onBookmark = {}, onContents = {}, onSearch = {}, onListen = {},
                    onDisplay = {}, onFullScreen = {}, onOpenDetails = { opened++ },
                )
            }
        }
        rule.onNodeWithText("Emma").assert(button()).assert(saysBookDetails()).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, opened)
    }
}
