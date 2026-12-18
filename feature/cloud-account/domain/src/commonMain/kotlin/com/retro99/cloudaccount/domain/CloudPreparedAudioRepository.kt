package com.retro99.cloudaccount.domain

/** One book's prepared (read-aloud) audio in Parrot Cloud (design/CLOUD_PREPARED_AUDIO_DESIGN.md). */
data class CloudPreparedAudioBook(
    val cloudBookId: String,
    /** From the cloud book; null when the server has none ("Unknown book" on screen). */
    val title: String?,
    /** This device's cover for the book, when it has one. */
    val coverPath: String?,
    val chapterCount: Int,
    /** Every byte of this book's audio the account is charged for. */
    val bytes: Long,
    /** False when the book itself is gone from Parrot Cloud ("Books already deleted"). */
    val bookInCloud: Boolean,
    /** The audio files a delete removes: the available ones, whether or not the book is still in Parrot Cloud. */
    val deletableFileIds: List<String>,
    val deletableBytes: Long,
) {
    /** The part of [bytes] the server is already removing. */
    val removingBytes: Long get() = bytes - deletableBytes

    /** Nothing left to delete here: the server is removing all of it. */
    val removing: Boolean get() = deletableFileIds.isEmpty()
}

interface CloudPreparedAudioRepository {
    /** Books with prepared audio: those in Parrot Cloud first, then deleted ones, each biggest first. */
    suspend fun list(): List<CloudPreparedAudioBook>

    /**
     * Holds the book's prepared-audio backup, then deletes the book's available audio files as the
     * server lists them now, one at a time; throws at the first that fails.
     */
    suspend fun deleteBookAudio(book: CloudPreparedAudioBook)
}
