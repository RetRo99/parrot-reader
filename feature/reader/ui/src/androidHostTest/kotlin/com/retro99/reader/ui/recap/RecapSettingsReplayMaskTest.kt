package com.retro99.reader.ui.recap

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.replay.LocalReplayHidesWindows
import com.retro99.base.ui.testing.textShownInSessionReplay
import com.retro99.reader.domain.recap.RecapSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/** The recap settings are a full-window popup opened from the reader's recap banner: under the reader it shows no text in a recording. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecapSettingsReplayMaskTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val settings = object : RecapSettings {
        override fun observeFeatureAvailable(): Flow<Boolean> = flowOf(true)
        override fun observeSignedIn(): Flow<Boolean> = flowOf(true)
        override fun observeCloudRecapsEnabled(): Flow<Boolean> = flowOf(false)
        override fun observeConsentGiven(): Flow<Boolean> = flowOf(false)
        override suspend fun isCloudRecapsEnabled() = false
        override suspend fun setCloudRecapsEnabled(enabled: Boolean) {}
    }

    @Test
    fun theRecapSettingsPopupShowsNoTextInARecording() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalReplayHidesWindows provides true) { RecapSettingsSheet(onDismiss = {}, settings = settings) }
            }
        }
        rule.waitForIdle()
        val roots = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        fun walk(n: SemanticsNode): List<String> =
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.children.flatMap(::walk)
        assertTrue(roots.flatMap(::walk).isNotEmpty(), "the popup shows some text, or this test proves nothing")
        val clear = roots.flatMap { it.textShownInSessionReplay() }
        assertTrue(clear.isEmpty(), "recap settings text in the clear: $clear")
    }
}
