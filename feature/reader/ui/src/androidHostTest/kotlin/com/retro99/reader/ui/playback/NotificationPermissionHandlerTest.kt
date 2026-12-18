package com.retro99.reader.ui.playback

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** RA-27: read aloud started with no Parrot screen open (headset, lock screen, notification). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationPermissionHandlerTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `with no screen open a granted permission counts as granted`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        assertTrue(NotificationPermissionHandler(app).hasPermission(), "no Activity read as permission denied")
    }

    @Test
    fun `refused with no screen open, the next Parrot screen asks for it`() = runTest {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val handler = NotificationPermissionHandler(app)

        assertFalse(handler.ensurePermission())

        val screen = Robolectric.buildActivity(ComponentActivity::class.java).create()
        handler.register(screen.get())
        screen.start().resume()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            listOf(Manifest.permission.POST_NOTIFICATIONS),
            shadowOf(screen.get()).lastRequestedPermission?.requestedPermissions?.toList(),
            "the next screen did not ask for the permission",
        )
    }

    /** RA-27 review: after Home or with the screen locked the screen is stopped but still registered. */
    @Test
    fun `a stopped screen does not ask, and asks once it is back`() = runTest {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val handler = NotificationPermissionHandler(app)
        val screen = Robolectric.buildActivity(ComponentActivity::class.java).create()
        handler.register(screen.get())
        screen.start().resume().pause().stop()

        assertFalse(handler.ensurePermission())

        assertEquals(0L, testScheduler.currentTime, "Play waited for a dialog a stopped screen cannot show")
        assertNull(shadowOf(screen.get()).lastRequestedPermission, "a stopped screen asked for the permission")
        screen.restart().start().resume()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(
            listOf(Manifest.permission.POST_NOTIFICATIONS),
            shadowOf(screen.get()).lastRequestedPermission?.requestedPermissions?.toList(),
            "the screen did not ask once it was back",
        )
    }

    /** Review: the remembered ask's refusal shows in the Listen sheet, as any other refusal does. */
    @Test
    fun `refusing the remembered ask updates the denial state`() = runTest {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val handler = NotificationPermissionHandler(app)
        assertFalse(handler.ensurePermission())

        val screen = Robolectric.buildActivity(ComponentActivity::class.java).create()
        handler.register(screen.get())
        screen.start().resume()
        shadowOf(Looper.getMainLooper()).idle()
        val request = shadowOf(screen.get()).lastRequestedPermission!!
        @Suppress("DEPRECATION")
        screen.get().onRequestPermissionsResult(
            request.requestCode,
            request.requestedPermissions,
            intArrayOf(PackageManager.PERMISSION_DENIED),
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertNotEquals<PermissionDenialState>(
            PermissionDenialState.None,
            handler.denialState.value,
            "a refused remembered ask left the sheet saying notifications are allowed",
        )
    }

    /** Round 2: two Plays while the dialog is up ask once; the second starts no ask of its own. */
    @Test
    fun `a Play while the ask is showing starts no second ask`() = runTest {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val handler = NotificationPermissionHandler(app)
        val screen = Robolectric.buildActivity(ComponentActivity::class.java).create()
        handler.register(screen.get())
        screen.start().resume()

        val first = async { handler.ensurePermission() }
        runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        val request = shadowOf(screen.get()).lastRequestedPermission!!
        val second = async { handler.ensurePermission() }
        runCurrent()
        @Suppress("DEPRECATION")
        screen.get().onRequestPermissionsResult(
            request.requestCode,
            request.requestedPermissions,
            intArrayOf(PackageManager.PERMISSION_DENIED),
        )
        shadowOf(Looper.getMainLooper()).idle()
        advanceUntilIdle()
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(first.await())
        assertFalse(second.await())
        assertSame(request, shadowOf(screen.get()).lastRequestedPermission, "a second Play queued a second dialog")
    }
}
