package com.retro99.reader.ui.playback

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SmartRewindTest {

    @Test
    fun `a pause under 30 seconds does not rewind`() {
        assertEquals(0L, SmartRewind.rewindMs(0L))
        assertEquals(0L, SmartRewind.rewindMs(29_999L))
    }

    @Test
    fun `a pause of 30 seconds up to under 10 minutes rewinds 5 seconds`() {
        assertEquals(5_000L, SmartRewind.rewindMs(30_000L))
        assertEquals(5_000L, SmartRewind.rewindMs(40_000L))
        assertEquals(5_000L, SmartRewind.rewindMs(599_999L))
    }

    @Test
    fun `a pause of 10 minutes or more rewinds 15 seconds`() {
        assertEquals(15_000L, SmartRewind.rewindMs(600_000L))
        assertEquals(15_000L, SmartRewind.rewindMs(8 * 3_600_000L))
    }

    @Test
    fun `the resume position is the position less the rewind`() {
        assertEquals(95_000L, SmartRewind.resumePositionMs(100_000L, 40_000L))
        assertEquals(100_000L, SmartRewind.resumePositionMs(100_000L, 5_000L))
    }

    @Test
    fun `the resume position never goes before the start of the track`() {
        assertEquals(0L, SmartRewind.resumePositionMs(3_000L, 40_000L))
        assertEquals(0L, SmartRewind.resumePositionMs(0L, 900_000L))
    }
}

class PauseClockTest {

    private var time = 1_000L
    private val clock = PauseClock { time }

    @Test
    fun `a resume with no pause before it has no length`() {
        assertNull(clock.resumed())
    }

    @Test
    fun `the pause length is the time between pause and resume`() {
        clock.paused()
        time += 40_000L
        assertEquals(40_000L, clock.resumed())
    }

    @Test
    fun `a second pause event does not restart the pause`() {
        clock.paused()
        time += 20_000L
        clock.paused()
        time += 20_000L
        assertEquals(40_000L, clock.resumed())
    }

    @Test
    fun `a pause counts once`() {
        clock.paused()
        time += 40_000L
        clock.resumed()
        assertNull(clock.resumed())
    }

    @Test
    fun `a forgotten pause does not rewind the next resume`() {
        clock.paused()
        time += 40_000L
        clock.forget()
        assertNull(clock.resumed())
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AudioExtrasSettingsTest {

    private val preferences = InMemoryPreferences()

    @Test
    fun `construction and a change touch the preferences only when the storage dispatcher runs`() = runTest {
        var reads = 0
        val counting = object : com.retro99.preferences.api.Preferences by preferences {
            override fun getBoolean(key: com.retro99.preferences.api.PreferencesKey, defaultValue: Boolean): Boolean {
                reads++
                return preferences.getBoolean(key, defaultValue)
            }
        }
        preferences.putBoolean(com.retro99.preferences.api.PreferencesKey.AudioSmartRewind, true)
        val storage = StandardTestDispatcher(testScheduler)
        val settings = AudioExtrasSettings(counting, storage)
        assertEquals(0, reads)
        assertEquals(AudioExtras(), settings.state.value)
        testScheduler.advanceUntilIdle()
        assertEquals(AudioExtras(smartRewind = true), settings.state.value)
    }

    @Test
    fun `a setting changed before the stored ones load keeps the other stored settings`() = runTest {
        preferences.putBoolean(PreferencesKey.AudioSkipSilence, true)
        preferences.putLong(PreferencesKey.AudioVolumeBoostDb, 6L)
        val settings = AudioExtrasSettings(preferences, StandardTestDispatcher(testScheduler))
        settings.setSmartRewind(true) // before the load has run
        testScheduler.advanceUntilIdle()
        assertEquals(AudioExtras(skipSilence = true, volumeBoostDb = 6, smartRewind = true), settings.state.value)
    }

    @Test
    fun `everything is off until the person turns it on`() {
        assertEquals(AudioExtras(), AudioExtrasSettings(preferences, Dispatchers.Unconfined).state.value)
    }

    @Test
    fun `a change shows at once and is read back by the next start`() {
        val settings = AudioExtrasSettings(preferences, Dispatchers.Unconfined)
        settings.setSkipSilence(true)
        settings.setVolumeBoostDb(6)
        settings.setSmartRewind(true)
        val expected = AudioExtras(skipSilence = true, volumeBoostDb = 6, smartRewind = true)
        assertEquals(expected, settings.state.value)
        assertEquals(expected, AudioExtrasSettings(preferences, Dispatchers.Unconfined).state.value)
    }

    @Test
    fun `a boost that is not one of the steps is off`() {
        val settings = AudioExtrasSettings(preferences, Dispatchers.Unconfined)
        settings.setVolumeBoostDb(9)
        assertEquals(0, settings.state.value.volumeBoostDb)
        preferences.putLong(PreferencesKey.AudioVolumeBoostDb, 12L)
        assertEquals(0, AudioExtrasSettings(preferences, Dispatchers.Unconfined).state.value.volumeBoostDb)
    }

    @Test
    fun `the boost is asked of the platform in millibels`() {
        assertEquals(0, AudioExtras().volumeBoostMillibels)
        assertEquals(300, AudioExtras(volumeBoostDb = 3).volumeBoostMillibels)
        assertEquals(600, AudioExtras(volumeBoostDb = 6).volumeBoostMillibels)
    }
}
