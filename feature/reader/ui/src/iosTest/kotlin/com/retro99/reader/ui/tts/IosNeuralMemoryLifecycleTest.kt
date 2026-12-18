package com.retro99.reader.ui.tts

import platform.Foundation.NSDate
import platform.Foundation.dateByAddingTimeInterval
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSRunLoop
import platform.Foundation.runUntilDate
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationDidReceiveMemoryWarningNotification
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * iOS's own notifications reach the guard: a memory warning or leaving the app lets an idle model go,
 * and a model that is reading aloud or preparing stays (so audio in the background is not cut).
 * The test thread is the main thread, so the run loop is spun for the handlers' main-queue hop.
 */
class IosNeuralMemoryLifecycleTest {

    private class Probe : NeuralMemoryProbe {
        override fun availableBytes(): Long? = null
        override fun footprintBytes(): Long? = 100L * 1024 * 1024
    }

    private var busy = false
    private var loaded = true
    private var releases = 0

    private val guard = NeuralMemoryGuard(Probe(), isReading = { busy }).also {
        it.register(NeuralVoicePackage.KOKORO, isLoaded = { loaded }) {
            releases++
            loaded = false
        }
    }

    init {
        IosNeuralMemoryLifecycle(guard).initialize()
    }

    private fun post(name: String?) {
        NSNotificationCenter.defaultCenter.postNotificationName(name!!, null)
        // The handler hops to the main queue and then launches a coroutine on Dispatchers.Main.
        repeat(20) { NSRunLoop.mainRunLoop.runUntilDate(NSDate().dateByAddingTimeInterval(0.05)) }
    }

    @Test
    fun aMemoryWarningReleasesAnIdleModel() {
        post(UIApplicationDidReceiveMemoryWarningNotification)
        assertEquals(1, releases)
    }

    @Test
    fun leavingTheAppReleasesAnIdleModel() {
        post(UIApplicationDidEnterBackgroundNotification)
        assertEquals(1, releases)
    }

    @Test
    fun readingAloudInTheBackgroundIsNotCut() {
        busy = true
        post(UIApplicationDidEnterBackgroundNotification)
        post(UIApplicationDidReceiveMemoryWarningNotification)
        assertEquals(0, releases)
        assertEquals(true, loaded)
    }
}
