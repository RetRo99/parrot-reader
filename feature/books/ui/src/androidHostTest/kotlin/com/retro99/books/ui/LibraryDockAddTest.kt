package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.ui.components.LibraryDock
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Redesign A6: the dock's + opens the Add books page and nothing else (no menu of doors). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryDockAddTest {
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
    fun `the plus opens the Add books page once and shows no menu`() {
        var opened = 0
        compose.setContent {
            ParrotTheme {
                LibraryDock(
                    searchFieldState = TextFieldState(),
                    isSearchActive = false,
                    focusRequester = FocusRequester(),
                    onSearchFocused = {},
                    onSearchSubmitted = {},
                    onCloseSearch = {},
                    onAddClick = { opened++ },
                )
            }
        }
        compose.onNodeWithContentDescription("Add books").performClick()
        assert(opened == 1) { "the plus opened the page $opened times" }
        listOf("Get books", "Import a book", "Libraries", "Connect a server").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
    }
}
