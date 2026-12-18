package com.retro99.parrot.android

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * RA-3 (b): runs [block] with a flow that is true while the phone's thermal status is
 * moderate or worse. Before Android 10 there is no thermal status, and the phone is never hot.
 */
internal suspend fun <T> withThermalHeat(context: Context, block: suspend (StateFlow<Boolean>) -> T): T {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return block(MutableStateFlow(false))
    val power = context.getSystemService(PowerManager::class.java) ?: return block(MutableStateFlow(false))
    val hot = MutableStateFlow(power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE)
    Log.i(TAG, "Thermal status ${power.currentThermalStatus} at the start of a slice")
    val listener = PowerManager.OnThermalStatusChangedListener { status ->
        Log.i(TAG, "Thermal status changed to $status")
        hot.value = status >= PowerManager.THERMAL_STATUS_MODERATE
    }
    power.addThermalStatusListener(ContextCompat.getMainExecutor(context), listener)
    return try {
        block(hot)
    } finally {
        power.removeThermalStatusListener(listener)
    }
}

private const val TAG = "TtsAutoPrepareThermal"
