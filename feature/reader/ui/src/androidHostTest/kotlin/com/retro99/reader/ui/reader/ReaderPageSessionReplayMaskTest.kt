package com.retro99.reader.ui.reader

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The reader page is the book's text, and the owner's rule is that a session recording never shows it
 * (2026-11-15; 2026-11-18: no text or image is recorded anywhere). This pins that the page, and each screen that shows the
 * book's text, still carries the mask; the Compose mask itself is tested in base-ui and saved-ui.
 *
 * The two screen-root pins stay source checks on purpose (round 4): ReaderScreen needs a ReaderViewModel (58 constructor
 * parameters) and AudiobookPlayerScreen a Koin AudiobookPlayerViewModel (25), so rendering them costs more than the pin guards.
 * What each mask hides is rendered in base-ui (WindowsReplayMaskTest, ClearedSemanticsReplayMaskTest) and in the sheets' tests.
 */
class ReaderPageSessionReplayMaskTest {
    private fun source(path: String) = File("src/$path").readText()

    // Owner, 2026-11-18 (replacing "reader only, controls stay visible"): the reading page is never recorded, so
    // the whole reader screen is covered: the page, its toolbar, the audio-only view and every panel in it.
    @Test
    fun theWholeReaderScreenIsMasked() {
        val screen = source("commonMain/kotlin/com/retro99/reader/ui/reader/ReaderScreen.kt")
        assertTrue(Regex("""BaseScreen\(\s*(//[^\n]*\s*)*modifier = modifier\.noSessionReplay\(\)""").containsMatchIn(screen), "ReaderScreen root")
    }

    @Test
    fun theAudiobookPlayerScreenIsMasked() {
        val player = source("commonMain/kotlin/com/retro99/reader/ui/audiobook/AudiobookPlayerScreen.kt")
        assertTrue("Modifier.noSessionReplay()" in player, "AudiobookPlayerScreen")
    }

    @Test
    fun theEpubReaderPageIsMaskedInComposeAndTheAndroidViewIsTagged() {
        assertTrue("modifier.noSessionReplay()" in source("commonMain/kotlin/com/retro99/reader/ui/reader/EpubReaderView.kt"))
        val android = source("androidMain/kotlin/com/retro99/reader/ui/reader/EpubReaderView.android.kt")
        assertTrue("tag = SESSION_REPLAY_NO_CAPTURE_TAG" in android && "SESSION_REPLAY_NO_CAPTURE_TAG = \"ph-no-capture\"" in android)
    }

    @Test
    fun theWebReaderPagesCarryTheClassPostHogJsBlanks() {
        val web = File("../../../web/app/src/wasmJsMain/resources")
        assertTrue("container.className = \"parrot-reader-page ph-no-capture\"" in File(web, "reader-glue.mjs").readText(), "reader-glue.mjs")
        assertTrue("host.className = \"parrot-reader-page parrot-pdf ph-no-capture\"" in File(web, "pdf-glue.mjs").readText(), "pdf-glue.mjs")
    }

    @Test
    fun searchResultsSentencesXRayAndAskAnswersAreMasked() {
        listOf(
            "reader/ReaderSearchSheet.kt" to "Row(Modifier.noSessionReplay()",
            "reader/saved/ReaderSavedUi.kt" to "Column(Modifier.noSessionReplay()",
            "ask/AskSheet.kt" to "Modifier.noSessionReplay().fillMaxWidth().heightIn(max = 440.dp)",
        ).forEach { (file, mask) ->
            assertTrue(mask in source("commonMain/kotlin/com/retro99/reader/ui/$file"), file)
        }
        val sentenceSheet = source("commonMain/kotlin/com/retro99/reader/ui/reader/saved/SentenceSheet.kt")
        val resultContent = File("../../saved/ui/src/commonMain/kotlin/com/retro99/saved/ui/selection/SelectionResultContent.kt").readText()
        assertTrue("TranslationResultBlock(" in sentenceSheet && "Column(Modifier.noSessionReplay()" in resultContent)
    }

    // Sheets and dialogs are windows of their own (PostHog records them): the reader and the audiobook player switch on the
    // mask every sheet and dialog opened from them carries (base-ui's LocalReplayHidesWindows, read by EmberBottomSheet and EmberDialog).
    @Test
    fun theReaderAndThePlayerSwitchOnTheMaskForEverySheetAndDialog() {
        assertTrue("LocalReplayHidesWindows provides true" in source("commonMain/kotlin/com/retro99/reader/ui/reader/ReaderScreen.kt"), "ReaderScreen")
        assertTrue("LocalReplayHidesWindows provides true" in source("commonMain/kotlin/com/retro99/reader/ui/audiobook/AudiobookPlayerScreen.kt"), "AudiobookPlayerScreen")
    }
}
