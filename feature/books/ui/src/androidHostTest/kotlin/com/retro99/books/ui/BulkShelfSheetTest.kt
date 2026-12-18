package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.UserShelf
import com.retro99.books.ui.list.BulkSeriesSheet
import com.retro99.books.ui.list.BulkTagSheet
import com.retro99.books.ui.list.BulkShelfSheet
import com.retro99.books.ui.list.ManageShelfSheet
import com.retro99.books.ui.list.ReorderShelvesSheet
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Add to shelf sheet's confirm waits for a shelf, and its label counts the ticked shelves. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class BulkShelfSheetTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun confirmIsDisabledUntilAShelfIsTicked() {
        var applied: Set<String>? = null
        compose.setContent {
            ParrotTheme {
                BulkShelfSheet(
                    books = setOf("a", "b"),
                    shelves = listOf(UserShelf("s1", "Fiction", emptyList()), UserShelf("s2", "Poetry", emptyList())),
                    parrotActive = false,
                    onCreateShelf = {},
                    onApply = { applied = it },
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("Add to shelf").assertIsNotEnabled()
        compose.onNodeWithText("Fiction").performClick()
        compose.onNodeWithText("Add to 1 shelf").assertIsEnabled()
        compose.onNodeWithText("Poetry").performClick()
        compose.onNodeWithText("Add to 2 shelves").assertIsEnabled().performClick()
        assertEquals(setOf("s1", "s2"), applied)
    }

    @Test
    fun setSeriesUsesAFullSizeSheetActionAndKeepsItsInput() {
        var applied: String? = null
        var dismisses = 0
        compose.setContent {
            ParrotTheme {
                BulkSeriesSheet(2, knownSeries = emptyList(), onApply = { applied = it }, onDismiss = { dismisses++ })
            }
        }
        val apply = compose.onNodeWithText("Set series")
        apply.assertIsNotEnabled().assertHeightIsAtLeast(52.dp)
        compose.onNode(hasSetTextAction()).performTextInput("Saga")
        apply.assertIsEnabled().performClick()
        assertEquals("Saga", applied)
        assertEquals(1, dismisses)
    }

    @Test
    fun setSeriesOffersCancelAsItsDismissAction() {
        var dismisses = 0
        compose.setContent {
            ParrotTheme {
                BulkSeriesSheet(2, knownSeries = emptyList(), onApply = {}, onDismiss = { dismisses++ })
            }
        }
        compose.onAllNodesWithContentDescription("Close").assertCountEquals(0)
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(1, dismisses)
    }

    @Test
    fun saveTagsIncludesTextStillInTheField() {
        var applied: Pair<Set<String>, Set<String>>? = null
        var dismisses = 0
        compose.setContent {
            ParrotTheme {
                BulkTagSheet(
                    books = setOf("a", "b"),
                    bookTags = mapOf("a" to listOf("Old"), "b" to listOf("Old"), "c" to listOf("Classics")),
                    onApply = { add, remove -> applied = add to remove },
                    onDismiss = { dismisses++ },
                )
            }
        }
        compose.onNodeWithText("Add").assertDoesNotExist()
        compose.onNodeWithText("Old").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("  classics  ")
        compose.onNodeWithText("Save tags").performClick()
        assertEquals(setOf("Classics") to setOf("Old"), applied)
        assertEquals(1, dismisses)
    }

    @Test
    fun emptyShelfMenuDoesNotOfferToReorderBooks() {
        val shelf = UserShelf("s1", "Fiction", emptyList())
        compose.setContent {
            ParrotTheme {
                ManageShelfSheet(
                    shelf, listOf(shelf), emptyList(), false,
                    IntentDispatcher { }, onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("Rename").assertExists()
        compose.onNodeWithText("Reorder books").assertDoesNotExist()
    }

    @Test
    fun webShelfMoveButtonCanTakeFocusAndReorder() {
        var reordered: List<String>? = null
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWebPointerLayout provides true) {
                    ReorderShelvesSheet(
                        shelves = listOf(UserShelf("s1", "Fiction", emptyList()), UserShelf("s2", "Poetry", emptyList())),
                        books = emptyList(), onReorder = { reordered = it }, onDismiss = {},
                    )
                }
            }
        }
        val move = compose.onAllNodesWithContentDescription("Move up").filter(isEnabled())[0]
        move.performSemanticsAction(SemanticsActions.RequestFocus)
        move.assertIsFocused().performClick()
        assertEquals(listOf("s2", "s1"), reordered)
    }

}
