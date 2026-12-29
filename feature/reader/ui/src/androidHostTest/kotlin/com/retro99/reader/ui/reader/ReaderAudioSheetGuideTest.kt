package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.GuideEvents
import com.retro99.base.ui.compose.LocalGuideEvents
import com.retro99.base.ui.compose.LocalTipAnchors
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.TipAnchors
import com.retro99.base.ui.compose.WindowWidthClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Listening panel is the player: it carries the guide's player anchors and tells the guide what the person does there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h820dp-port-xxhdpi")
class ReaderAudioSheetGuideTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private class Recorder : GuideEvents {
        val events = mutableListOf<String>()
        val playing = mutableListOf<Boolean>()
        val slots = mutableListOf<String>()
        var showInlineTip = false
        @Composable override fun inlinePlayerTipShowing() = showInlineTip
        @Composable override fun InlinePlayerTip() { Text("Change how fast Parrot reads.") }
        override fun event(name: String) { events += name }
        override fun voiceReady(ready: Boolean) = Unit
        override fun playing(playing: Boolean) { this.playing += playing }
        override fun willTeach(id: String) = false
        @Composable override fun HintSlot(id: String) { slots += id }
    }

    private val guide = Recorder()
    private val anchors = TipAnchors()
    private var actionLog = mutableListOf<String>()

    private val actions = AudioSheetActions(
        onDismiss = {}, onStop = { actionLog += "stop" }, onPlayPause = { actionLog += "play" }, onSeek = {}, onSkipBack = { actionLog += "back" }, onSkipForward = {},
        onPreviousChapter = {}, onNextChapter = {}, onSpeed = {}, onRate = {}, onPitch = {},
        onChangeVoice = { actionLog += "voice" }, onSelectSource = {}, onAudioOnly = {}, onStartSleepTimer = {},
        onCancelSleepTimer = {}, onPrepareChapter = {}, onCancelChapterPreparation = {},
        onDeletePreparedChapter = {},
    )

    private fun sheet(narration: Boolean = false, playing: Boolean = false, sentence: Int = 3) = AudioSheetUi(
        isNarration = narration, chapterLabel = "Arrival", isPlaying = playing, hasStarted = true, isLoading = false,
        positionMs = 60_000, totalMs = 600_000, sentencePosition = TtsSentencePosition(sentence, 30),
        speed = 1f, rate = 1f, pitch = 1f, voice = null, isVoicePreparing = false, preparationProgress = null,
        voiceDownloadFailed = false, sleepRemainingMs = null, isAudioOnly = false, isEink = false,
    )

    private var ui by mutableStateOf(sheet())

    private fun show() = rule.setContent {
        CompositionLocalProvider(
            LocalGuideEvents provides guide,
            LocalTipAnchors provides anchors,
            LocalWindowWidthClass provides WindowWidthClass.Compact,
        ) {
            ParrotTheme(EmberMode.Day) { ReaderAudioSheet(ui, false, false, actions) }
        }
    }

    @Test fun opening_the_panel_says_the_player_opened_and_whether_it_plays() {
        show(); rule.waitForIdle()
        assertEquals(listOf("enter:player"), guide.events)
        assertEquals(false, guide.playing.last())
    }

    @Test fun the_play_back_speed_voice_and_sleep_controls_carry_their_anchors() {
        show(); rule.waitForIdle()
        listOf("play", "back", "speed", "voice", "sleep").forEach { assertTrue("$it anchor", it in anchors.ids) }
    }

    @Test fun narration_has_no_back_one_sentence_anchor() {
        ui = sheet(narration = true)
        show(); rule.waitForIdle()
        assertFalse("back" in anchors.ids)
        assertTrue("play" in anchors.ids)
    }

    @Test fun the_follow_line_has_its_slot_in_the_panel() {
        show(); rule.waitForIdle()
        assertTrue("pl-follow" in guide.slots)
    }

    @Test fun starting_and_pausing_and_each_new_sentence_are_heard() {
        show(); rule.waitForIdle()
        guide.events.clear()
        ui = sheet(playing = true, sentence = 3); rule.waitForIdle()
        ui = sheet(playing = true, sentence = 4); rule.waitForIdle()
        ui = sheet(playing = false, sentence = 4); rule.waitForIdle()
        assertEquals(listOf("play", "sentence", "pause"), guide.events)
    }

    @Test fun pause_stays_visible_and_works_while_a_compact_tip_and_changing_sentence_are_shown() {
        guide.showInlineTip = true
        ui = sheet(playing = true).copy(listeningPreview = ListeningPreview(voiceExcerpt = "A short sentence."))
        show()
        val pause = rule.onNode(hasContentDescription("Pause"))
        val tip = rule.onNode(hasText("Change how fast Parrot reads."))
        val pauseBefore = pause.getBoundsInRoot()
        assertTrue(pauseBefore.bottom <= tip.getBoundsInRoot().top)
        ui = ui.copy(listeningPreview = ListeningPreview(voiceExcerpt = "A much longer sentence ".repeat(20)))
        rule.waitForIdle()
        assertEquals(pauseBefore, pause.getBoundsInRoot())
        pause.performTouchInput { click() }
        assertEquals(listOf("play"), actionLog)
    }

    @Test
    @Config(qualifiers = "w320dp-h690dp-port-xxhdpi")
    fun stop_can_scroll_into_view_without_moving_pause_during_a_compact_tip() {
        guide.showInlineTip = true
        ui = sheet(playing = true).copy(listeningPreview = ListeningPreview(voiceExcerpt = "A reading preview."))
        show()
        val pause = rule.onNode(hasContentDescription("Pause"))
        val before = pause.getBoundsInRoot()
        val stop = rule.onNode(hasText("Stop listening"))
        stop.performScrollTo().assertIsDisplayed()
        assertEquals(before, pause.getBoundsInRoot())
        rule.onNode(hasText("Change how fast Parrot reads.")).assertExists()
        stop.performTouchInput { click() }
        assertEquals(listOf("stop"), actionLog)
    }

    @Test
    @Config(qualifiers = "w1280dp-h900dp-land-xhdpi")
    fun the_persistent_reader_toolbar_anchors_the_listen_tip_to_its_button() {
        rule.setContent {
            CompositionLocalProvider(LocalTipAnchors provides anchors) {
                ParrotTheme(EmberMode.Day) {
                    ReaderWideTopBar(
                        bookTitle = "Frankenstein",
                        chapterTitle = "Letter I",
                        isBookmarked = false,
                        onBack = {},
                        onBookmark = {},
                        onContents = {},
                        onSearch = {},
                        onListen = { actionLog += "listen" },
                        onDisplay = {},
                        onFullScreen = {},
                        firstJourney = true,
                    )
                }
            }
        }
        rule.waitForIdle()
        assertTrue("Listen carries its tip anchor", "listen" in anchors.ids)
        rule.onNode(hasText("Listen")).performClick()
        assertEquals(listOf("listen"), actionLog)
    }

    @Test fun back_voice_and_speed_taps_are_heard() {
        show(); rule.waitForIdle()
        guide.events.clear()
        rule.onNode(hasContentDescription("Previous sentence")).performClick()
        rule.onNode(hasText("Change")).performScrollTo().performClick()
        assertEquals(listOf("back", "voice"), guide.events)
        assertEquals(listOf("back", "voice"), actionLog)
    }
}
