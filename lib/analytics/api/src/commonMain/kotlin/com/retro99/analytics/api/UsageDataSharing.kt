package com.retro99.analytics.api

import kotlinx.coroutines.flow.StateFlow

/** Settings' "Share usage data and crash reports": Firebase Analytics and Crashlytics together. */
interface UsageDataSharing {
    /** False where Parrot sends no usage data (the web): no switch and no question. */
    val isAvailable: Boolean

    /** The switch: the saved answer, else on. */
    val enabled: StateFlow<Boolean>

    fun setEnabled(enabled: Boolean)
}
