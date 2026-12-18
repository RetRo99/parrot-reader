package com.retro99.reader.ui.audiobook

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.compose.KoinContext
import org.koin.core.Koin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** QA-BUG-1066: Tab on the audio player reaches Close (its top bar) before the controls. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi")
class AudioPlayerTabOrderTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val koin = Koin().apply { declare<Analytics>(RecordingAnalytics()) }

    private val state = AudioPlayerState(
        bookUuid = "b", bookTitle = "War and Peace", currentPositionMs = 1_800_000L,
        totalDurationMs = 7_200_000L, trackCount = 3, currentTrackIndex = 1,
        trackTitles = listOf("One", "Two", "Three"),
    )
    private val noCallbacks = AudioPlayerCallbacks({}, {}, {}, {}, {}, {}, {}, {}, {})

    @Test
    fun `opening focuses the book title`() {
        rule.setContent { KoinContext(koin) { ParrotTheme(EmberMode.Day) { AudioPlayerScreen(state, noCallbacks) } } }
        rule.waitForIdle()
        val config = rule.onNode(isFocused()).fetchSemanticsNode().config
        val name = (config.getOrNull(SemanticsProperties.ContentDescription) ?: config.getOrNull(SemanticsProperties.Text)?.map { it.text })
            ?.joinToString() ?: "?"
        assertEquals("War and Peace", name)
    }
}
