package com.retro99.reader.ui.tts

import android.os.SystemClock
import com.retro99.base.AppInitializer
import com.retro99.base.buildconfig.BuildConfig
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Turns [TtsTrace] on in debug builds only; a release build leaves it off. */
@Single(binds = [AppInitializer::class])
class TtsTraceInitializer(@Provided private val buildConfig: BuildConfig) : AppInitializer {
    override fun initialize() {
        TtsTrace.clock = SystemClock::elapsedRealtime
        TtsTrace.enabled = buildConfig.isDebug
    }
}
