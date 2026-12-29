package com.retro99.reader.ui.tts

import android.content.Context
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import java.io.File
import com.retro99.base.AppInitializer
import com.retro99.base.buildconfig.BuildConfig
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Turns [TtsTrace] on in debug builds only; a release build leaves it off. */
@Single(binds = [AppInitializer::class])
class TtsTraceInitializer(
    @Provided private val buildConfig: BuildConfig,
    @Provided private val context: Context,
) : AppInitializer {
    override fun initialize() {
        TtsTrace.clock = SystemClock::elapsedRealtime
        TtsTrace.enabled = buildConfig.isDebug
        if (!buildConfig.isDebug) return
        TtsTrace.threadCpuMs = { Debug.threadCpuTimeNanos() / 1_000_000 }
        TtsTrace.processCpuMs = Process::getElapsedCpuTime
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        TtsTrace.thermalStatus = { power.currentThermalStatus }
        TtsTrace.environment = {
            fun read(path: String) = runCatching { File(path).readText().trim().replace('\n', '|').replace(" ", "") }.getOrDefault("?")
            val tid = Process.myTid()
            "interactive=${power.isInteractive};cpuset=${read("/proc/self/task/$tid/cpuset")};cgroup=${read("/proc/self/task/$tid/cgroup").takeLast(60)};max4=${read("/sys/devices/system/cpu/cpu4/cpufreq/scaling_max_freq")}"
        }
        val noSave = File(context.filesDir, "debug-no-live-save")
        TtsTrace.liveSaveOff = { noSave.exists() }
    }
}
