package com.retro99.cloudaccount.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/**
 * QA-BUG-3902: a Google sign-in finished by a restarted process (its code exchanged by restoreSession) has no
 * screen waiting for it. When that exchange fails, this keeps one flag until the account screen shows the
 * failure; [consume] clears it, so the message appears once.
 */
object InterruptedGoogleSignInNotice {
    private val failed = MutableStateFlow(false)

    /** Emits while a failure waits; the collector calls [consume] after showing it. */
    val failures: Flow<Unit> = failed.filter { it }.map { }

    fun consume() {
        failed.value = false
    }

    /** Runs [exchange] for a code left by a dead process; a failure is kept, a success clears an older one. */
    suspend fun exchange(code: String?, exchange: suspend (String) -> Unit, onFailure: (Exception) -> Unit = {}) {
        if (code == null) return
        try {
            exchange(code)
            consume()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            onFailure(exception)
            failed.value = true
        }
    }
}
