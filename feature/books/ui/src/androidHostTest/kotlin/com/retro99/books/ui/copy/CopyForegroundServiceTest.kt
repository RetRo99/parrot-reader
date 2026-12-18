package com.retro99.books.ui.copy

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import com.retro99.books.domain.copy.CopyJob
import com.retro99.books.domain.copy.CopyJobQueue
import com.retro99.books.domain.copy.CopyJobState
import com.retro99.books.domain.copy.CopyRequest
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** R2c F1, Android side: the copy service is foreground while the queue has a copy, and gone after. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CopyForegroundServiceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val queue = CopyJobQueue(AndroidCopyKeepAlive(lazyOf(RuntimeEnvironment.getApplication()))).apply { setInFront(true) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Before
    fun koin() {
        startKoin { modules(module { single { queue } }) }
    }

    @After
    fun noKoin() {
        stopKoin()
    }

    private fun job(title: String, target: CopySource = CopySource.Storyteller) = CopyJob(
        jobId = title,
        request = CopyRequest(
            source = CopyKey(CopySource.Library, title),
            sourceServerId = "parrot-cloud",
            sourceFilePath = "",
            mediaType = "ebook",
            title = title,
            sizeBytes = null,
            localProfileId = "p",
            target = target,
            targetServerId = "st-1",
        ),
        state = CopyJobState.Queued,
        createdAt = "t",
        updatedAt = "t",
    )

    /** A copy that never ends fails the test with the queue's state (QA-BUG-0463: it used to hang the whole test JVM). */
    private fun joinWithin(copy: kotlinx.coroutines.Job) = runBlocking {
        try {
            withTimeout(30_000) { copy.join() }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("copy never ended: pending=${queue.pending.value.map { it.title }} held=${queue.held.first()} active=${copy.isActive} cancelled=${copy.isCancelled}", e)
        }
    }

    private fun idleUntil(condition: () -> Boolean) = runBlocking {
        withTimeout(5_000) {
            while (true) {
                shadowOf(Looper.getMainLooper()).idle()
                if (condition()) break
                kotlinx.coroutines.delay(10)
            }
        }
    }

    @Test
    fun `a queued copy starts the service, which shows Copying to Storyteller and goes when the copy ends`() {
        val gate = CompletableDeferred<Unit>()
        val running = queue.launch(scope, job("Pride and Prejudice")) { gate.await() }

        val started = shadowOf(app).nextStartedService
        assertEquals(CopyForegroundService::class.java.name, started.component?.className)
        val controller = Robolectric.buildService(CopyForegroundService::class.java, started).create().startCommand(0, 1)
        val service = shadowOf(controller.get())
        val shown = service.lastForegroundNotification
        assertEquals("Copying to Storyteller", shown.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Pride and Prejudice", shown.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        assertTrue(shown.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertFalse(service.isStoppedBySelf)

        gate.complete(Unit)
        joinWithin(running)
        idleUntil { service.isStoppedBySelf }

        assertTrue(service.isForegroundStopped)
        assertNull(notifications.getNotification(CopyForegroundService.NOTIFICATION_ID), "no notification left")
    }

    @Test
    fun `a second copy queued behind the first keeps the service and its notification names the next one`() {
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val running = queue.launch(scope, job("First")) { first.await() }
        queue.launch(scope, job("Second", CopySource.Library)) { second.await() }
        val controller = Robolectric.buildService(CopyForegroundService::class.java, shadowOf(app).nextStartedService)
            .create().startCommand(0, 1)
        assertNull(shadowOf(app).nextStartedService, "asked once")
        val service = shadowOf(controller.get())

        first.complete(Unit)
        joinWithin(running)
        idleUntil { notifications.getNotification(CopyForegroundService.NOTIFICATION_ID)?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString() == "Second" }

        assertFalse(service.isStoppedBySelf)
        assertEquals(
            "Copying to Parrot Cloud",
            notifications.getNotification(CopyForegroundService.NOTIFICATION_ID).extras.getString(Notification.EXTRA_TITLE),
        )

        second.complete(Unit)
        idleUntil { service.isStoppedBySelf }
        assertNull(notifications.getNotification(CopyForegroundService.NOTIFICATION_ID))
    }

    @Test
    fun `a start that arrives after the copies ended goes foreground and stops at once`() {
        joinWithin(queue.launch(scope, job("Quick")) {})

        val controller = Robolectric.buildService(CopyForegroundService::class.java, Intent(app, CopyForegroundService::class.java))
            .create().startCommand(0, 1)

        val service = shadowOf(controller.get())
        assertTrue(service.isStoppedBySelf)
        assertTrue(service.isForegroundStopped)
    }

    @Test
    fun `a startForeground Android refuses does not crash and holds the copies until Parrot is next in front`() {
        val runs = AtomicInteger()
        val gate = CompletableDeferred<Unit>()
        val copy = queue.launch(scope, job("Held")) { runs.incrementAndGet(); gate.await() }
        idleUntil { runs.get() == 1 }
        val controller = Robolectric.buildService(CopyForegroundService::class.java, shadowOf(app).nextStartedService).create()
        val service = shadowOf(controller.get())
        // What Android 12+ throws when the app may no longer start a foreground service.
        service.setThrowInStartForeground(ForegroundServiceStartNotAllowedException("startForeground() not allowed"))

        val crash = runCatching { controller.startCommand(0, 1) }.exceptionOrNull()

        assertNull(crash, "no crash")
        assertTrue(service.isStoppedBySelf, "the service stops")
        idleUntil { runBlocking { queue.held.first() } == setOf("Held") }
        assertTrue(queue.pending.value.isEmpty(), "nothing runs without the keep-alive")
        assertTrue(copy.isActive, "the copy is held, not ended")

        queue.setInFront(false)
        queue.setInFront(true)
        idleUntil { runs.get() == 2 }

        assertEquals(CopyForegroundService::class.java.name, shadowOf(app).nextStartedService?.component?.className, "asked again")
        assertEquals(emptySet(), runBlocking { queue.held.first() })
        gate.complete(Unit)
        joinWithin(copy)
    }
}
