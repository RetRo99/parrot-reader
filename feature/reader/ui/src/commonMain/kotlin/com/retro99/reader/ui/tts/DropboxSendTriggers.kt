package com.retro99.reader.ui.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * When the Dropbox sender sweeps: at app start with sharing already on (read straight from the switch, not
 * from a flow's first value), and whenever sharing turns on or widens to mobile data.
 * There is no network-became-unmetered observer in the app (the gate is polled), so a sweep skipped for
 * Wi-Fi waits for the next trigger.
 */
internal class DropboxSendTriggers(
    private val sendEnabled: () -> Boolean,
    private val changes: Flow<Pair<Boolean, Boolean>>,
    private val resume: () -> Unit,
    private val sweep: suspend () -> Unit,
    private val onError: (Exception) -> Unit = {},
) {
    fun start(scope: CoroutineScope) {
        scope.launch { if (sendEnabled()) run(resumeFirst = false) }
        scope.launch {
            // The first value is the state at start, which the launch above already handled.
            changes.drop(1).collect { (on, _) ->
                // Turning the switch off and on is the user fixing what paused sending.
                if (on) run(resumeFirst = true)
            }
        }
    }

    private suspend fun run(resumeFirst: Boolean) {
        try {
            if (resumeFirst) resume()
            sweep()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            onError(error)
        }
    }
}
