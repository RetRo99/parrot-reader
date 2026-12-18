package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasScrollAction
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
import com.retro99.base.ui.compose.EmberMode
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

/** Round 4: with the keyboard up, the bottom navigation inset and the IME inset are not added up (QA-BUG-0898 follow-up). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-mdpi")
class BookDetailImeInsetTest {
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

    private fun insets(navBottom: Int, imeBottom: Int) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setVisible(WindowInsetsCompat.Type.navigationBars(), true)
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottom))
            .setVisible(WindowInsetsCompat.Type.ime(), imeBottom > 0)
            .build()
        compose.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(compose.activity.window.decorView, insets) }
        compose.waitForIdle()
    }

    /** Where the page's scroll area ends: the bottom of its tallest scrolling node. */
    private fun scrollAreaBottom(): Dp =
        compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().indices
            .map { compose.onAllNodes(hasScrollAction())[it].getUnclippedBoundsInRoot() }
            .maxByOrNull { (it.bottom - it.top).value }!!.bottom

    private fun show() {
        compose.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(compose.activity.window, false) }
        compose.setContent { ParrotTheme(EmberMode.Night) { Box(Modifier.fillMaxSize()) { bookDetailContent(sampleDetailState()) } } }
        compose.waitForIdle()
    }

    @Test
    fun theNavigationBarAndTheKeyboardAreNotAddedUp() {
        show()
        insets(navBottom = 48, imeBottom = 0)
        assertEquals("no keyboard: the scroll area stops at the screen's bottom (it pads its own end)", 891f - 48f, scrollAreaBottom().value, 0.5f)
        insets(navBottom = 48, imeBottom = 300)
        // The keyboard covers the navigation bar, so the area ends at the keyboard's top: 891 - 300, not 891 - 300 - 48.
        assertEquals("the keyboard replaces the navigation bar's inset", 891f - 300f, scrollAreaBottom().value, 0.5f)
    }
}
