package com.retro99.base.ownvoice

import com.retro99.base.isEnglish

/** The one switch for "Your own voice". On since 2026-11-15 (owner); needs -Pparrot.ownVoice=true, set in gradle.properties. */
const val OWN_VOICE = true

/** Phones below this much total RAM cannot hold the model (peak about 600 MB): an 8 GB phone reports about 7.4 GB. */
const val OWN_VOICE_MIN_RAM_BYTES = 7_000_000_000L

enum class OwnVoiceAvailability { Hidden, TooLittleMemory, Unsupported, CrashedOnLoad, Available }

fun ownVoiceAvailability(
    enabled: Boolean, platformSupported: Boolean, totalRamBytes: Long, is64Bit: Boolean, loadCrashed: Boolean = false,
): OwnVoiceAvailability = when {
    !enabled || !platformSupported -> OwnVoiceAvailability.Hidden
    !is64Bit -> OwnVoiceAvailability.Unsupported
    // The model took the app down the last time it loaded on this phone (OwnVoiceLoadGuard): the card says so.
    loadCrashed -> OwnVoiceAvailability.CrashedOnLoad
    totalRamBytes < OWN_VOICE_MIN_RAM_BYTES -> OwnVoiceAvailability.TooLittleMemory
    else -> OwnVoiceAvailability.Available
}

/** The voice reads English only: other languages come out as wrong speech, not as an error. */
fun ownVoiceAllowedForLanguage(language: String?): Boolean = isEnglish(language)

/** Free memory the model needs at the moment it loads (peak about 600 MB, and the app and its reader stay in memory). */
const val OWN_VOICE_MIN_FREE_RAM_BYTES = 1_000_000_000L

fun ownVoiceHasFreeMemory(availableBytes: Long): Boolean = availableBytes >= OWN_VOICE_MIN_FREE_RAM_BYTES
