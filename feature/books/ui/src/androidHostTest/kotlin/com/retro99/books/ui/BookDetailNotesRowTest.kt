package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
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

/** Every book page has a Saved row, with its counts or a line saying there are none yet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookDetailNotesRowTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    @Test
    fun `a book with nothing saved shows the row and opens its items`() {
        var opened: String? = null
        rule.setContent {
            ParrotTheme(EmberMode.Night) { bookDetailContent(savedSummary = "book-key" to Triple(0, 0, 0), onSavedItems = { opened = it }) }
        }
        rule.onNodeWithText("No bookmarks, highlights or notes yet").performScrollTo().assertExists()
        rule.onNodeWithText("Saved").performScrollTo().performClick()
        assertEquals("book-key", opened)
    }

    @Test
    fun `a book with saved items shows their counts`() {
        rule.setContent {
            ParrotTheme(EmberMode.Night) { bookDetailContent(savedSummary = "book-key" to Triple(1, 2, 0)) }
        }
        rule.onNodeWithText("Saved").performScrollTo().assertExists()
        rule.onNodeWithText("1 bookmark · 2 highlights").performScrollTo().assertExists()
    }

    @Test
    fun `while the saved items load the row shows its title alone and does not open`() {
        var opened: String? = null
        rule.setContent {
            ParrotTheme(EmberMode.Night) { bookDetailContent(savedSummary = null, onSavedItems = { opened = it }) }
        }
        rule.onNodeWithText("Saved").performScrollTo().assertExists().assertHasNoClickAction()
        rule.onNodeWithText("No bookmarks, highlights or notes yet").assertDoesNotExist()
        assertEquals(null, opened)
    }
}
