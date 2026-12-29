package com.retro99.saved.ui.library

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.pageScrollsList
import com.retro99.saved.domain.model.SavedSyncState
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** QA-BUG-3200 and 3201: the wide web Saved page, on a 2000 dp window like the owner's. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w2000dp-h1150dp-mdpi")
class SavedWideWebLayoutTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(content: @Composable () -> Unit) = rule.setContent { ParrotTheme(EmberMode.Day) { content() } }

    @Test
    fun `the signed out banner on a wide window sits inside the content column`() {
        show { SavedSyncStatusLine(SavedSyncState.SignedOut, onSignIn = {}, onRetry = {}, wide = true) }
        val title = rule.onNodeWithText("Sign in to sync across devices").getBoundsInRoot()
        val button = rule.onNodeWithText("Sign in").getBoundsInRoot()
        // The 1200 dp column of a 2000 dp window runs from 400 to 1600.
        assertTrue(title.left >= 400.dp, "the banner starts left of the column: ${title.left}")
        assertTrue(button.right <= 1600.dp, "the banner runs past the column: ${button.right}")
        // A strip: the button is beside the words, not under them.
        assertTrue(button.top < title.bottom, "the button sits under the words: ${button.top} under ${title.bottom}")
    }

    @Test
    fun `the wheel over the empty side margin scrolls the list`() {
        lateinit var state: androidx.compose.foundation.lazy.LazyListState
        show {
            state = rememberLazyListState()
            Box(Modifier.fillMaxSize().pageScrollsList(state)) {
                LazyColumn(Modifier.width(600.dp).fillMaxSize().align(Alignment.Center), state = state) {
                    items((1..60).toList()) { Text("Row $it", Modifier.width(600.dp)) }
                }
            }
        }
        rule.onRoot().performMouseInput { moveTo(Offset(20f, 300f)); scroll(120f) }
        rule.waitForIdle()
        assertTrue(state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 0, "the list did not move")
    }
}
