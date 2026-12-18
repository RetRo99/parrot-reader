package com.retro99.reader.ui.reader

import com.retro99.base.result.AppError
import kotlinx.coroutines.CancellationException

/**
 * Runs the Reader's open. Cancellation still cancels; any other exception (a raw database or
 * file error that a read threw instead of returning) goes to [onUnexpected], so the Reader shows
 * its error and Retry. Rethrowing it inside viewModelScope closed the app (QA-BUG-0025/0097).
 */
internal suspend fun runReaderOpen(
    onCancelled: () -> Unit,
    onUnexpected: (AppError) -> Unit,
    open: suspend () -> Unit,
) {
    try {
        open()
    } catch (exception: CancellationException) {
        onCancelled()
        throw exception
    } catch (exception: Exception) {
        onUnexpected(AppError.UnknownError(exception))
    }
}
