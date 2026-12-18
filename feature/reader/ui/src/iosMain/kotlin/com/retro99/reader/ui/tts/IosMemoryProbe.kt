@file:OptIn(ExperimentalForeignApi::class)

package com.retro99.reader.ui.tts

import com.retro99.iosmemory.parrot_available_memory
import com.retro99.iosmemory.parrot_phys_footprint
import kotlinx.cinterop.ExperimentalForeignApi
import com.retro99.base.AppInitializer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.annotation.Single
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSUserDefaults
import kotlin.experimental.ExperimentalNativeApi
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIApplicationDidReceiveMemoryWarningNotification

/** iPhone's memory numbers: os_proc_available_memory and task_vm_info's phys_footprint (what jetsam counts). */
internal object IosMemoryProbe : NeuralMemoryProbe {
    // The simulator has no per-app limit: os_proc_available_memory says 0 there, which is not "none left".
    private val isSimulator = NSProcessInfo.processInfo.environment["SIMULATOR_DEVICE_NAME"] != null

    override fun availableBytes(): Long? {
        debugAvailableBytes()?.let { return it }
        val bytes = parrot_available_memory().toLong()
        return if (isSimulator && bytes == 0L) null else bytes
    }

    /** Debug builds only: `-ParrotAvailableMemoryMB 100` makes the guard see that much free memory (to force the low-memory path). */
    @OptIn(ExperimentalNativeApi::class)
    private fun debugAvailableBytes(): Long? {
        if (!Platform.isDebugBinary) return null
        return NSUserDefaults.standardUserDefaults.stringForKey("ParrotAvailableMemoryMB")?.toLongOrNull()?.let { it * 1024 * 1024 }
    }

    override fun footprintBytes(): Long? = parrot_phys_footprint().toLong().takeIf { it > 0 }
}

/**
 * Tells the [NeuralMemoryGuard] when iOS warns about memory or the app leaves the screen. Started
 * at app start with the other initializers; the guard decides what to let go of (never a model that
 * is reading aloud or preparing, so audio in the background carries on).
 */
@Single(binds = [AppInitializer::class])
class IosNeuralMemoryLifecycle(private val guard: NeuralMemoryGuard) : AppInitializer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun initialize() {
        val center = NSNotificationCenter.defaultCenter
        center.addObserverForName(UIApplicationDidReceiveMemoryWarningNotification, null, NSOperationQueue.mainQueue) { _ ->
            scope.launch { guard.onPressure(NeuralVoiceMemoryPolicy.Pressure.MEMORY_WARNING) }
        }
        center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) { _ ->
            // The flag at once, here: a fast round trip must not leave it set by a handler that runs after the app came back.
            val epoch = guard.enteredBackground()
            scope.launch { guard.onBackgrounded(epoch) }
        }
        center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, NSOperationQueue.mainQueue) { _ -> guard.onForeground() }
    }
}
