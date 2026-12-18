package com.retro99.reader.ui.tts

import com.retro99.onboarding.domain.PackProgress
import kotlin.test.Test
import kotlin.test.assertEquals

class HolderVoicePackProgressTest {

    @Test
    fun `finalizing keeps the bytes already downloaded instead of going back to zero`() {
        // Given: QA-BUG-2658, Home showed "0 of 162 MB" after 158 MB while the pack was being finalized
        val finalizing = TtsVoicePreparationState.Running(NeuralVoicePackage.KOKORO, TtsPreparationProgress.Finalizing)

        // When
        val result = finalizing.toPackProgress(lastBytes = 158_000_000L)

        // Then
        assertEquals(PackProgress.Running(158_000_000L), result)
    }

    @Test
    fun `downloading reports its own bytes`() {
        val downloading = TtsVoicePreparationState.Running(NeuralVoicePackage.KOKORO, TtsPreparationProgress.Downloading(5L, 10L))

        assertEquals(PackProgress.Running(5L), downloading.toPackProgress(lastBytes = 1L))
    }

    @Test
    fun `a retry after a failure does not start by showing the old byte count`() {
        val tracker = PackProgressTracker()
        tracker.map(TtsVoicePreparationState.Running(NeuralVoicePackage.KOKORO, TtsPreparationProgress.Downloading(100L, 200L)))
        tracker.map(TtsVoicePreparationState.Failed(NeuralVoicePackage.KOKORO))

        val retry = tracker.map(TtsVoicePreparationState.Running(NeuralVoicePackage.KOKORO, TtsPreparationProgress.Finalizing))

        assertEquals(PackProgress.Running(0L), retry)
    }
}
