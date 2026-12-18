package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.testing.textShownInSessionReplay
import okio.Path.Companion.toPath
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/** The chapter audio export dialog opens only from the reader, as a window of its own: it shows no text in a recording, title and buttons included. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChapterAudioExportReplayMaskTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun assertMasked(state: ChapterAudioExportState) {
        rule.setContent { ParrotTheme(EmberMode.Day) { ChapterAudioExportDialog(state, onCancel = {}, onSave = {}) } }
        rule.waitForIdle()
        val roots = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        fun walk(n: SemanticsNode): List<String> =
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.children.flatMap(::walk)
        assertTrue(roots.flatMap(::walk).isNotEmpty(), "the dialog shows some text, or this test proves nothing")
        val clear = roots.flatMap { it.textShownInSessionReplay() }
        assertTrue(clear.isEmpty(), "export dialog text in the clear: $clear")
    }

    @Test fun renderingShowsNoTextInARecording() = assertMasked(ChapterAudioExportState.Rendering("Chapter 3", "Voice", 1, 4))

    @Test fun readyShowsNoTextInARecording() = assertMasked(ChapterAudioExportState.Ready("Chapter 3", "/tmp/c3.m4a".toPath()))

    @Test fun failedShowsNoTextInARecording() = assertMasked(ChapterAudioExportState.Failed)
}
