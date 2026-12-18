package com.retro99.books.domain.pairing

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * "Pair with audiobook" / "Pair with ebook": listens to a library audiobook with an offline speech model and
 * writes a narrated edition (the ebook with the narrator's sentence times) as a library book of its own.
 * Android implements it; where there is none (web, iPhone for now) the book page says why the control is missing.
 */
interface NarrationPairer {
    /** The one job that may run at a time; [PairState.Idle] when none. */
    val state: StateFlow<PairState>

    /** True while the person has not allowed notifications: pairing still runs, its progress shows only in the app. */
    val notificationsOff: StateFlow<Boolean>

    /** The sheet's numbers for pairing [ebookId] with [audioId], both library book ids. */
    suspend fun plan(ebookId: String, audioId: String): PairPlan

    /** Starts the job (the caller asked for the notification permission and showed [plan] first). */
    fun start(request: PairRequest)

    /** Stops the job and deletes its partial files. */
    fun cancel()

    /** Clears a Failed, Cancelled or Done state after the person has seen it. */
    fun dismiss()

    /** The narrated edition made from the library book [bookId] (its ebook or its audiobook), as it changes. */
    fun narratedEditionOf(bookId: String): Flow<NarratedEdition?>

    /** Deletes the narrated edition made from [bookId] (the book and its files); the originals stay. */
    suspend fun unpair(bookId: String)

    /**
     * A pairing of [bookId] that the system cut short (Parrot was killed while it ran): its speech checkpoint is still on the
     * phone and starting this request again resumes from it. Null when there is none, or while a job of this session concerns the book.
     */
    suspend fun interrupted(bookId: String): PairRequest?

    /** Deletes the leftovers of the interrupted pairing of [bookId] ("Start over"). */
    suspend fun discardInterrupted(bookId: String)

    /** Removes what no longer serves anyone: leftovers that cannot be resumed and records of narrated books that are gone for good. Called at app start. */
    suspend fun cleanUp()
}

data class PairRequest(val ebookId: String, val audioId: String, val title: String, val keepScreenOn: Boolean = false)

/** The narrated book "<Title> (narrated)" and the two books it was made from. */
data class NarratedEdition(val narratedBookId: String, val ebookId: String, val audioId: String)

sealed interface PairPlan {
    /** Pairing can start: the numbers to show, and whether the book is in English (the model is English only for now). */
    data class Ready(val estimate: PairEstimate, val english: Boolean, val modelDownloadNeeded: Boolean, val audioDownloadBytes: Long = 0) : PairPlan

    /** [Reason.AudioNotOnPhone]: an Audiobookshelf audiobook that must be copied to this phone first. */
    data class Blocked(val reason: Reason, val bytes: Long = 0) : PairPlan

    enum class Reason { EbookNotOnPhone, AudioNotOnPhone, AlreadyPaired, AnotherJobRunning }
}
