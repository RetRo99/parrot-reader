package com.retro99.home.ui.navigation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.retryWhen
import kotlin.time.Duration

/** Observed for good: an error goes to [onError], and the flow starts again after [pause]. */
internal fun <T> Flow<T>.retryAfterErrors(pause: Duration, onError: (Throwable) -> Unit): Flow<T> =
    retryWhen { error, _ ->
        if (error is CancellationException) return@retryWhen false
        onError(error)
        delay(pause)
        true
    }
