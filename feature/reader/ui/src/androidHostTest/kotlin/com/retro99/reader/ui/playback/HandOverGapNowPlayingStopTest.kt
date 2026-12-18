package com.retro99.reader.ui.playback

import com.retro99.reader.ui.navigator.HandOverGapStopReaderOpenStressTest
import com.retro99.reader.ui.tts.HandOverGapStopStressTest
import com.retro99.reader.ui.tts.TtsReadAloudEngine

/** The real [AndroidNowPlayingProvider.stop] (the call behind the mini-player's X) over the real engine, in the closed-reader gap sweep. */
class HandOverGapNowPlayingStopTest : HandOverGapStopStressTest() {
    override fun miniPlayerStop(engine: TtsReadAloudEngine) = realMiniPlayerStop(engine)
}

/** The same, with the reader open. */
class HandOverGapNowPlayingStopReaderOpenTest : HandOverGapStopReaderOpenStressTest() {
    override fun miniPlayerStop(engine: TtsReadAloudEngine) = realMiniPlayerStop(engine)
}

private fun realMiniPlayerStop(engine: TtsReadAloudEngine) {
    AndroidNowPlayingProvider(MediaPlaybackController(), EngineReadAloudPlayback(engine)).stop()
}
