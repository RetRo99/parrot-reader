package com.retro99.books.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertTextContains
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import android.content.ComponentName
import androidx.activity.ComponentActivity
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What TalkBack gets from Book details: section headings and facts read whole. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookDetailAccessibilityTest {
    // Library modules have no manifest entry for ComponentActivity: register it before the rule starts it.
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
    fun aboutIsAHeadingAndEachFactIsOneStop() {
        rule.setContent { ParrotTheme(EmberMode.Night) { bookDetailContent() } }
        rule.onAllNodes(isHeading() and hasText("ABOUT")).assertCountEquals(1)
        // Merged: the label node also carries its value.
        rule.onNodeWithText("Edition published").assertTextContains("1813", substring = true)
    }
}
