package com.retro99.reader.ui.reader

import com.retro99.base.TimeLeft
import com.retro99.base.timeLeftOf

/**
 * The time left as a person says it, rounded exactly as the estimate before the press is: the
 * estimate before the press and the time left while preparing are the same quantity seen
 * twice, so they are said the same way or the row looks as though it had changed its mind.
 * Null when there is no estimate yet, and then nothing about time is said.
 */
internal fun preparedTimeLeftLabel(remainingMs: Long?): TimeLeft? {
    if (remainingMs == null) return null
    return timeLeftOf(roundedMinutes(remainingMs.coerceAtLeast(0L)))
}
