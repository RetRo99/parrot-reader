package com.retro99.reader.ui.tts

import com.retro99.reader.ui.tts.NeuralVoiceMemoryPolicy.LoadVerdict
import com.retro99.reader.ui.tts.NeuralVoiceMemoryPolicy.Pressure
import com.retro99.reader.ui.tts.NeuralVoiceMemoryPolicy.PressureVerdict
import kotlin.test.Test
import kotlin.test.assertEquals

class NeuralVoiceMemoryPolicyTest {
    private val mb = 1024L * 1024
    private val policy = NeuralVoiceMemoryPolicy(marginBytes = 200 * mb)

    @Test fun loadsWhenAvailableCoversNeedAndMargin() =
        assertEquals(LoadVerdict.LOAD, policy.beforeLoad(availableBytes = 900 * mb, modelNeedBytes = 400 * mb))

    @Test fun loadsExactlyAtNeedPlusMargin() =
        assertEquals(LoadVerdict.LOAD, policy.beforeLoad(availableBytes = 600 * mb, modelNeedBytes = 400 * mb))

    @Test fun refusesOneByteBelowNeedPlusMargin() =
        assertEquals(LoadVerdict.REFUSE, policy.beforeLoad(availableBytes = 600 * mb - 1, modelNeedBytes = 400 * mb))

    @Test fun refusesWhenAlmostNothingIsFree() =
        assertEquals(LoadVerdict.REFUSE, policy.beforeLoad(availableBytes = 50 * mb, modelNeedBytes = 400 * mb))

    @Test fun loadsWhenThePlatformCannotSayWhatIsFree() =
        assertEquals(LoadVerdict.LOAD, policy.beforeLoad(availableBytes = null, modelNeedBytes = 400 * mb))

    @Test fun memoryWarningReleasesAnIdleModel() =
        assertEquals(PressureVerdict.RELEASE, policy.onPressure(Pressure.MEMORY_WARNING, isLoaded = true, isBusy = false))

    @Test fun backgroundingReleasesAnIdleModel() =
        assertEquals(PressureVerdict.RELEASE, policy.onPressure(Pressure.BACKGROUNDED, isLoaded = true, isBusy = false))

    @Test fun backgroundingKeepsTheModelWhileReadingAloudOrPreparing() =
        assertEquals(PressureVerdict.KEEP, policy.onPressure(Pressure.BACKGROUNDED, isLoaded = true, isBusy = true))

    @Test fun memoryWarningKeepsTheModelWhileReadingAloudOrPreparing() =
        assertEquals(PressureVerdict.KEEP, policy.onPressure(Pressure.MEMORY_WARNING, isLoaded = true, isBusy = true))

    @Test fun pressureWithNothingLoadedKeeps() {
        assertEquals(PressureVerdict.KEEP, policy.onPressure(Pressure.MEMORY_WARNING, isLoaded = false, isBusy = false))
        assertEquals(PressureVerdict.KEEP, policy.onPressure(Pressure.BACKGROUNDED, isLoaded = false, isBusy = false))
    }
}
