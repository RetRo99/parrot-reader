package com.retro99.reader.ui.recap

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.domain.recap.RecapSettings
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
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

/** QA-BUG-2410: signed out, the recap settings page was blank (no title, no way back, no words). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecapSettingsUnavailableTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val signedOut = object : RecapSettings {
        override fun observeFeatureAvailable(): Flow<Boolean> = flowOf(false)
        override fun observeSignedIn(): Flow<Boolean> = flowOf(false)
        override fun observeCloudRecapsEnabled(): Flow<Boolean> = flowOf(false)
        override fun observeConsentGiven(): Flow<Boolean> = flowOf(false)
        override suspend fun isCloudRecapsEnabled() = false
        override suspend fun setCloudRecapsEnabled(enabled: Boolean) {}
    }

    @Test
    fun signedOutTheRecapPageShowsATitleABackArrowAndASignInMessage() {
        rule.setContent { ParrotTheme(EmberMode.Day) { RecapSettingsSheet(onDismiss = {}, settings = signedOut) } }
        rule.waitForIdle()
        fun walk(n: SemanticsNode): List<String> =
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + n.children.flatMap(::walk)
        val shown = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap(::walk)
        assertTrue("Recaps" in shown, "title missing: $shown")
        assertTrue("Back" in shown, "back arrow missing: $shown")
        assertTrue(shown.any { it.contains("Sign in to Parrot Cloud") }, "message missing: $shown")
        assertTrue("Loading…" !in shown, "loading status still visible: $shown")
    }

    /** QA-BUG-2410: before the flows answer, nobody is told to sign in. */
    @Test
    fun beforeTheFlowsAnswerTheSheetShowsLoadingWithoutASignInMessage() {
        val unknown = object : RecapSettings by signedOut {
            override fun observeFeatureAvailable(): Flow<Boolean> = flow { awaitCancellation() }
            override fun observeSignedIn(): Flow<Boolean> = flow { awaitCancellation() }
        }
        rule.setContent { ParrotTheme(EmberMode.Day) { RecapSettingsSheet(onDismiss = {}, settings = unknown) } }
        rule.waitForIdle()
        fun walk(n: SemanticsNode): List<String> =
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.children.flatMap(::walk)
        val shown = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap(::walk)
        assertTrue("Loading…" in shown, "loading status missing: $shown")
        assertTrue(shown.none { it.contains("Sign in to Parrot Cloud") }, "sign-in message flashed: $shown")
    }
}
