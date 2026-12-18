package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.tts.TtsSentence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.emptyFlow

/**
 * A chapter's text with no reader on screen: the chapter's XHTML straight out of the book,
 * and the shared headless sentence split over it. Preparation reads chapters through this
 * ("Prepare next 3" queues chapters nobody has open). Android reads the open
 * `EpubPublication`.
 */
interface ChapterTextSource {
    /** The book's spine. */
    fun chapterHrefs(): List<String>

    /** The chapter's XHTML, or null when the book has no such chapter. */
    suspend fun chapterSource(chapterHref: String): String?

    /** The chapter's sentences as the reader would extract them. */
    suspend fun sentenceTexts(chapterHref: String): List<String>

    /** The chapter's sentences with the ids the reader's page gives them; null when it cannot be read. */
    suspend fun readAloudSentences(chapterHref: String): List<TtsSentence>? = withContext(Dispatchers.Default) {
        runCatching { chapterSource(chapterHref)?.let(::headlessChapterSentences) }.getOrNull()
    }
}

/** What read aloud needs from the platform. Every member is a no-op on iPhone. */
interface ReadAloudPlatform {
    val keepsManuallyPausedPageOnReopen: Boolean get() = false

    /** Asks for what the playback notification needs; false when it was refused. */
    suspend fun ensureNotificationPermission(): Boolean

    /**
     * Starts what keeps a neural voice pack download alive (Android: a foreground service).
     * It reports through `TtsVoicePreparationStateHolder`. Throws when it cannot start.
     */
    fun startVoicePreparation(voiceId: String, updateToLatest: Boolean)

    /**
     * Stops the download [startVoicePreparation] began and removes its partial files (QA-BUG-0196).
     * The sheet's Cancel reaches the download only through here: cancelling the coroutine that waits for it
     * does not stop a foreground service (Android) or a job in the platform's own scope (iPhone).
     */
    fun cancelVoicePreparation(voicePackage: NeuralVoicePackage) = Unit

    /** The connection costs the user data (QA-BUG-0195); false where the platform cannot tell. */
    fun isMeteredConnection(): Boolean = false

    /** Battery saver: warm-ups are skipped. */
    fun isPowerSaveMode(): Boolean
}

/** Neural voice packs. Both platforms use `TtsModelManager`. */
interface VoicePackSource {
    suspend fun refreshManifestIfStale()
}

/** The open book, as the playback notification and the lock screen name it. */
class ReadAloudBook(
    val bookUuid: String,
    val serverId: String,
    val bookType: BookType,
    /** Suspending: iPhone reads it from the library, not from the open book. */
    val title: suspend () -> String?,
    val cover: suspend () -> ByteArray?,
    /** The sentence read aloud last reached in this book (RA-12); null when none was kept. Read off the main thread. */
    val savedSentencePlace: suspend () -> ReadAloudSentencePlace? = { null },
    val saveSentencePlace: (ReadAloudSentencePlace) -> Unit = {},
    val clearSentencePlace: () -> Unit = {},
    /** When another device last read the book (synced here), epoch ms; null when unknown. */
    val otherDeviceReadAtMs: suspend () -> Long? = { null },
    /** Emits when the book is deleted or its account signed out: read aloud stops writing. */
    val leftLibrary: Flow<Unit> = emptyFlow(),
    /** The book's BCP 47 language (EpubPublication.language), null when unknown (RA-62). */
    val language: String? = null,
)
