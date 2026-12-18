package com.retro99.reader.ui.tts

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.koin.core.annotation.Single

/**
 * Whether the platform has stopped the running chapter for now (design D2). Only iPhone
 * pauses: iOS stops the work when Parrot leaves the screen and gives it back on return or
 * while charging. Android's foreground service never pauses, so it stays [NONE] there.
 */
enum class PreparationPause {
    NONE,

    /** iOS stopped the work; the job is kept on disk and goes on by itself later. */
    PAUSED,

    /** Back in the foreground (or the BG task started), until the first new sentence is saved. */
    RESUMING,
}

/** App-wide: the iPhone keep-alive writes it; the row, the queue sheet and the Settings count read it. */
@Single
class PreparationPauseState {
    private val mutable = MutableStateFlow(PreparationPause.NONE)
    val pause: StateFlow<PreparationPause> = mutable.asStateFlow()

    fun set(pause: PreparationPause) {
        mutable.value = pause
    }
}
