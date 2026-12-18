package com.retro99.reader.ui.tts

/**
 * Everything that must let go of the voice when it is deleted, in one place so the person's delete and a delete that
 * arrives from another phone cannot differ.
 */
internal class OwnVoiceCleanup(
    private val forgetVoice: () -> Unit,
    private val releaseEngine: suspend () -> Unit,
    private val removeFromQueue: suspend () -> Unit,
    private val deleteDerived: () -> Unit,
) {
    /** Stops everything that uses the voice first, then [deleteSample] (a delete from the cloud has already done it), then what was made from it. */
    suspend fun run(deleteSample: () -> Unit = {}) {
        forgetVoice()
        releaseEngine()
        runCatching { removeFromQueue() }
        deleteSample()
        deleteDerived()
    }
}
