package com.retro99.reader.ui.tts

import com.retro99.books.domain.UploadRightsAttestation

/**
 * The account facts a prepared-chapter backup needs, and nothing else. A port,
 * so the queue can be tested without four repositories and a user registry.
 */
interface PreparedBackupAccount {
    /** Null when there is no cloud account this device may upload for. */
    suspend fun snapshot(): PreparedBackupAccountSnapshot?
}

data class PreparedBackupAccountSnapshot(
    val localProfileId: String,
    val autoBackupEnabled: Boolean,
    /**
     * Null when the user has to attest again. Prepared audio then waits rather
     * than putting a rights dialog in front of someone who only asked for a
     * chapter to be read aloud.
     */
    val attestation: UploadRightsAttestation?,
    /** The signed-in Parrot Cloud account; local hold marks are keyed by it. */
    val cloudUserId: String = "",
)

/**
 * Whether the device is on a network the user is not paying for by the byte.
 *
 * The brief says "Wi-Fi only"; what the user means by that is "not out of my
 * data allowance", so this reads the system's own metered flag instead of
 * looking for a Wi-Fi transport. An unmetered Ethernet or an unmetered tether
 * therefore counts, and a Wi-Fi network the user has marked as metered does
 * not, which is what they asked for in settings.
 *
 * Public only so the reader-scoped controller's constructor can name the backup
 * that holds it; nothing outside this module calls it.
 */
interface PreparedBackupNetwork {
    fun onUnmeteredNetwork(): Boolean

    /** Costs data; an unknown connection is not metered (QA-BUG-0309). */
    fun onMeteredNetwork(): Boolean = false
}
