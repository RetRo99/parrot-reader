package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.unit.Dp
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import com.retro99.base.result.AppError
import com.retro99.base.ui.compose.EmberMode
import com.retro99.books.ui.detail.BookDetailViewState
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

/** QA-BUG-0898 round 2: the status bar's inset is applied once on Book details (the moved top bar), not again under it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-mdpi")
class BookDetailStatusBarInsetTest {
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

    private fun bars(top: Int = 0, cutoutLeft: Int = 0, navRight: Int = 0) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, top, 0, 0))
            .setVisible(WindowInsetsCompat.Type.statusBars(), true)
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(cutoutLeft, 0, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, navRight, 0))
            .setVisible(WindowInsetsCompat.Type.navigationBars(), true)
            .build()
        compose.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(compose.activity.window.decorView, insets) }
        compose.waitForIdle()
    }

    private fun statusBar(heightPx: Int) = bars(top = heightPx)

    private fun backBottom(): Dp = compose.onNodeWithContentDescription("Back").getUnclippedBoundsInRoot().bottom
    private fun backTop(): Dp = compose.onNodeWithContentDescription("Back").getUnclippedBoundsInRoot().top
    private fun backLeft(): Dp = compose.onNodeWithContentDescription("Back").getUnclippedBoundsInRoot().left
    private fun titleTop(): Dp = compose.onAllNodesWithText("Pride and Prejudice")[0].getUnclippedBoundsInRoot().top

    private fun show(mode: EmberMode = EmberMode.Night, state: BookDetailViewState = sampleDetailState()) {
        compose.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(compose.activity.window, false) }
        compose.setContent { ParrotTheme(mode) { Box(Modifier.fillMaxSize()) { bookDetailContent(state) } } }
        compose.waitForIdle()
    }

    @Test
    fun theStatusBarInsetIsAppliedOnceNotAgainUnderTheTopBar() {
        show()
        val gapWithoutInset = titleTop() - backBottom()
        val barTopWithoutInset = backTop()
        statusBar(heightPx = 48)
        assertEquals("the top bar moves down by the status bar, once", 48f, (backTop() - barTopWithoutInset).value, 0.5f)
        assertEquals("the body starts under the bar by the same gap, status bar or not", gapWithoutInset.value, (titleTop() - backBottom()).value, 0.5f)
    }

    @Test
    fun aSideCutoutAndNavigationBarKeepTheTopBarClearInLandscape() {
        show()
        val leftWithoutInset = backLeft()
        bars(top = 24, cutoutLeft = 40, navRight = 56)
        assertEquals("Back moves in by the cutout", 40f, (backLeft() - leftWithoutInset).value, 0.5f)
        assertTrue("Back is below the status bar", backTop().value >= 24f)
    }

    private fun assertOnceAndClear(label: String) {
        val top = backTop()
        val left = backLeft()
        bars(top = 48, cutoutLeft = 40)
        assertEquals("$label: moves down once", 48f, (backTop() - top).value, 0.5f)
        assertEquals("$label: moves in by the cutout", 40f, (backLeft() - left).value, 0.5f)
    }

    @Test fun loadingStateIsClearOfTheBars() {
        show(state = BookDetailViewState(isLoading = true)); assertOnceAndClear("loading")
    }

    @Test fun errorStateIsClearOfTheBars() {
        show(state = BookDetailViewState(isLoading = false, error = AppError.UnknownError(RuntimeException("x")))); assertOnceAndClear("error")
    }

    @Test fun einkStateIsClearOfTheBars() {
        show(mode = EmberMode.Eink); assertOnceAndClear("eink")
        compose.onNodeWithContentDescription("Back").assertExists()
    }
}
