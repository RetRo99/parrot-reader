package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assert
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.TtsVoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What TalkBack hears from a voice pack card: one heading, a real progress bar, failures spoken. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoicePackCardSemanticsTest {
    init {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val voices = listOf(
        TtsVoice(id = "kokoro:heart", name = "Heart", locale = "en", isNeural = true, isDownloaded = false),
    )

    private fun card(state: PackUiState, choosing: Boolean = false, onReviewTerms: () -> Unit = {}) = rule.setContent {
        ParrotTheme(EmberMode.Day) {
            VoicePackCard(
                voicePackage = NeuralVoicePackage.KOKORO,
                voices = voices,
                state = state,
                hasAcceptedTerms = true,
                selectedVoiceId = null,
                pendingVoiceId = null,
                previewingVoiceKey = null,
                isPreviewPlaying = false,
                isEink = false,
                actions = VoicePackActions({}, onReviewTerms, {}, {}, {}, {}, {}),
                listeningChooser = choosing,
                onVoiceClick = {},
                onPreview = {},
                onStopPreview = {},
            )
        }
    }

    @Test fun packNameReadsOnceAsHeading() {
        card(PackUiState.Downloading(percent = 40, downloadedMb = 32, totalMb = 80))
        rule.onNodeWithContentDescription("Kokoro voice pack, High quality, downloading").assert(isHeading())
        // The name tile's letter and the separate name and quality texts are not extra stops.
        rule.onAllNodesWithText("K").assertCountEquals(0)
        rule.onAllNodesWithText("Kokoro").assertCountEquals(0)
    }

    @Test fun chooserOffersDownloadButPreviewsOnlyInstalledVoices() {
        var terms = 0
        card(PackUiState.TermsRequired(sizeMb = 162), choosing = true, onReviewTerms = { terms++ })
        rule.onNodeWithContentDescription("Preview available after download").assertIsNotEnabled()
        rule.onNodeWithText("Download · 162 MB").performClick()
        assertEquals(1, terms)
    }

    @Test fun downloadProgressIsAProgressBar() {
        card(PackUiState.Downloading(percent = 40, downloadedMb = 32, totalMb = 80))
        rule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0.4f, 0f..1f)),
        ).assertCountEquals(1)
    }

    @Test fun failureIsAnnounced() {
        card(PackUiState.Failed())
        rule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        ).assertCountEquals(1)
    }
}
