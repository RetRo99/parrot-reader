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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * QA-BUG-2410: sign-in and availability are each unknown, no or yes. A message shows only once the facts it
 * needs are known, whichever answers first, and the last state shows the right one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecapSettingsMessageOrderTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val signedIn = MutableSharedFlow<Boolean>(replay = 1)
    private val allowed = MutableSharedFlow<Boolean?>(replay = 1)

    private val settings = object : RecapSettings {
        override fun observeFeatureAvailability(): Flow<Boolean?> = allowed
        override fun observeSignedIn(): Flow<Boolean> = signedIn
        override fun observeCloudRecapsEnabled(): Flow<Boolean> = flowOf(false)
        override fun observeConsentGiven(): Flow<Boolean> = flowOf(false)
        override suspend fun isCloudRecapsEnabled() = false
        override suspend fun setCloudRecapsEnabled(enabled: Boolean) {}
    }

    private fun open() {
        rule.setContent { ParrotTheme(EmberMode.Day) { RecapSettingsSheet(onDismiss = {}, settings = settings) } }
        rule.waitForIdle()
    }

    private fun shown(): List<String> {
        fun walk(n: SemanticsNode): List<String> =
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.children.flatMap(::walk)
        return rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap(::walk)
    }

    /** What the page says right now: the settings, the sign-in message, the unavailable message (any mix). */
    private fun state(): Set<String> = buildSet {
        val all = shown()
        if (all.any { it == "Recap my reading sessions" }) add("settings")
        if (all.any { it.contains("Sign in to Parrot Cloud") }) add("sign-in")
        if (all.any { it.contains("not available for this account") }) add("unavailable")
    }

    @Test
    fun nothingKnownShowsNoMessage() {
        open()
        assertEquals(emptySet(), state())
    }

    @Test
    fun availableBeforeSignInAnswersShowsNoSignInMessageThenTheSettings() {
        open()
        allowed.tryEmit(true)
        rule.waitForIdle()
        assertEquals(setOf("settings"), state(), "sign-in message flashed before sign-in was known")
        signedIn.tryEmit(true)
        rule.waitForIdle()
        assertEquals(setOf("settings"), state())
    }

    @Test
    fun notAvailableBeforeSignInAnswersShowsNoMessageThenUnavailable() {
        open()
        allowed.tryEmit(false)
        rule.waitForIdle()
        assertEquals(emptySet(), state())
        signedIn.tryEmit(true)
        rule.waitForIdle()
        assertEquals(setOf("unavailable"), state())
    }

    @Test
    fun signedInBeforeAvailabilityAnswersShowsNoMessageThenTheSettings() {
        open()
        signedIn.tryEmit(true)
        rule.waitForIdle()
        assertEquals(emptySet(), state())
        allowed.tryEmit(true)
        rule.waitForIdle()
        assertEquals(setOf("settings"), state())
    }

    @Test
    fun signedOutEndsOnTheSignInMessageWhicheverAnswersFirst() {
        open()
        signedIn.tryEmit(false)
        rule.waitForIdle()
        assertEquals(emptySet(), state())
        allowed.tryEmit(false)
        rule.waitForIdle()
        assertEquals(setOf("sign-in"), state())
    }

    @Test
    fun signedOutWithAVerifiedAccountKeepsTheSettingsAndAddsTheSignInHint() {
        open()
        allowed.tryEmit(true)
        signedIn.tryEmit(false)
        rule.waitForIdle()
        assertEquals(setOf("settings", "sign-in"), state())
    }

    @Test
    fun theMessageRuleIsTheSameForEveryCombination() {
        val none = RecapSettingsMessage.None
        assertEquals(none, recapSettingsMessage(signedIn = null, allowed = null))
        assertEquals(none, recapSettingsMessage(signedIn = true, allowed = null))
        assertEquals(none, recapSettingsMessage(signedIn = false, allowed = null))
        assertEquals(none, recapSettingsMessage(signedIn = null, allowed = false))
        assertEquals(none, recapSettingsMessage(signedIn = null, allowed = true))
        assertEquals(RecapSettingsMessage.Unavailable, recapSettingsMessage(signedIn = true, allowed = false))
        assertEquals(RecapSettingsMessage.SignedOut, recapSettingsMessage(signedIn = false, allowed = false))
        assertEquals(RecapSettingsMessage.SignedOut, recapSettingsMessage(signedIn = false, allowed = true))
        assertEquals(none, recapSettingsMessage(signedIn = true, allowed = true))
    }
}
