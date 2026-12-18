package com.retro99.reader.ui.reader

import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.reader.ui.tts.TtsChapterPreparationFailure
import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to_short
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to_hours
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to_plain
import resources.translations.reader_tts_prepared_chapter_busy_stop
import resources.translations.reader_tts_prepared_chapter_busy_stop_unknown
import resources.translations.reader_tts_prepared_chapter_busy_sub
import resources.translations.reader_tts_prepared_chapter_busy_sub_hours
import resources.translations.reader_tts_prepared_chapter_busy_sub_plain
import resources.translations.reader_tts_prepared_chapter_busy_sub_short
import resources.translations.reader_tts_prepared_chapter_busy_sub_unknown
import resources.translations.reader_tts_prepared_chapter_busy_title
import resources.translations.reader_tts_prepared_chapter_busy_title_unknown
import resources.translations.reader_tts_prepared_chapter_cancelling_sub
import resources.translations.reader_tts_prepared_chapter_cancelling_title
import resources.translations.reader_tts_prepared_chapter_continue
import resources.translations.reader_tts_prepared_chapter_delete
import resources.translations.reader_tts_prepared_chapter_failed_space_sub
import resources.translations.reader_tts_prepared_chapter_failed_sub
import resources.translations.reader_tts_prepared_chapter_failed_title
import resources.translations.reader_tts_prepared_chapter_idle_sub
import resources.translations.reader_tts_prepared_chapter_idle_sub_hours
import resources.translations.reader_tts_prepared_chapter_idle_sub_plain
import resources.translations.reader_tts_prepared_chapter_idle_sub_short
import resources.translations.reader_tts_prepared_chapter_idle_title
import resources.translations.reader_tts_prepared_chapter_notifications_allow
import resources.translations.reader_tts_prepared_chapter_notifications_sub
import resources.translations.reader_tts_prepared_chapter_notifications_title
import resources.translations.reader_tts_prepared_chapter_partly_sub
import resources.translations.reader_tts_prepared_chapter_partly_title
import resources.translations.reader_tts_prepared_chapter_prepare
import resources.translations.reader_tts_prepared_chapter_preparing_sub
import resources.translations.reader_tts_prepared_chapter_preparing_title
import resources.translations.reader_tts_prepared_chapter_progress
import resources.translations.reader_tts_prepared_chapter_ready_sub
import resources.translations.reader_tts_prepared_chapter_ready_another_sub
import resources.translations.reader_tts_prepared_chapter_ready_title
import resources.translations.reader_tts_prepared_chapter_read_live
import resources.translations.reader_tts_prepared_chapter_reading_live_title
import resources.translations.reader_tts_prepared_chapter_reading_live_sub
import resources.translations.reader_tts_prepared_chapter_use_prepared
import resources.translations.reader_tts_prepared_chapter_partly_another_title
import resources.translations.reader_tts_prepared_chapter_prepare_rest
import resources.translations.reader_tts_prepared_chapter_prepare_again_with
import resources.translations.reader_tts_prepared_chapter_a11y_read_live
import resources.translations.reader_tts_prepared_chapter_a11y_use_prepared
import resources.translations.reader_tts_prepared_chapter_a11y_prepare_rest
import resources.translations.reader_tts_prepared_chapter_a11y_prepare_again_voice
import resources.translations.reader_tts_prepared_chapter_auto_sub
import resources.translations.reader_tts_prepared_chapter_auto_last_night_sub
import resources.translations.reader_tts_prepared_chapter_slow_prepare
import resources.translations.reader_tts_prepared_chapter_slow_sub
import resources.translations.reader_tts_prepared_chapter_slow_title
import resources.translations.reader_tts_prepared_chapter_try_again
import resources.translations.reader_tts_prepared_chapter_voice_pack_download
import resources.translations.reader_tts_prepared_chapter_voice_pack_download_plain
import resources.translations.reader_tts_prepared_chapter_voice_pack_sub
import resources.translations.reader_tts_prepared_chapter_voice_pack_title
import resources.translations.reader_tts_prepared_chapter_voice_terms_review
import resources.translations.reader_tts_prepared_chapter_voice_terms_sub
import resources.translations.reader_tts_prepared_chapter_voice_terms_title

/**
 * Every one of the thirteen states of `design/ember/prepare/PREPARE_PROMPT.md`: its exact
 * string resource and arguments, its icon, and the ordered buttons with the style design
 * decision 2 gives each. The composable only renders this.
 */
class PreparedChapterRowUiTest {

    private fun actions(ui: PreparedChapterRowUi) = ui.buttons.map { it.action }

    private fun styles(ui: PreparedChapterRowUi) = ui.buttons.map { it.style }

    // --- 1. idle --------------------------------------------------------------------

    @Test fun `idle says what preparing gives and what it costs`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.NotPrepared(),
            PreparedChapterRowInputs(estimate = PreparedChapterEstimate(minutes = 10, bytes = 7_100_000)),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_idle_title, ui.title)
        assertEquals(StringRes.reader_tts_prepared_chapter_idle_sub, ui.sub)
        assertEquals(listOf(10, "6.8 MB"), ui.subArgs)
        assertEquals(PreparedChapterIcon.DOWNLOAD, ui.icon)
        assertEquals(listOf(PreparedChapterAction.PREPARE), actions(ui))
        assertEquals(StringRes.reader_tts_prepared_chapter_prepare, ui.buttons.single().label)
        assertEquals(listOf(PreparedChapterButtonStyle.TONAL), styles(ui))
        assertNull(ui.progress)
        assertFalse(ui.isSlow)
    }

    @Test fun `idle under a minute drops the word about rather than saying "about under"`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.NotPrepared(),
            PreparedChapterRowInputs(estimate = PreparedChapterEstimate(minutes = 0, bytes = 120_000)),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_idle_sub_short, ui.sub)
        assertEquals(listOf("120 KB"), ui.subArgs)
    }

    @Test fun `idle over an hour says hours and minutes`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.NotPrepared(),
            PreparedChapterRowInputs(estimate = PreparedChapterEstimate(minutes = 90, bytes = 60_000_000)),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_idle_sub_hours, ui.sub)
        assertEquals(listOf(1, 30, "57 MB"), ui.subArgs)
    }

    @Test fun `idle with no count yet says what it gives and no invented number`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.NotPrepared())
        assertEquals(StringRes.reader_tts_prepared_chapter_idle_sub_plain, ui.sub)
        assertEquals(emptyList(), ui.subArgs)
        assertEquals(listOf(PreparedChapterAction.PREPARE), actions(ui))
    }

    // --- 2. slow ---------------------------------------------------------------------

    @Test fun `slow explains the pauses and asks louder`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.NotPrepared(isSlow = true),
            PreparedChapterRowInputs(estimate = PreparedChapterEstimate(minutes = 10, bytes = 7_100_000)),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_slow_title, ui.title)
        assertEquals(StringRes.reader_tts_prepared_chapter_slow_sub, ui.sub)
        assertEquals(listOf(10, "6.8 MB"), ui.subArgs)
        assertEquals(PreparedChapterIcon.CLOCK, ui.icon)
        assertEquals(StringRes.reader_tts_prepared_chapter_slow_prepare, ui.buttons.single().label)
        assertEquals(listOf(PreparedChapterButtonStyle.TONAL), styles(ui))
        assertTrue(ui.isSlow, "the slow variant outlines the voice card")
    }

    // --- 3. preparing ----------------------------------------------------------------

    @Test fun `preparing says the count alone until a time left is known`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.Preparing(done = 2, total = 300))
        assertEquals(StringRes.reader_tts_prepared_chapter_preparing_title, ui.title)
        assertEquals(StringRes.reader_tts_prepared_chapter_preparing_sub, ui.sub)
        assertEquals(emptyList(), ui.subArgs)
        // The owner removed "working out how long is left…": the count stands alone.
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_ready_to_plain, ui.progressNote)
        assertEquals(listOf(2, 300), ui.progressNoteArgs)
        assertEquals(2f / 300f, ui.progress)
        assertEquals(listOf(PreparedChapterAction.CANCEL), actions(ui))
        assertEquals(listOf(PreparedChapterButtonStyle.OUTLINED), styles(ui))
    }

    @Test fun `preparing adds the time left once it is known`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.Preparing(done = 136, total = 300, remainingMs = 360_000),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_ready_to, ui.progressNote)
        assertEquals(listOf(136, 300, 6), ui.progressNoteArgs)
    }

    @Test fun `preparing says under a minute left near the end`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.Preparing(done = 299, total = 300, remainingMs = 20_000),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_ready_to_short, ui.progressNote)
        assertEquals(listOf(299, 300), ui.progressNoteArgs)
    }

    @Test fun `preparing says hours left on a long chapter`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.Preparing(done = 10, total = 900, remainingMs = 5_400_000),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_ready_to_hours, ui.progressNote)
        assertEquals(listOf(10, 900, 1, 30), ui.progressNoteArgs)
    }

    @Test fun `preparing never shows the cloud line`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.Preparing(done = 2, total = 300))
        assertFalse(ui.showsCloudLine)
    }

    // --- 4. cancelling ----------------------------------------------------------------

    @Test fun `cancelling promises what is done is kept - and offers nothing`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.Cancelling(done = 40, total = 300))
        assertEquals(StringRes.reader_tts_prepared_chapter_cancelling_title, ui.title)
        assertEquals(StringRes.reader_tts_prepared_chapter_cancelling_sub, ui.sub)
        assertEquals(emptyList(), actions(ui))
        assertEquals(40f / 300f, ui.progress)
        assertFalse(ui.showsCloudLine)
    }

    // --- 5. ready ---------------------------------------------------------------------

    @Test fun `ready says it plays without pauses and how much it takes`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.Ready(bytes = 7_100_000))
        assertEquals(StringRes.reader_tts_prepared_chapter_ready_title, ui.title)
        assertEquals(PreparedChapterTitleTone.SUCCESS, ui.titleTone)
        assertEquals(PreparedChapterIcon.HEADPHONES, ui.icon)
        assertEquals(StringRes.reader_tts_prepared_chapter_ready_sub, ui.sub)
        assertEquals(listOf("6.8 MB"), ui.subArgs)
        assertEquals(listOf(PreparedChapterAction.DELETE), actions(ui))
        assertEquals(StringRes.reader_tts_prepared_chapter_delete, ui.buttons.single().label)
        assertEquals(listOf(PreparedChapterButtonStyle.OUTLINED), styles(ui))
        assertTrue(ui.buttons.single().isDestructive)
        // QA-BUG-2328: the Ember destructive button, a coral outline, not accent text.
        assertEquals(PreparedChapterButtonStyle.OUTLINED, ui.buttons.single().style)
        assertTrue(ui.showsCloudLine)
        assertNull(ui.progress)
    }

    @Test fun `automatic ready row distinguishes a last-night completion`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.Ready(bytes = 7_100_000, preparedWhileCharging = true, preparedLastNight = true),
        )

        assertEquals(StringRes.reader_tts_prepared_chapter_auto_last_night_sub, ui.sub)
        assertEquals(listOf("6.8 MB"), ui.subArgs)
    }

    @Test fun `automatic ready row says prepared while charging outside last night`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.Ready(bytes = 7_100_000, preparedWhileCharging = true, preparedLastNight = false),
        )

        assertEquals(StringRes.reader_tts_prepared_chapter_auto_sub, ui.sub)
        assertEquals(emptyList(), ui.subArgs)
    }

    // --- 6. prepared with another voice ------------------------------------------------

    @Test fun `ready with another voice says it plays as prepared and offers live or prepare again`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.ReadyAnotherVoice("F1", "this phone", readLive = false, bytes = 7_100_000),
            PreparedChapterRowInputs(voiceLabel = "System voice"),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_ready_title, ui.title)
        assertEquals(PreparedChapterIcon.HEADPHONES, ui.icon)
        assertEquals(StringRes.reader_tts_prepared_chapter_ready_another_sub, ui.sub)
        assertEquals(listOf("F1", "this phone"), ui.subArgs)
        assertEquals(listOf(PreparedChapterAction.READ_LIVE, PreparedChapterAction.PREPARE_AGAIN), actions(ui))
        assertEquals(StringRes.reader_tts_prepared_chapter_read_live, ui.buttons[0].label)
        assertEquals(listOf("System voice"), ui.buttons[0].labelArgs)
        assertEquals(StringRes.reader_tts_prepared_chapter_a11y_read_live, ui.buttons[0].description)
        assertEquals(listOf("System voice"), ui.buttons[0].descriptionArgs)
        assertEquals(StringRes.reader_tts_prepared_chapter_prepare_again_with, ui.buttons[1].label)
        assertEquals(listOf("System voice"), ui.buttons[1].labelArgs)
        assertEquals(StringRes.reader_tts_prepared_chapter_a11y_prepare_again_voice, ui.buttons[1].description)
        assertEquals(listOf("System voice"), ui.buttons[1].descriptionArgs)
        assertTrue(ui.showsCloudLine)
    }

    @Test fun `the live row can use the saved recording or prepare in the current voice`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.ReadyAnotherVoice("F1", "another device", readLive = true, bytes = 7_100_000),
            PreparedChapterRowInputs(voiceLabel = "System voice"),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_reading_live_title, ui.title)
        assertEquals(listOf("System voice"), ui.titleArgs)
        assertEquals(StringRes.reader_tts_prepared_chapter_reading_live_sub, ui.sub)
        assertEquals(listOf("F1"), ui.subArgs)
        assertEquals(listOf(PreparedChapterAction.USE_PREPARED, PreparedChapterAction.PREPARE_AGAIN), actions(ui))
        assertEquals(StringRes.reader_tts_prepared_chapter_use_prepared, ui.buttons[0].label)
        assertEquals(StringRes.reader_tts_prepared_chapter_a11y_use_prepared, ui.buttons[0].description)
        assertEquals(listOf("F1"), ui.buttons[0].descriptionArgs)
        assertEquals(StringRes.reader_tts_prepared_chapter_prepare_again_with, ui.buttons[1].label)
        assertEquals(listOf("System voice"), ui.buttons[1].labelArgs)
        assertEquals(StringRes.reader_tts_prepared_chapter_a11y_prepare_again_voice, ui.buttons[1].description)
    }

    @Test fun `partial another voice continues with its voice only when that exact voice is installed`() {
        val canContinue = preparedChapterRowUi(
            PreparedChapterRowState.PartlyAnotherVoice(120, 300, "F1", canContinue = true),
            PreparedChapterRowInputs(voiceLabel = "System voice"),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_partly_another_title, canContinue.title)
        assertEquals(listOf("F1"), canContinue.titleArgs)
        assertEquals(StringRes.reader_tts_prepared_chapter_partly_sub, canContinue.sub)
        assertEquals(listOf(120, 300), canContinue.subArgs)
        assertEquals(120f / 300f, canContinue.progress)
        assertEquals(listOf(PreparedChapterAction.PREPARE_REST, PreparedChapterAction.DELETE), actions(canContinue))
        assertEquals(StringRes.reader_tts_prepared_chapter_prepare_rest, canContinue.buttons[0].label)
        assertEquals(listOf("F1"), canContinue.buttons[0].labelArgs)
        assertEquals(StringRes.reader_tts_prepared_chapter_a11y_prepare_rest, canContinue.buttons[0].description)
        assertEquals(listOf("F1"), canContinue.buttons[0].descriptionArgs)

        val prepareAgain = preparedChapterRowUi(
            PreparedChapterRowState.PartlyAnotherVoice(120, 300, "F1", canContinue = false),
            PreparedChapterRowInputs(voiceLabel = "System voice"),
        )
        assertEquals(listOf(PreparedChapterAction.PREPARE_AGAIN, PreparedChapterAction.DELETE), actions(prepareAgain))
        assertEquals(StringRes.reader_tts_prepared_chapter_prepare_again_with, prepareAgain.buttons[0].label)
        assertEquals(listOf("System voice"), prepareAgain.buttons[0].labelArgs)
    }

    // --- 7. partly prepared ------------------------------------------------------------

    @Test fun `partly says where it stopped and that the rest is read live`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.Partly(done = 120, total = 300))
        assertEquals(StringRes.reader_tts_prepared_chapter_partly_title, ui.title)
        assertEquals(StringRes.reader_tts_prepared_chapter_partly_sub, ui.sub)
        assertEquals(listOf(120, 300), ui.subArgs)
        assertEquals(120f / 300f, ui.progress)
        assertEquals(StringRes.reader_tts_prepared_chapter_progress, ui.progressNote)
        assertEquals(listOf(120, 300), ui.progressNoteArgs)
        assertEquals(listOf(PreparedChapterAction.CONTINUE, PreparedChapterAction.DELETE), actions(ui))
        assertEquals(listOf(PreparedChapterButtonStyle.TONAL, PreparedChapterButtonStyle.OUTLINED), styles(ui))
        assertEquals(StringRes.reader_tts_prepared_chapter_continue, ui.buttons[0].label)
        assertTrue(ui.showsCloudLine)
    }

    // --- 8 and 9. the two failures -----------------------------------------------------

    @Test fun `running out of space says how much to free and what was kept`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.Failed(
                reason = TtsChapterPreparationFailure.NOT_ENOUGH_SPACE,
                done = 82,
                shortfallBytes = 40_000_000,
            ),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_failed_title, ui.title)
        assertEquals(PreparedChapterTitleTone.ERROR, ui.titleTone)
        assertEquals(PreparedChapterIcon.ERROR, ui.icon)
        assertEquals(StringRes.reader_tts_prepared_chapter_failed_space_sub, ui.sub)
        assertEquals(listOf("38 MB", 82), ui.subArgs)
        assertEquals(listOf(PreparedChapterAction.RETRY), actions(ui))
        assertEquals(StringRes.reader_tts_prepared_chapter_try_again, ui.buttons.single().label)
        assertEquals(listOf(PreparedChapterButtonStyle.TONAL), styles(ui))
        assertFalse(ui.showsCloudLine)
    }

    @Test fun `any other failure says something went wrong and what was kept`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.Failed(TtsChapterPreparationFailure.SENTENCE_FAILED, done = 82),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_failed_sub, ui.sub)
        assertEquals(listOf(82), ui.subArgs)
        assertEquals(PreparedChapterTitleTone.ERROR, ui.titleTone)
        assertEquals(listOf(PreparedChapterAction.RETRY), actions(ui))
    }

    @Test fun `a failed speech server call names its reason and offers retry`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.Failed(
                TtsChapterPreparationFailure.SENTENCE_FAILED, done = 5, speechFailure = SpeechFailure.TIMEOUT,
            ),
        )

        assertEquals(speechFailureText(SpeechFailure.TIMEOUT), ui.sub)
        assertEquals(emptyList(), ui.subArgs)
        assertEquals(listOf(5), ui.progressNoteArgs)
        assertEquals(listOf(PreparedChapterAction.RETRY), actions(ui))
    }

    // --- 10. another chapter is preparing ----------------------------------------------

    @Test fun `another chapter names its number - its percentage and its time left`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.PreparingAnotherChapter(
                chapterNumber = 4,
                done = 42,
                total = 100,
                remainingMs = 240_000,
            ),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_busy_title, ui.title)
        assertEquals(listOf(4), ui.titleArgs)
        assertEquals(StringRes.reader_tts_prepared_chapter_busy_sub, ui.sub)
        assertEquals(listOf(4, 42, 4), ui.subArgs)
        assertEquals(listOf(PreparedChapterAction.STOP_OTHER_CHAPTER), actions(ui))
        assertEquals(StringRes.reader_tts_prepared_chapter_busy_stop, ui.buttons.single().label)
        assertEquals(listOf(4), ui.buttons.single().labelArgs)
        assertEquals(listOf(PreparedChapterButtonStyle.OUTLINED), styles(ui))
        // The bar belongs to this chapter, and this chapter has nothing prepared.
        assertNull(ui.progress)
        assertFalse(ui.showsCloudLine)
    }

    @Test fun `another chapter with no time left yet says only its percentage`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.PreparingAnotherChapter(chapterNumber = 4, done = 42, total = 100),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_busy_sub_plain, ui.sub)
        assertEquals(listOf(4, 42), ui.subArgs)
    }

    @Test fun `another chapter over an hour away says hours`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.PreparingAnotherChapter(
                chapterNumber = 4,
                done = 1,
                total = 100,
                remainingMs = 5_400_000,
            ),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_busy_sub_hours, ui.sub)
        assertEquals(listOf(4, 1, 1, 30), ui.subArgs)
    }

    @Test fun `another chapter nearly done says under a minute`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.PreparingAnotherChapter(
                chapterNumber = 4,
                done = 99,
                total = 100,
                remainingMs = 10_000,
            ),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_busy_sub_short, ui.sub)
        assertEquals(listOf(4, 99), ui.subArgs)
    }

    @Test fun `a chapter the contents cannot place is still described - without a number`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.PreparingAnotherChapter(
                chapterNumber = null,
                done = 42,
                total = 100,
                remainingMs = 240_000,
            ),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_busy_title_unknown, ui.title)
        assertEquals(emptyList(), ui.titleArgs)
        assertEquals(StringRes.reader_tts_prepared_chapter_busy_sub_unknown, ui.sub)
        assertEquals(listOf(42, 4), ui.subArgs)
        assertEquals(StringRes.reader_tts_prepared_chapter_busy_stop_unknown, ui.buttons.single().label)
        assertEquals(emptyList(), ui.buttons.single().labelArgs)
    }

    @Test fun `the percentage is whole - never a fraction of one`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.PreparingAnotherChapter(chapterNumber = 2, done = 1, total = 300),
        )
        assertEquals(listOf(2, 0), ui.subArgs)
    }

    // --- 11 and 12. the voice cannot prepare --------------------------------------------

    @Test fun `a missing pack names the voice and what downloading it costs`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.VoiceUnusable(needsTerms = false),
            PreparedChapterRowInputs(voiceLabel = "Heart", voicePackBytes = 82_000_000),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_voice_pack_title, ui.title)
        assertEquals(PreparedChapterIcon.WARNING, ui.icon)
        assertEquals(StringRes.reader_tts_prepared_chapter_voice_pack_sub, ui.sub)
        assertEquals(listOf("Heart"), ui.subArgs)
        assertEquals(listOf(PreparedChapterAction.DOWNLOAD_VOICE), actions(ui))
        assertEquals(StringRes.reader_tts_prepared_chapter_voice_pack_download, ui.buttons.single().label)
        assertEquals(listOf("Heart", "78 MB"), ui.buttons.single().labelArgs)
        assertEquals(listOf(PreparedChapterButtonStyle.TONAL), styles(ui))
        assertFalse(ui.showsCloudLine)
    }

    @Test fun `an unknown pack size leaves the size off rather than show a placeholder`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.VoiceUnusable(needsTerms = false),
            PreparedChapterRowInputs(voiceLabel = "Heart"),
        )
        assertEquals(
            StringRes.reader_tts_prepared_chapter_voice_pack_download_plain,
            ui.buttons.single().label,
        )
        assertEquals(listOf("Heart"), ui.buttons.single().labelArgs)
    }

    @Test fun `unaccepted terms ask for them and nothing else`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.VoiceUnusable(needsTerms = true),
            PreparedChapterRowInputs(voiceLabel = "Supertonic"),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_voice_terms_title, ui.title)
        assertEquals(StringRes.reader_tts_prepared_chapter_voice_terms_sub, ui.sub)
        assertEquals(emptyList(), ui.subArgs)
        assertEquals(listOf(PreparedChapterAction.REVIEW_TERMS), actions(ui))
        assertEquals(StringRes.reader_tts_prepared_chapter_voice_terms_review, ui.buttons.single().label)
        assertEquals(listOf(PreparedChapterButtonStyle.TONAL), styles(ui))
    }

    // --- 13. notifications refused -------------------------------------------------------

    @Test fun `a refused notification explains why preparing needs one`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.NotificationsBlocked)
        assertEquals(StringRes.reader_tts_prepared_chapter_notifications_title, ui.title)
        assertEquals(PreparedChapterIcon.WARNING, ui.icon)
        assertEquals(StringRes.reader_tts_prepared_chapter_notifications_sub, ui.sub)
        assertEquals(listOf(PreparedChapterAction.ALLOW_NOTIFICATIONS), actions(ui))
        assertEquals(
            StringRes.reader_tts_prepared_chapter_notifications_allow,
            ui.buttons.single().label,
        )
        assertEquals(listOf(PreparedChapterButtonStyle.TONAL), styles(ui))
        assertFalse(ui.showsCloudLine)
    }

    // --- across the states ----------------------------------------------------------------

    private val everyState = listOf(
        PreparedChapterRowState.NotPrepared(),
        PreparedChapterRowState.NotPrepared(isSlow = true),
        PreparedChapterRowState.Preparing(1, 2),
        PreparedChapterRowState.Cancelling(1, 2),
        PreparedChapterRowState.PreparingAnotherChapter(3, 1, 2),
        PreparedChapterRowState.Ready(1_000),
        PreparedChapterRowState.ReadyAnotherVoice("F1", "this phone", false, 1_000),
        PreparedChapterRowState.PartlyAnotherVoice(1, 2, "F1", true),
        PreparedChapterRowState.Partly(1, 2),
        PreparedChapterRowState.Failed(TtsChapterPreparationFailure.NOT_ENOUGH_SPACE),
        PreparedChapterRowState.Failed(TtsChapterPreparationFailure.SENTENCE_FAILED),
        PreparedChapterRowState.VoiceUnusable(needsTerms = false),
        PreparedChapterRowState.VoiceUnusable(needsTerms = true),
        PreparedChapterRowState.NotificationsBlocked,
    )

    @Test fun `no state offers more than one soft button - because Play is the filled one`() {
        assertEquals(14, everyState.size, "the design has fourteen row states")
        everyState.forEach { state ->
            val ui = preparedChapterRowUi(state, PreparedChapterRowInputs(voiceLabel = "Heart"))
            assertTrue(
                ui.buttons.count { it.style == PreparedChapterButtonStyle.TONAL } <= 1,
                "$state offers more than one soft button",
            )
        }
    }

    @Test fun `settled states carry Parrot Cloud's line and transient states hide it`() {
        assertTrue(preparedChapterRowUi(PreparedChapterRowState.Ready(1_000)).showsCloudLine)
        assertTrue(preparedChapterRowUi(PreparedChapterRowState.ReadyAnotherVoice("F1", "this phone", false, 1_000)).showsCloudLine)
        assertTrue(preparedChapterRowUi(PreparedChapterRowState.Partly(1, 2)).showsCloudLine)
        assertTrue(preparedChapterRowUi(PreparedChapterRowState.PartlyAnotherVoice(1, 2, "F1", true)).showsCloudLine)
        assertTrue(preparedChapterRowUi(PreparedChapterRowState.NotPrepared()).showsCloudLine)
        assertTrue(preparedChapterRowUi(PreparedChapterRowState.NotPrepared(isSlow = true)).showsCloudLine)
        listOf(
            PreparedChapterRowState.Preparing(1, 2),
            PreparedChapterRowState.Cancelling(1, 2),
            PreparedChapterRowState.PreparingAnotherChapter(3, 1, 2),
            PreparedChapterRowState.Failed(TtsChapterPreparationFailure.SENTENCE_FAILED),
            PreparedChapterRowState.VoiceUnusable(needsTerms = false),
            PreparedChapterRowState.NotificationsBlocked,
        ).forEach { state ->
            assertFalse(preparedChapterRowUi(state).showsCloudLine, "$state must not show it")
        }
    }

    @Test fun `the estimate is only ever shown where preparing has not started`() {
        val inputs = PreparedChapterRowInputs(
            estimate = PreparedChapterEstimate(minutes = 12, bytes = 9_000_000),
        )
        assertEquals(
            StringRes.reader_tts_prepared_chapter_ready_sub,
            preparedChapterRowUi(PreparedChapterRowState.Ready(81_000), inputs).sub,
        )
        assertEquals(
            StringRes.reader_tts_prepared_chapter_partly_sub,
            preparedChapterRowUi(PreparedChapterRowState.Partly(1, 2), inputs).sub,
        )
    }

    @Test fun `every button the design gives a label also carries its description`() {
        // A list, not a map: two of these share a state, and a map would silently keep one.
        val described = listOf(
            PreparedChapterRowState.NotPrepared() to PreparedChapterAction.PREPARE,
            PreparedChapterRowState.Preparing(1, 2) to PreparedChapterAction.CANCEL,
            PreparedChapterRowState.Partly(1, 2) to PreparedChapterAction.CONTINUE,
            PreparedChapterRowState.Ready(1_000) to PreparedChapterAction.DELETE,
            PreparedChapterRowState.ReadyAnotherVoice("F1", "this phone", false, 1_000) to PreparedChapterAction.READ_LIVE,
            PreparedChapterRowState.ReadyAnotherVoice("F1", "this phone", true, 1_000) to PreparedChapterAction.USE_PREPARED,
            PreparedChapterRowState.ReadyAnotherVoice("F1", "this phone", false, 1_000) to PreparedChapterAction.PREPARE_AGAIN,
            PreparedChapterRowState.PartlyAnotherVoice(1, 2, "F1", true) to PreparedChapterAction.PREPARE_REST,
            PreparedChapterRowState.PartlyAnotherVoice(1, 2, "F1", false) to PreparedChapterAction.PREPARE_AGAIN,
            PreparedChapterRowState.PreparingAnotherChapter(4, 1, 2) to
                PreparedChapterAction.STOP_OTHER_CHAPTER,
        )
        described.forEach { (state, action) ->
            val button = preparedChapterRowUi(state, PreparedChapterRowInputs(voiceLabel = "System voice"))
                .buttons.first { it.action == action }
            assertTrue(button.description != null, "$action has no accessibility label")
        }
    }

    @Test fun `every state has a title and a sub - so the row is never half drawn`() {
        everyState.forEach { state ->
            val ui = preparedChapterRowUi(state, PreparedChapterRowInputs(voiceLabel = "Heart"))
            assertTrue(ui.titleArgs.size <= 1, "$state passes more arguments than its title takes")
            assertFalse(
                ui.title == StringRes.reader_tts_prepared_chapter_idle_title &&
                    state !is PreparedChapterRowState.NotPrepared,
                "$state fell through to the idle title",
            )
        }
    }
}
