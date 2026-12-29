package com.retro99.cloudaccount.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Whether Parrot Cloud takes book files and prepared audio at all ("sync only" mode when
 * it does not). The server holds the flag (`app_settings.cloud_book_storage_enabled`) and
 * enforces it; the app only reads it so it can stop offering what the server would refuse.
 *
 * Off is the safe answer: [enabled] is false until a read says true, and false again when
 * the account is signed out or a read fails (offline, error).
 */
interface CloudBookStorage {
    val enabled: StateFlow<Boolean>

    /** Reads the flag again. Never throws except for cancellation. */
    suspend fun refresh()
}

/** The server's reason for refusing an upload while book storage is off. Final: no retry, no message. */
const val CLOUD_BOOK_STORAGE_OFF = "cloud_book_storage_off"

/** The reading and the fail-closed rule; the Supabase read itself is [readFlag]. */
class CloudBookStorageState(
    private val readFlag: suspend () -> Boolean?,
    private val isSignedIn: suspend () -> Boolean,
) : CloudBookStorage {
    private val state = MutableStateFlow(false)

    override val enabled: StateFlow<Boolean> = state.asStateFlow()

    // Atomic counter plus a lock around check-and-write: refreshes may run on different threads.
    private val started = MutableStateFlow(0)
    private val writeLock = Mutex()

    override suspend fun refresh() {
        val mine = started.updateAndGet { it + 1 }
        val result = if (!isSignedIn()) {
            false
        } else {
            try {
                readFlag() == true
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                false
            }
        }
        // A refresh that started later has the newer answer; drop this stale one.
        writeLock.withLock { if (mine == started.value) state.value = result }
    }
}
