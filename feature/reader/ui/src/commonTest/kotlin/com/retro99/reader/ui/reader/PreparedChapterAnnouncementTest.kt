package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsChapterPreparationFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The design's accessibility rule: "Progress announced at 25% steps: 'Preparing, <pct>';
 * on finish 'Chapter ready'." A chapter has hundreds of sentences, so announcing every one
 * would make a screen reader unusable; four announcements is the point of the rule.
 */
class PreparedChapterAnnouncementTest {

    private fun preparing(done: Int, total: Int = 100) =
        preparedChapterAnnouncement(PreparedChapterRowState.Preparing(done, total))

    @Test fun `the start announces nothing above zero`() {
        assertEquals(PreparedChapterAnnouncement.Progress(0), preparing(0))
    }

    @Test fun `a quarter through`() {
        assertEquals(PreparedChapterAnnouncement.Progress(25), preparing(25))
    }

    @Test fun `half way`() {
        assertEquals(PreparedChapterAnnouncement.Progress(50), preparing(50))
    }

    @Test fun `three quarters`() {
        assertEquals(PreparedChapterAnnouncement.Progress(75), preparing(75))
    }

    @Test fun `between the steps it keeps the step it has passed`() {
        // Not a new announcement: the live region only speaks when the text changes, and
        // this text is the same as at 25%.
        assertEquals(PreparedChapterAnnouncement.Progress(25), preparing(26))
        assertEquals(PreparedChapterAnnouncement.Progress(25), preparing(49))
        assertEquals(PreparedChapterAnnouncement.Progress(50), preparing(51))
        assertEquals(PreparedChapterAnnouncement.Progress(75), preparing(99))
    }

    @Test fun `a long chapter still only ever announces four steps`() {
        val announced = (0..300).map { done -> preparing(done, total = 300) }.distinct()
        assertEquals(
            listOf(
                PreparedChapterAnnouncement.Progress(0),
                PreparedChapterAnnouncement.Progress(25),
                PreparedChapterAnnouncement.Progress(50),
                PreparedChapterAnnouncement.Progress(75),
                PreparedChapterAnnouncement.Progress(100),
            ),
            announced,
        )
    }

    @Test fun `an empty chapter does not divide by zero`() {
        assertEquals(PreparedChapterAnnouncement.Progress(0), preparing(0, total = 0))
    }

    @Test fun `ready announces that - and only that`() {
        assertEquals(
            PreparedChapterAnnouncement.Ready,
            preparedChapterAnnouncement(PreparedChapterRowState.Ready(1_000)),
        )
    }

    @Test fun `states that are not progress announce nothing`() {
        listOf(
            PreparedChapterRowState.NotPrepared(),
            PreparedChapterRowState.NotPrepared(isSlow = true),
            PreparedChapterRowState.Cancelling(1, 2),
            PreparedChapterRowState.PreparingAnotherChapter(3, 1, 2),
            PreparedChapterRowState.ReadyAnotherVoice("F1", "this phone", false, 1_000),
            PreparedChapterRowState.PartlyAnotherVoice(1, 2, "F1", true),
            PreparedChapterRowState.Partly(1, 2),
            PreparedChapterRowState.Failed(TtsChapterPreparationFailure.SENTENCE_FAILED),
            PreparedChapterRowState.VoiceUnusable(needsTerms = false),
            PreparedChapterRowState.NotificationsBlocked,
        ).forEach { state ->
            assertNull(preparedChapterAnnouncement(state), "$state should say nothing")
        }
    }
}
