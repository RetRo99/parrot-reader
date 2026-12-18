package com.retro99.reader.ui.tts

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import com.retro99.base.service.DataSyncForegroundService
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * J2: the keep-alive every Parrot data-sync service shares (downloads, voices, chapter preparation,
 * copies). Android 15+ crashes an app whose dataSync service is still running a few seconds after
 * onTimeout; before J2 only the copy service stopped there.
 */
@RunWith(RobolectricTestRunner::class)
// Android 15 calls onTimeout; the 34 runtime is what host tests have, and the call is made by hand.
@Config(sdk = [34])
class DataSyncForegroundServiceTest {
    class Probe : DataSyncForegroundService() {
        override val notificationId = 2999
        var timedOut = false
        var started: Boolean? = null

        override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
            createChannel("probe", "Probe")
            started = startForegroundDataSync(Notification.Builder(this, "probe").setContentTitle("Working").build())
            return START_NOT_STICKY
        }

        override fun onDataSyncTimeout() {
            timedOut = true
        }
    }

    private val app get() = RuntimeEnvironment.getApplication()

    @Test
    fun `the day's dataSync time running out stops the service and takes its notification down`() {
        val controller = Robolectric.buildService(Probe::class.java, Intent(app, Probe::class.java)).create().startCommand(0, 1)
        val service = shadowOf(controller.get())
        assertEquals(true, controller.get().started)
        assertEquals(2999, service.lastForegroundNotificationId)
        assertFalse(service.isStoppedBySelf)

        controller.get().onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

        assertTrue(controller.get().timedOut, "the service stops its own work first")
        assertTrue(service.isStoppedBySelf)
        assertTrue(service.isForegroundStopped)
        assertNull(shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(2999))
    }

    @Test
    fun `a start Android refuses does not crash and the service stops`() {
        val controller = Robolectric.buildService(Probe::class.java, Intent(app, Probe::class.java)).create()
        val service = shadowOf(controller.get())
        service.setThrowInStartForeground(ForegroundServiceStartNotAllowedException("Time limit already exhausted"))

        controller.startCommand(0, 1)

        assertEquals(false, controller.get().started)
        assertTrue(service.isStoppedBySelf)
    }
}
