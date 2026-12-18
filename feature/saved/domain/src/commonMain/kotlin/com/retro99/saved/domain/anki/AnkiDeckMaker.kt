package com.retro99.saved.domain.anki

import com.retro99.saved.domain.SavedItemsExport
import kotlinx.coroutines.flow.Flow

/**
 * Makes an Anki package (.apkg) of saved words with each word's sentence spoken in the reader's
 * voice. Bound only where the platform renders voices to files and encodes them (Android); where
 * it is not bound the export sheet offers the text file alone.
 */
interface AnkiDeckMaker {

    /** What the reader's voice can do for the words in [books] right now. Cheap; never downloads anything. */
    suspend fun check(books: List<SavedItemsExport.BookNotes>): AnkiDeckCheck

    /**
     * Builds the package as [fileName]: [AnkiDeckProgress.Working] as sentences are voiced, then one
     * [AnkiDeckProgress.Done] or [AnkiDeckProgress.Failed]. Cancelling the collector deletes everything
     * made so far and starts no further sentence; a voice cannot be interrupted inside the sentence it is
     * speaking (about two seconds), so that one finishes in the background and its file is dropped.
     */
    fun make(books: List<SavedItemsExport.BookNotes>, fileName: String): Flow<AnkiDeckProgress>
}

sealed interface AnkiDeckCheck {

    /** [sentences] of the [words] have a sentence to speak. */
    data class Ready(val voiceName: String, val words: Int, val sentences: Int) : AnkiDeckCheck

    /** The selection holds no saved word. */
    data object NoWords : AnkiDeckCheck

    /** The chosen voice cannot speak yet. [voiceName] is null when no voice exists at all. */
    data class VoiceNotReady(val voiceName: String?, val problem: AnkiVoiceProblem) : AnkiDeckCheck
}

enum class AnkiVoiceProblem {
    /** A natural voice whose pack is not on this device. */
    NotDownloaded,

    /** Supertonic's terms are not accepted yet. */
    TermsNotAccepted,

    /** The voice is gone, or the phone has no voice that can write audio. */
    Unavailable,
}

sealed interface AnkiDeckProgress {

    data class Working(val done: Int, val total: Int) : AnkiDeckProgress

    /**
     * [path] is the finished file. [withAudio] cards have their sentence spoken; [withoutAudio]
     * had a sentence that could not be voiced; words saved without a sentence are in [noSentence].
     */
    data class Done(
        val path: String,
        val fileName: String,
        val cards: Int,
        val withAudio: Int,
        val withoutAudio: Int,
        val noSentence: Int,
        val bytes: Long,
    ) : AnkiDeckProgress

    data class Failed(val reason: AnkiDeckFailure) : AnkiDeckProgress
}

enum class AnkiDeckFailure {
    /** The voice stopped working before any sentence was made. */
    VoiceNotReady,

    /** The phone ran out of room, or the file could not be written. */
    Storage,

    Unexpected,
}
