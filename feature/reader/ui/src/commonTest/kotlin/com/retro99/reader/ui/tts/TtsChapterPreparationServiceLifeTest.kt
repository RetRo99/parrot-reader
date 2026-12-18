package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * When the preparation's foreground service may stop.
 *
 * Found on the Samsung: the service used to stop the moment the preparation state was
 * anything but Running, and with a queue in front of the work that is the state at the
 * instant the service starts — the queue has only just been handed the job. The service
 * went away before the work began, Android logged "Stop FGS timeout" because nothing had
 * posted a notification, and the chapter was never prepared.
 *
 * So "nothing is running" is not the question. The question is whether there is anything
 * left for the service to keep alive.
 */
class TtsChapterPreparationServiceLifeTest {

    private val running = TtsChapterPreparationState.Running("c6.xhtml", done = 1, total = 10)

    @Test fun `a running preparation keeps the service alive`() {
        assertFalse(chapterPreparationServiceShouldStop(running, hasQueuedWork = false))
        assertFalse(chapterPreparationServiceShouldStop(running, hasQueuedWork = true))
    }

    @Test fun `the manual foreground service stops rather than owning Worker preparation`() {
        assertTrue(chapterPreparationServiceShouldStop(running.copy(isAutomatic = true), hasQueuedWork = false))
    }

    @Test fun `work waiting in the queue keeps the service alive before anything runs`() {
        // The case the Samsung found: the job is queued, the runner has not claimed it yet,
        // and the service must not conclude that there is nothing to do.
        assertFalse(chapterPreparationServiceShouldStop(TtsChapterPreparationState.Idle, hasQueuedWork = true))
    }

    @Test fun `an empty queue and nothing running stops the service`() {
        assertTrue(chapterPreparationServiceShouldStop(TtsChapterPreparationState.Idle, hasQueuedWork = false))
    }

    @Test fun `a finished chapter with more in the queue keeps the service alive`() {
        assertFalse(
            chapterPreparationServiceShouldStop(
                TtsChapterPreparationState.Completed("c6.xhtml"),
                hasQueuedWork = true,
            ),
        )
    }

    @Test fun `a finished chapter with an empty queue stops the service`() {
        assertTrue(
            chapterPreparationServiceShouldStop(
                TtsChapterPreparationState.Completed("c6.xhtml"),
                hasQueuedWork = false,
            ),
        )
    }

    @Test fun `a cancelled or failed chapter with nothing left stops the service`() {
        assertTrue(
            chapterPreparationServiceShouldStop(
                TtsChapterPreparationState.Cancelled("c6.xhtml"),
                hasQueuedWork = false,
            ),
        )
        assertTrue(
            chapterPreparationServiceShouldStop(
                TtsChapterPreparationState.Failed("c6.xhtml", TtsChapterPreparationFailure.SENTENCE_FAILED),
                hasQueuedWork = false,
            ),
        )
    }

    @Test fun `a cancelling chapter is still running - so the service stays`() {
        assertFalse(
            chapterPreparationServiceShouldStop(running.copy(isCancelling = true), hasQueuedWork = false),
        )
    }
}
