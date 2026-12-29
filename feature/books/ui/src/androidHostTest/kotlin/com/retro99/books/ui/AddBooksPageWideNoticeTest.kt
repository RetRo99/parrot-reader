package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.translations.StringRes
import resources.translations.books_import_already_on_shelf
import kotlin.test.assertTrue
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

/** QA-BUG-3213: on a wide window the import notice sits on the page's content column, not at the window's edge. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi")
class AddBooksPageWideNoticeTest {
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

    @Test
    fun `the already in your library notice lines up with the page column`() {
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(
                    LocalWindowWidthClass provides WindowWidthClass.Expanded,
                    LocalWebPointerLayout provides true,
                ) {
                    BooksListScreenContent(
                        viewState = BooksListViewState(isLoading = false, importRefusal = StringRes.books_import_already_on_shelf),
                        searchFieldState = TextFieldState(),
                        intentDispatcher = IntentDispatcher {},
                        addBooksPage = true,
                    )
                }
            }
        }
        val notice = compose.onNodeWithText("This book is already in your library").getBoundsInRoot()
        // The 720 dp column of a 1280 dp window runs from 280 dp.
        assertTrue(notice.left >= 280.dp, "the notice starts left of the column: ${notice.left}")
    }
}
