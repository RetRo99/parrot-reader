package com.retro99.reader.ui.playback

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.annotation.Single

/** The audiobook player's power settings, one for the whole app. */
data class AudioExtras(
    val skipSilence: Boolean = false,
    /** 0 (off), 3 or 6. */
    val volumeBoostDb: Int = 0,
    val smartRewind: Boolean = false,
) {
    /** What the platform's loudness effect is asked for, in millibels. */
    val volumeBoostMillibels: Int get() = volumeBoostDb * 100

    companion object {
        val VolumeBoostChoicesDb = listOf(0, 3, 6)
    }
}

/**
 * [AudioExtras] kept in the preferences store (this device only) and observable. The preferences are
 * read and written off the calling thread (the main one), so construction never waits on storage:
 * the state starts at the defaults and takes the stored values a moment later.
 */
private const val SKIP = 1
private const val BOOST = 2
private const val REWIND = 4

@Single
class AudioExtrasSettings(
    private val preferences: Preferences,
    io: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) {
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val _state = MutableStateFlow(AudioExtras())
    val state: StateFlow<AudioExtras> = _state.asStateFlow()
    // Which settings the person changed before the stored ones arrived: those keep the person's choice.
    private val changedBeforeLoad = kotlinx.atomicfu.atomic(0)

    init {
        scope.launch {
            val stored = AudioExtras(
                skipSilence = preferences.getBoolean(PreferencesKey.AudioSkipSilence),
                volumeBoostDb = preferences.getLong(PreferencesKey.AudioVolumeBoostDb).toInt()
                    .takeIf { it in AudioExtras.VolumeBoostChoicesDb } ?: 0,
                smartRewind = preferences.getBoolean(PreferencesKey.AudioSmartRewind),
            )
            // A choice made before the read finished wins over the stored one, setting by setting.
            _state.update { now ->
                val changed = changedBeforeLoad.value
                AudioExtras(
                    skipSilence = if (changed and SKIP != 0) now.skipSilence else stored.skipSilence,
                    volumeBoostDb = if (changed and BOOST != 0) now.volumeBoostDb else stored.volumeBoostDb,
                    smartRewind = if (changed and REWIND != 0) now.smartRewind else stored.smartRewind,
                )
            }
        }
    }

    fun setSkipSilence(on: Boolean) = change(SKIP, { copy(skipSilence = on) }) {
        preferences.putBoolean(PreferencesKey.AudioSkipSilence, on)
    }

    fun setVolumeBoostDb(db: Int) {
        val chosen = db.takeIf { it in AudioExtras.VolumeBoostChoicesDb } ?: 0
        change(BOOST, { copy(volumeBoostDb = chosen) }) { preferences.putLong(PreferencesKey.AudioVolumeBoostDb, chosen.toLong()) }
    }

    fun setSmartRewind(on: Boolean) = change(REWIND, { copy(smartRewind = on) }) {
        preferences.putBoolean(PreferencesKey.AudioSmartRewind, on)
    }

    private fun change(field: Int, update: AudioExtras.() -> AudioExtras, write: () -> Unit) {
        while (true) {
            val before = changedBeforeLoad.value
            if (changedBeforeLoad.compareAndSet(before, before or field)) break
        }
        _state.update(update)
        scope.launch { write() }
    }
}

/**
 * How far back playback resumes after a pause: nothing for a short one (a doorbell), a few
 * seconds for a break, more for a long one. Pinned by `SmartRewindTest`.
 */
object SmartRewind {
    const val SHORT_PAUSE_MS = 30_000L
    const val LONG_PAUSE_MS = 600_000L
    const val SHORT_REWIND_MS = 5_000L
    const val LONG_REWIND_MS = 15_000L

    fun rewindMs(pausedForMs: Long): Long = when {
        pausedForMs < SHORT_PAUSE_MS -> 0L
        pausedForMs < LONG_PAUSE_MS -> SHORT_REWIND_MS
        else -> LONG_REWIND_MS
    }

    /** Where to resume from, never before the start of the track. */
    fun resumePositionMs(positionMs: Long, pausedForMs: Long): Long =
        (positionMs - rewindMs(pausedForMs)).coerceAtLeast(0L)
}

/** Remembers when playback paused, so the resume knows how long it was. */
class PauseClock(private val now: () -> Long) {
    private var pausedAt: Long? = null

    val isPaused: Boolean get() = pausedAt != null

    fun paused() {
        if (pausedAt == null) pausedAt = now()
    }

    /** How long the pause lasted, null when there was none to speak of (first play, a seek, a new book). */
    fun resumed(): Long? = pausedAt?.let { now() - it }.also { pausedAt = null }

    /** A seek while paused or another book: the pause no longer says where playback was. */
    fun forget() {
        pausedAt = null
    }
}
