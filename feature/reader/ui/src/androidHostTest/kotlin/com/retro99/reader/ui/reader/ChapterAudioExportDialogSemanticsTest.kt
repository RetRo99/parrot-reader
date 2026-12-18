package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import okio.Path.Companion.toPath
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** TalkBack hears the export's progress, its result and its failure without moving focus. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChapterAudioExportDialogSemanticsTest {
    init {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    private fun dialog(state: ChapterAudioExportState) = rule.setContent {
        ParrotTheme(EmberMode.Day) { ChapterAudioExportDialog(state, onCancel = {}, onSave = {}) }
    }

    @Test fun progressTextIsALiveRegion() {
        dialog(ChapterAudioExportState.Rendering("Chapter 1", "Kokoro", completed = 3, total = 10))
        rule.onNodeWithText("3 of 10 sentences").assert(polite)
    }

    // QA-BUG-2316: the same line and bar from the first moment, so the dialog never changes height.
    @Test fun theProgressLineStaysBeforeTheCountIsKnown() {
        dialog(ChapterAudioExportState.Rendering("Chapter 1", "Amy"))
        rule.onNodeWithText("Getting ready…").assert(polite)
    }

    @Test fun voiceIsShownAsAName() {
        assertEquals("English (United States)", exportVoiceLabel("English (United States) · en-US-language - High"))
        assertEquals("Amy", exportVoiceLabel("Amy"))
        assertEquals(0f, exportProgressFraction(0, 0))
        assertEquals(0.4f, exportProgressFraction(4, 10), 0.001f)
        assertEquals(1f, exportProgressFraction(12, 10))
    }

    @Test fun readyTextIsALiveRegion() {
        dialog(ChapterAudioExportState.Ready("Chapter 1", "/cache/chapter-exports/1/Chapter 1.m4a".toPath()))
        rule.onNodeWithText("Your M4A file is ready to save.").assert(polite)
    }

    @Test fun savingAndSavedAreSaidToo() {
        val file = "/cache/chapter-exports/1/Chapter 1.m4a".toPath()
        dialog(ChapterAudioExportState.Ready("Chapter 1", file, saving = true))
        rule.onNodeWithText("Saving the M4A file…").assert(polite)
        rule.onNodeWithText("Save to file").assertIsNotEnabled()
    }

    @Test fun savedIsSaid() {
        dialog(ChapterAudioExportState.Ready("Chapter 1", "/cache/chapter-exports/1/Chapter 1.m4a".toPath(), saved = true))
        rule.onNodeWithText("Saved.").assert(polite)
    }

    @Test fun aPickerThatCouldNotOpenIsSaidAndSaveStaysAvailable() {
        dialog(ChapterAudioExportState.Ready("Chapter 1", "/cache/chapter-exports/1/Chapter 1.m4a".toPath(), saveFailed = true))
        rule.onNodeWithText("Couldn’t save the file. Try again, or choose another folder.").assert(polite)
        rule.onNodeWithText("Save to file").assertIsEnabled()
    }

    @Test fun failureTextIsALiveRegion() {
        dialog(ChapterAudioExportState.Failed)
        rule.onNodeWithText("Couldn’t export this chapter. Try again or choose another voice.").assert(polite)
    }
}
