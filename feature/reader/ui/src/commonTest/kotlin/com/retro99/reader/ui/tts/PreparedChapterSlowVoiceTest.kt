package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Design decision 3: the loud "you may hear pauses" row is shown only where it helps —
 * where this voice really is slower than real time on this phone, or where live playback
 * has already been caught waiting for synthesis.
 */
class PreparedChapterSlowVoiceTest {

    private val voice = "kokoro:heart"

    /** A sample whose work took [workMs] and whose audio lasted [audioMs]. */
    private fun sample(workMs: Long, audioMs: Long, characters: Int = 100) =
        TtsPreparationSample(workMs = workMs, characters = characters, audioMs = audioMs)

    private fun record(vararg samples: TtsPreparationSample): TtsPreparationSpeedRecord =
        samples.fold(TtsPreparationSpeedRecord()) { record, sample -> record.with(voice, sample) }

    // --- the real-time-factor threshold --------------------------------------------

    @Test
    fun `a voice that generates slower than it speaks is slow`() {
        // 2 s of work for 1 s of audio: RTF 2.0.
        val samples = record(sample(2_000, 1_000), sample(2_000, 1_000), sample(2_000, 1_000))
        assertTrue(preparedChapterSlowVoice(samples, voice, underruns = 0))
    }

    @Test
    fun `a voice that generates faster than it speaks is not slow`() {
        val samples = record(sample(500, 1_000), sample(500, 1_000), sample(500, 1_000))
        assertFalse(preparedChapterSlowVoice(samples, voice, underruns = 0))
    }

    @Test
    fun `a real-time factor of exactly one is not slow`() {
        // "longer than its audio's duration" is above 1, not at it.
        val samples = record(sample(1_000, 1_000), sample(1_000, 1_000), sample(1_000, 1_000))
        assertFalse(preparedChapterSlowVoice(samples, voice, underruns = 0))
    }

    @Test
    fun `a real-time factor just above one is slow`() {
        val samples = record(sample(1_010, 1_000), sample(1_010, 1_000), sample(1_010, 1_000))
        assertTrue(preparedChapterSlowVoice(samples, voice, underruns = 0))
    }

    @Test
    fun `the factor is over the totals - so one fast sample does not hide two slow ones`() {
        // 6 s of work for 4 s of audio is 1.5 overall, although the first sample is fast.
        val samples = record(sample(500, 2_000), sample(2_750, 1_000), sample(2_750, 1_000))
        assertTrue(preparedChapterSlowVoice(samples, voice, underruns = 0))
    }

    // --- the three-sample minimum ---------------------------------------------------

    @Test
    fun `two slow samples are not enough to call a voice slow`() {
        val samples = record(sample(4_000, 1_000), sample(4_000, 1_000))
        assertFalse(preparedChapterSlowVoice(samples, voice, underruns = 0))
    }

    @Test
    fun `no samples at all are not enough`() {
        assertFalse(preparedChapterSlowVoice(TtsPreparationSpeedRecord(), voice, underruns = 0))
    }

    @Test
    fun `samples with no measured audio length do not count towards the three`() {
        // audioMs 0 means "not known", so these say nothing about real time.
        val samples = record(sample(4_000, 0), sample(4_000, 0), sample(4_000, 1_000))
        assertFalse(preparedChapterSlowVoice(samples, voice, underruns = 0))
    }

    @Test
    fun `another voice's slow samples never make this voice slow`() {
        val samples = TtsPreparationSpeedRecord()
            .with("supertonic:f1", sample(5_000, 1_000))
            .with("supertonic:f1", sample(5_000, 1_000))
            .with("supertonic:f1", sample(5_000, 1_000))
        assertFalse(preparedChapterSlowVoice(samples, voice, underruns = 0))
    }

    // --- the underrun trigger -------------------------------------------------------

    @Test
    fun `playback waiting for synthesis twice in one session makes a voice slow`() {
        assertTrue(preparedChapterSlowVoice(TtsPreparationSpeedRecord(), voice, underruns = 2))
    }

    @Test
    fun `waiting once is not enough`() {
        assertFalse(preparedChapterSlowVoice(TtsPreparationSpeedRecord(), voice, underruns = 1))
    }

    @Test
    fun `waiting more than twice is still slow`() {
        assertTrue(preparedChapterSlowVoice(TtsPreparationSpeedRecord(), voice, underruns = 7))
    }

    @Test
    fun `two underruns beat a fast measured record`() {
        // What really happened to the listener wins over the average.
        val samples = record(sample(100, 1_000), sample(100, 1_000), sample(100, 1_000))
        assertTrue(preparedChapterSlowVoice(samples, voice, underruns = 2))
    }

    @Test
    fun `a voice with no record and no underruns is quiet`() {
        assertFalse(preparedChapterSlowVoice(TtsPreparationSpeedRecord(), voice, underruns = 0))
    }

    @Test
    fun `a null voice id reads its own samples - not another voice's`() {
        val samples = TtsPreparationSpeedRecord()
            .with(null, sample(3_000, 1_000))
            .with(null, sample(3_000, 1_000))
            .with(null, sample(3_000, 1_000))
        assertTrue(preparedChapterSlowVoice(samples, null, underruns = 0))
    }
}
