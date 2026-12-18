package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.books.domain.BookDetailsFields
import com.retro99.books.ui.edit.EditDetailsContent
import com.retro99.books.ui.edit.EditDetailsViewState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Tab walks Edit details in reading order down to Cancel and Save; Shift+Tab walks back (ux-p1-fix C5). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1440dp-h900dp-land-mdpi")
class EditDetailsTabOrderTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    // CoilImage asks Koin for Analytics.
    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private val fields = BookDetailsFields(title = "Blue Book", authors = "Adam Young", seriesName = "", seriesNumber = "", description = "")
    private val edited = EditDetailsViewState(isLoading = false, original = fields, initial = fields, fields = fields.copy(title = "Blue Book X"))

    @Test
    fun wideTabReachesCancelAndSave() = walk(WindowWidthClass.Expanded)

    @Test
    fun phoneTabReachesCancelAndSave() = walk(WindowWidthClass.Compact)

    private fun walk(width: WindowWidthClass) {
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides width) {
                    EditDetailsContent(edited, IntentDispatcher {}, onPickCover = {})
                }
            }
        }
        compose.onNodeWithContentDescription("Title").performClick()
        val forward = List(6) { press(shift = false) }
        assertEquals(listOf("Author", "Series", "Number", "Description", "Save changes", "Cancel"), forward)
        val back = List(6) { press(shift = true) }
        assertEquals(listOf("Save changes", "Description", "Number", "Series", "Author", "Title"), back)
    }

    private fun press(shift: Boolean): String {
        compose.onNode(isFocused()).performKeyInput {
            if (shift) keyDown(Key.ShiftLeft)
            pressKey(Key.Tab)
            if (shift) keyUp(Key.ShiftLeft)
        }
        compose.waitForIdle()
        val config = compose.onNode(isFocused()).fetchSemanticsNode().config
        return (config.getOrNull(SemanticsProperties.ContentDescription) ?: config.getOrNull(SemanticsProperties.Text)?.map { it.text })
            ?.joinToString() ?: "?"
    }
}
