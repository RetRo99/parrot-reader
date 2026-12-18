package com.retro99.books.ui.series

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The wide-web search pill is 40dp tall, but its clear "×" must still be a 48dp touch target. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi")
class SeriesSearchClearTargetTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the clear control has a 48dp touch target`() {
        compose.setContent { ParrotTheme { SeriesSearch(placeholder = "Search series", onQuery = {}, compact = true) } }
        compose.onNodeWithText("Search series").performTextInput("ring")
        val clear = compose.onNodeWithContentDescription("Clear search")
        clear.assertWidthIsAtLeast(48.dp)
        clear.assertHeightIsAtLeast(48.dp)
    }
}
