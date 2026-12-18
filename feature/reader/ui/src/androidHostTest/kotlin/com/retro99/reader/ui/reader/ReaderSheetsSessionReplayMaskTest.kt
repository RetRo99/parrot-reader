package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.replay.LocalReplayHidesWindows
import com.retro99.base.ui.testing.textShownInSessionReplay
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.model.TocItemUiModel
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/**
 * A sheet is a window of its own and PostHog records it. ReaderScreen switches on LocalReplayHidesWindows; every sheet opened
 * from the reader (here the contents sheet and the audio sheet) then shows no text in a recording, its title and buttons included.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderSheetsSessionReplayMaskTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun textInTheClear(): List<String> =
        rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { it.textShownInSessionReplay() }

    @Test
    fun theContentsSheetShowsNoTextInARecording() {
        val state = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book", tableOfContents = listOf(TocItemUiModel("c1.xhtml", "Chapter of Secret Arrival")))
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalReplayHidesWindows provides true) {
                    ReaderContentsSheet(state = state, onChapterClick = {}, onSaved = {}, onToggleGroup = {}, onDismiss = {})
                }
            }
        }
        val clear = textInTheClear()
        assertTrue(clear.isEmpty(), "contents sheet text in the clear: $clear")
    }

    @Test
    fun theAudioSheetShowsNoTextInARecording() {
        val actions = AudioSheetActions(
            onDismiss = {}, onStop = {}, onPlayPause = {}, onSeek = {}, onSkipBack = {}, onSkipForward = {},
            onPreviousChapter = {}, onNextChapter = {}, onSpeed = {}, onRate = {}, onPitch = {},
            onChangeVoice = {}, onSelectSource = {}, onAudioOnly = {}, onStartSleepTimer = {},
            onCancelSleepTimer = {},
        )
        val ui = AudioSheetUi(
            isNarration = false, chapterLabel = "Chapter 1", isAwayFromVoice = false, isPlaying = true, isLoading = false,
            positionMs = 0, totalMs = null, sentencePosition = null, speed = 1f, rate = 1f, pitch = 1f, voice = null,
            isVoicePreparing = false, preparationProgress = null, voiceDownloadFailed = false, sleepRemainingMs = null,
            isAudioOnly = false, isEink = false,
        )
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalReplayHidesWindows provides true) { ReaderAudioSheet(ui, false, false, actions) }
            }
        }
        val clear = textInTheClear()
        assertTrue(clear.isEmpty(), "audio sheet text in the clear: $clear")
    }
}
