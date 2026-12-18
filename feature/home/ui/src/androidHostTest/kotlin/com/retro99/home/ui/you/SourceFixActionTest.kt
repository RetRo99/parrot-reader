package com.retro99.home.ui.you

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.StatusLine
import com.retro99.settings.ui.sources.SourceState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SourceFixActionTest {
    @get:Rule(order = 0) val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun `each integration fix opens its own destination`() {
        val clicked = mutableListOf<SourceDestination>()
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                Column {
                    for (key in listOf("cloud", "dropbox", "koreader", "readwise")) {
                        StatusLine(integrationSourceLine(key, IntegrationSourceUi(SourceState.NotSetUp)), onAction = { clicked += it })
                    }
                }
            }
        }
        repeat(4) { compose.onAllNodesWithText("Connect")[it].performClick() }
        assertEquals(listOf(SourceDestination.Cloud, SourceDestination.Dropbox, SourceDestination.Koreader, SourceDestination.Readwise), clicked)
    }
}
