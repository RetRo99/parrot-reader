package com.retro99.base

/** One-shot "the library shelf is on screen" signal; Android turns it into `reportFullyDrawn()` for start-up measurements. */
object StartupSignals {
    private var processHadActivity = false
    private var onLibraryShown: (() -> Unit)? = null

    /** True once the shelf was drawn in this process; background work that competes with start-up waits for it. */
    @kotlin.concurrent.Volatile var shelfDrawn = false
        private set

    /**
     * Arms [listener] only for the process's first Activity creation (a cold start). A recreate or a
     * later Activity in the same process (warm start) is not armed. Returns whether it was armed.
     */
    fun armForColdStart(listener: () -> Unit): Boolean {
        if (processHadActivity) return false
        processHadActivity = true
        onLibraryShown = listener
        return true
    }

    fun libraryShown() {
        shelfDrawn = true
        val listener = onLibraryShown ?: return
        onLibraryShown = null
        listener()
    }

    /** For tests: forget that the process had an Activity. */
    internal fun resetForTest() {
        processHadActivity = false
        onLibraryShown = null
        shelfDrawn = false
    }
}

/**
 * How much longer neural auto-prepare must wait so it does not compete with app start (QA-BUG-0397: a
 * WorkManager job revives the process and a launch then lands on it while the CPU is busy): none once
 * the shelf is drawn, else until [maxHoldMs] after process start, so a job nobody opens the app for still runs.
 */
fun autoPrepareHoldMs(shelfDrawn: Boolean, processAgeMs: Long, maxHoldMs: Long = 15_000L): Long =
    if (shelfDrawn) 0L else (maxHoldMs - processAgeMs).coerceIn(0L, maxHoldMs)
