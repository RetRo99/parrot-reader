package com.retro99.cloudaccount.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Deletes of a book's prepared audio, run where leaving the screen does not stop them half way
 * (the app-wide scope pattern of `ParrotCloudCopyJobs`). A screen opened again reads [running].
 */
@Single
class CloudPreparedAudioDeletes(
    @Provided private val repository: CloudPreparedAudioRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val mutableRunning = MutableStateFlow<Set<String>>(emptySet())

    /** Cloud book ids whose delete is running. */
    val running: StateFlow<Set<String>> = mutableRunning.asStateFlow()

    /** Starts [book]'s delete; the result is the caller's to wait for, or not. */
    fun delete(book: CloudPreparedAudioBook): Deferred<Unit> {
        mutableRunning.update { it + book.cloudBookId }
        return scope.async {
            try {
                repository.deleteBookAudio(book)
            } finally {
                mutableRunning.update { it - book.cloudBookId }
            }
        }
    }
}
