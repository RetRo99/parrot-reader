package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import kotlin.test.assertEquals
import org.junit.After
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

/** QA-BUG-3212: on wide web with the filter column, the Library title keeps its place when search shows results. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi")
class LibrarySearchTitleTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private var state by mutableStateOf(BooksListViewState(books = listOf(BooksScreenshotTest.book), isLoading = false))

    private fun title() = compose.onAllNodes(hasText("Library") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        .onFirst().getBoundsInRoot()

    @Test
    fun `the Library title keeps its place while search shows results`() {
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(
                    LocalWindowWidthClass provides WindowWidthClass.Expanded,
                    LocalWebPointerLayout provides true,
                ) {
                    BooksListScreenContent(viewState = state, searchFieldState = TextFieldState(), intentDispatcher = IntentDispatcher {})
                }
            }
        }
        val before = title()
        compose.runOnIdle { state = state.copy(isSearchActive = true) }
        compose.waitForIdle()
        val after = title()
        assertEquals(before.left, after.left, "the title moved from ${before.left} to ${after.left}")
    }
}
