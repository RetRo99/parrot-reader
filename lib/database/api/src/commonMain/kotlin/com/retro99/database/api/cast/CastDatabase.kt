package com.retro99.database.api.cast

import com.retro99.database.api.DataClearable

/** A person of one book. [aliases] are the spellings that name them; [gender] is Male, Female or Unknown. */
data class CastCharacterEntity(
    val id: Long,
    val name: String,
    val aliases: Set<String>,
    val gender: String,
    val ageHint: String?,
    /** The voice the character reads in: null until one was given. */
    val voiceId: String?,
    /** True when the user chose [voiceId]: a rerun of the job never changes it. */
    val voiceLocked: Boolean,
) {
    // Names are the owner's book content: keep them out of logs.
    override fun toString() = "CastCharacterEntity($id)"
}

/** A quote of a chapter at [start] until [end] (text offsets), its speaker ([characterId] null: nobody known) and who said so. */
data class CastQuoteEntity(
    val start: Int,
    val end: Int,
    val characterId: Long?,
    val confidence: Double,
    /** `rules`, `llm` or `user`. */
    val source: String,
)

/** What a book's cast job found, per book and chapter, and what the user corrected. */
interface CastDatabase : DataClearable {
    suspend fun characters(bookId: String): List<CastCharacterEntity>

    /** Replaces the book's characters; a locked voice of an earlier run is kept for the same id. */
    suspend fun saveCharacters(bookId: String, characters: List<CastCharacterEntity>)

    suspend fun quotes(bookId: String, chapterHref: String): List<CastQuoteEntity>

    /** The chapter's quotes at their revision: one transaction, the user's own rows kept and the job's replaced, then the chapter is marked done. */
    suspend fun saveChapter(bookId: String, chapterHref: String, quotes: List<CastQuoteEntity>, revision: Int)

    /** Chapter href to the revision it was done at. */
    suspend fun doneChapters(bookId: String): Map<String, Int>

    /** One quote set by the user ("This is X"); the chapter's revision goes up by one. A null [characterId] marks "not voiced". */
    suspend fun correctQuote(bookId: String, chapterHref: String, quote: CastQuoteEntity)

    /** Character id to the number of quotes the book gives them: who gets their own voice. */
    suspend fun quoteCounts(bookId: String): Map<Long, Int>

    suspend fun setVoice(bookId: String, characterId: Long, voiceId: String?, locked: Boolean)

    /** Adds or replaces one character (a new one made from "This is a new character"). */
    suspend fun upsertCharacter(bookId: String, character: CastCharacterEntity)

    /** Forgets which chapters are done, so the job goes over them again (the user's own quote rows stay). */
    suspend fun reopenChapters(bookId: String)

    /** Everything the cast holds for one book, e.g. when the book is deleted or Cast is reset. */
    suspend fun clearBook(bookId: String)
}
