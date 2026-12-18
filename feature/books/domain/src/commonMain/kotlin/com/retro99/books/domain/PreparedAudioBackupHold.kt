package com.retro99.books.domain

/**
 * What backs prepared chapter audio up, as the user's delete of a book's audio from Parrot
 * Cloud needs it (docs/cloud-audio-list-plan.md, "Fix run: F1").
 */
interface PreparedAudioBackupHold {
    /**
     * Stops the book's prepared-audio uploads still waiting or running, and keeps the backup
     * from sending the chapters prepared so far again; a chapter prepared afresh later is backed
     * up as usual. Returns once the uploads are stopped.
     */
    suspend fun holdBook(libraryBookId: String)
}

/**
 * Parrot Cloud's per-book switch for prepared-audio backup, which every device obeys: while
 * it is off the server refuses the book's audio uploads with [PREPARED_AUDIO_BACKUP_OFF]
 * (docs/cloud-audio-list-plan.md, "Server flag").
 */
interface PreparedAudioBackupSwitch {
    /**
     * Turns backup of [cloudBookId]'s prepared audio off, or on again, and returns whether it
     * was off before; throws when the server did not take it.
     */
    suspend fun setBackupOff(cloudBookId: String, off: Boolean): Boolean
}

/** The server's reason for refusing a prepared chapter of a book whose audio backup is off. */
const val PREPARED_AUDIO_BACKUP_OFF = "prepared_audio_backup_off"
