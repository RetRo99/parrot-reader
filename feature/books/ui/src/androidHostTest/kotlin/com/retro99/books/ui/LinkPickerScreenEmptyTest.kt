package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import com.retro99.base.result.AppError
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.ui.links.LinkPickerIntent
import com.retro99.books.ui.links.LinkPickerScreenContent
import com.retro99.books.ui.links.LinkPickerViewState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** QA-BUG-2273: the link picker SCREEN (not only its helper) shows the empty state, and a failed source shows its own error. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LinkPickerScreenEmptyTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(state: LinkPickerViewState, field: TextFieldState = TextFieldState()) = rule.setContent {
        ParrotTheme(EmberMode.Night) {
            LinkPickerScreenContent(state, field, IntentDispatcher<LinkPickerIntent> { })
        }
    }

    @Test
    fun thePickerExplainsWhichCopyToChoose() {
        show(LinkPickerViewState(isLoading = false))
        rule.onNodeWithText("Choose another copy of the same book. Linking keeps the files in their current locations.").assertExists()
    }

    @Test
    fun loadedAndEmptyShowsTheEmptyState() {
        show(LinkPickerViewState(isLoading = false))
        rule.onNodeWithText("No other copies to choose").assertExists()
    }

    @Test
    fun aSearchWithoutMatchingCopiesExplainsTheEmptyResultsAndCanBeCleared() {
        val query = "unmatched title"
        val field = TextFieldState(query)
        show(LinkPickerViewState(isLoading = false, books = listOf(BooksScreenshotTest.book), searchQuery = query), field)
        rule.onNodeWithText("No other copies to choose").assertDoesNotExist()
        rule.onNodeWithText("No books match “$query”").assertExists()
        rule.onNodeWithText("Clear search").performClick()
        assertEquals("", field.text.toString())
    }

    @Test
    fun aFailedSourceShowsItsErrorNotTheEmptyState() {
        show(LinkPickerViewState(isLoading = false, catalogueFailures = mapOf("s1" to AppError.ApiError(500))))
        rule.onNodeWithText("No other copies to choose").assertDoesNotExist()
        rule.onNodeWithText("Couldn’t load versions from 1 source. Some versions may be missing.").assertExists()
        rule.onNodeWithText("Try again").assertExists()
    }

    @Test
    fun multipleFailedSourcesUseThePluralMessage() {
        show(LinkPickerViewState(isLoading = false, catalogueFailures = mapOf(
            "s1" to AppError.ApiError(500),
            "s2" to AppError.ApiError(502),
        )))
        rule.onNodeWithText("Couldn’t load versions from 2 sources. Some versions may be missing.").assertExists()
    }

    @Test
    @Config(qualifiers = "de")
    fun aFailedSourceUsesTheReadersLanguage() {
        show(LinkPickerViewState(isLoading = false, catalogueFailures = mapOf("s1" to AppError.ApiError(500))))
        rule.onNodeWithText("Versionen aus 1 Quelle konnten nicht geladen werden. Einige Versionen fehlen möglicherweise.").assertExists()
    }
}
