package com.retro99.reader.ui.tts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi

/**
 * After a model is let go of, collects the Kotlin heap now instead of at the collector's own pace, so what the model held (its voices,
 * its pronunciation lexicons) leaves the footprint with it. Simulator: Kokoro closed at 229 MB, 155 MB after this (QA-BUG-0264).
 */
@OptIn(NativeRuntimeApi::class)
internal fun collectAfterRelease() = GC.collect()

/**
 * The one place a release asks for that collection (QA-BUG-0264): only when a model was loaded, and on a background dispatcher, started
 * after the release itself, which the memory guard calls under its admission lock and a caller may call on the main thread.
 */
class ReleaseCollector(
    private val collect: () -> Unit = ::collectAfterRelease,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    fun afterRelease(wasLoaded: Boolean) {
        if (wasLoaded) scope.launch { collect() }
    }
}
