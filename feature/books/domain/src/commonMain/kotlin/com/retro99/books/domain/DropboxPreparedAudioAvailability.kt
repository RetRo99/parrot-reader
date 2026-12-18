package com.retro99.books.domain

/**
 * What the user's Dropbox holds for a library book that this device does not have yet.
 * [otherVoice] names the voice when it is not the one chosen in the reader's settings, else null;
 * [chapters] counts the chapters of that voice.
 */
data class DropboxAudioToGet(val otherVoice: String? = null, val chapters: Int = 0)

/**
 * Whether the user's Dropbox holds prepared read-aloud audio for a library book that this device does not have yet, as the
 * book page needs it. The reader feature implements it (books cannot see reader internals). [serverId] is the book's own,
 * the one the reader looks its prepared audio up under.
 */
interface DropboxPreparedAudioAvailability {
    /** What is still missing here from the last answer kept from Dropbox, or null; reads local files only, never asks Dropbox. */
    suspend fun audioToGet(bookId: String, serverId: String?): DropboxAudioToGet?

    /**
     * Asks Dropbox again, then fetches the chapters of the voice [audioToGet] names that are missing here. Chapters
     * the user deleted on this device stay deleted.
     */
    suspend fun downloadAudio(bookId: String, serverId: String?)
}
