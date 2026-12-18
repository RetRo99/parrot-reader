package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** RA-35: a voice that is not downloaded exposes that state to TalkBack. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceRowNotDownloadedTest {
    init {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val radioRow = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    private fun row(available: Boolean) = rule.setContent {
        ParrotTheme(EmberMode.Day) {
            VoiceRow(
                title = "Heart",
                caption = "American English",
                selected = false,
                available = available,
                isEink = false,
                isPreviewing = false,
                isPreviewPlaying = false,
                onSelect = {},
                onPreview = {},
                onStopPreview = {},
            )
        }
    }

    @Test fun notDownloadedVoiceReadsTheLabelWithTheRow() {
        row(available = false)
        val notDownloaded = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not downloaded")
        rule.onAllNodes(radioRow and hasText("Heart") and hasText("American English") and notDownloaded)
            .assertCountEquals(1)
        rule.onAllNodes(hasText("Not downloaded", substring = true), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun downloadedVoiceHasNoLabel() {
        row(available = true)
        rule.onAllNodes(radioRow and hasText("American English")).assertCountEquals(1)
        rule.onAllNodes(hasText("Not downloaded", substring = true), useUnmergedTree = true).assertCountEquals(0)
    }
}
