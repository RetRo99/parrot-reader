package com.retro99.reader.ui.tts

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * RA-26: Cancel in the preparing notification is the queue's Stop, not a bare cancel of the
 * one preparation: the running chapter leaves the queue and charging-time preparation holds
 * until the next charge, exactly as Stop on the queue does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TtsPreparationNotificationCancelTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `the notification's Cancel stops the running chapter like the queue's Stop`() {
        val cancel = TtsChapterPreparationForegroundService.createCancelIntent(context)
        assertEquals(PreparationNotificationCommand.STOP_RUNNING_AND_HOLD, preparationNotificationCommand(cancel.action))
    }

    @Test
    fun `start and stop keep their meaning`() {
        assertEquals(
            PreparationNotificationCommand.START,
            preparationNotificationCommand(TtsChapterPreparationForegroundService.createStartIntent(context).action),
        )
        assertEquals(
            PreparationNotificationCommand.FINISH,
            preparationNotificationCommand(TtsChapterPreparationForegroundService.createStopIntent(context).action),
        )
    }
}
