package com.retro99.dropbox.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalColumnAlignment
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.SiteColumnAlignment
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** On wide web the title stays on the site column and the body centres under it (owner, 2026-11-03). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1440dp-h900dp-mdpi")
class DropboxConnectLayoutTest {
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
    fun `the title sits on the site column and the body centres in the window`() {
        compose.setContent {
            // SiteFrame's column: 1200 plus 24 each side (mdpi, so px = dp), 96..1344 in this window.
            CompositionLocalProvider(LocalColumnAlignment provides SiteColumnAlignment(1248)) {
                ParrotTheme(EmberMode.Night) {
                    DropboxConnectContent(DropboxConnectState(DropboxConnectStep.Explain), {}, {}, {}, {}, {}, {})
                }
            }
        }
        val title = compose.onNodeWithText("Connect Dropbox").getUnclippedBoundsInRoot()
        val button = compose.onNode(hasText("Continue to Dropbox") and hasClickAction()).getUnclippedBoundsInRoot()
        assertEquals("Title starts on the column", true, title.left.value in 96f..200f)
        assertEquals(720f, (button.left.value + button.right.value) / 2, 1f)
    }
}
