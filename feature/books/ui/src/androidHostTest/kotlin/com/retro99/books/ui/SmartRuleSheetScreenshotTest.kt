package com.retro99.books.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.captureWindow
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.list.SmartRuleSheet
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The smart shelf "Add a rule" sheet on a phone at the largest display size (about 340 wide) with
 * font 1.3: the choices scroll and the "Add rule" button stays whole above the navigation bar.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SmartRuleSheetScreenshotTest {
    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    @Test
    fun ruleSheetLargeFont() = captureWindow("SmartRuleSheetLargeFont", "phone", "w340dp-h720dp-port-xxhdpi", EmberMode.Night) {
        val books = List(12) { BooksScreenshotTest.book.copy(uuid = "b$it", author = "Author number $it") }
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.3f)) {
            SmartRuleSheet(initial = null, viewState = BooksListViewState(books = books, isLoading = false), onSave = {}, onDismiss = {})
        }
    }
}
