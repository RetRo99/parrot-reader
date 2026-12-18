package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.isFocused
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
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

/** QA-BUG-0898: Tab on the Book details page reaches the whole top bar (Back, More, favourite) in order before the body's first action (Read). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi")
class BookDetailTabOrderTest {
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
    fun tabReachesTheTopBarBeforeTheBody() {
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded) {
                    Box(Modifier.fillMaxSize()) { bookDetailContent() }
                }
            }
        }
        val order = List(8) { press() }
        // The whole top bar in order (Back, More, the favourite), then the body's first action.
        assertEquals(listOf("Back", "More", "Add to favorites", "Read"), order.take(4))
    }

    /** QA-BUG-1068: on a phone-sized window too, Tab goes through the top bar and then to Read, not past it. */
    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h891dp-mdpi")
    fun tabReachesReadAfterTheTopBarOnAPhone() {
        compose.setContent { ParrotTheme { Box(Modifier.fillMaxSize()) { bookDetailContent() } } }
        val order = List(8) { press() }
        assertEquals(listOf("Back", "More", "Add to favorites", "Read"), order.take(4))
    }

    private fun press(): String {
        compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        compose.waitForIdle()
        val config = compose.onNode(isFocused()).fetchSemanticsNode().config
        return (config.getOrNull(SemanticsProperties.ContentDescription) ?: config.getOrNull(SemanticsProperties.Text)?.map { it.text })
            ?.joinToString() ?: "?"
    }
}
