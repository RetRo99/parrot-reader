package com.retro99.database.implementation.dao.cast

import com.retro99.database.api.cast.CastCharacterEntity
import com.retro99.database.api.cast.CastDatabase
import com.retro99.database.api.cast.CastQuoteEntity
import com.retro99.database.implementation.AppDatabase
import com.retro99.database.implementation.Cast_character
import com.retro99.database.implementation.Cast_quote
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.dao.library.bookWriteTarget

internal class CastSqlDelightDao(private val databaseManager: DatabaseManager) : CastDatabase {
    override suspend fun characters(bookId: String): List<CastCharacterEntity> = databaseManager.read {
        castQueries.selectCastCharacters(bookId).executeAsList().map(Cast_character::toEntity)
    }

    override suspend fun saveCharacters(asked: String, characters: List<CastCharacterEntity>) {
        databaseManager.write {
            transaction {
                // A cast job that started on an id renamed since (QA-BUG-1117) saves under the new id; a deleted book's is dropped.
                val bookId = bookWriteTarget(asked) ?: return@transaction
                val locked = castQueries.selectCastCharacters(bookId).executeAsList().filter { it.voice_locked != 0L }.associateBy { it.character_id }
                castQueries.deleteCastCharactersForBook(bookId)
                characters.forEach { c ->
                    val keep = locked[c.id]
                    castQueries.upsertCastCharacter(
                        bookId, c.id, c.name, c.aliases.joinToString(ALIAS_SEP), c.gender, c.ageHint,
                        keep?.voice_id ?: c.voiceId, if (keep != null) 1L else if (c.voiceLocked) 1L else 0L,
                    )
                }
            }
        }
    }

    override suspend fun quotes(bookId: String, chapterHref: String): List<CastQuoteEntity> = databaseManager.read {
        castQueries.selectCastQuotes(bookId, chapterHref).executeAsList().map(Cast_quote::toEntity)
    }

    override suspend fun saveChapter(asked: String, chapterHref: String, quotes: List<CastQuoteEntity>, revision: Int) {
        databaseManager.write {
            transaction {
                val bookId = bookWriteTarget(asked) ?: return@transaction
                castQueries.deleteCastQuotesForChapter(bookId, chapterHref)
                val user = castQueries.selectCastQuotes(bookId, chapterHref).executeAsList().map { it.start_offset }.toSet()
                quotes.filter { it.start.toLong() !in user }.forEach { q ->
                    castQueries.upsertCastQuote(bookId, chapterHref, q.start.toLong(), q.end.toLong(), q.characterId, q.confidence, q.source)
                }
                castQueries.markCastChapterDone(bookId, chapterHref, revision.toLong())
            }
        }
    }

    override suspend fun doneChapters(bookId: String): Map<String, Int> = databaseManager.read {
        castQueries.selectCastChapters(bookId).executeAsList().associate { it.chapter_href to it.revision.toInt() }
    }

    override suspend fun correctQuote(asked: String, chapterHref: String, quote: CastQuoteEntity) {
        databaseManager.write {
            transaction {
                val bookId = bookWriteTarget(asked) ?: return@transaction
                castQueries.upsertCastQuote(bookId, chapterHref, quote.start.toLong(), quote.end.toLong(), quote.characterId, quote.confidence, quote.source)
                val revision = castQueries.selectCastChapters(bookId).executeAsList().firstOrNull { it.chapter_href == chapterHref }?.revision ?: 0L
                castQueries.markCastChapterDone(bookId, chapterHref, revision + 1)
            }
        }
    }

    override suspend fun quoteCounts(bookId: String): Map<Long, Int> = databaseManager.read {
        castQueries.selectCastQuoteCounts(bookId).executeAsList().associate { it.character_id!! to it.quotes.toInt() }
    }

    override suspend fun setVoice(asked: String, characterId: Long, voiceId: String?, locked: Boolean) {
        databaseManager.write {
            transaction {
                val bookId = bookWriteTarget(asked) ?: return@transaction
                castQueries.setCastVoice(voiceId, if (locked) 1L else 0L, bookId, characterId)
            }
        }
    }

    override suspend fun upsertCharacter(asked: String, character: CastCharacterEntity) {
        databaseManager.write {
            transaction {
                val bookId = bookWriteTarget(asked) ?: return@transaction
                castQueries.upsertCastCharacter(
                    bookId, character.id, character.name, character.aliases.joinToString(ALIAS_SEP), character.gender, character.ageHint,
                    character.voiceId, if (character.voiceLocked) 1L else 0L,
                )
            }
        }
    }

    override suspend fun reopenChapters(asked: String) {
        databaseManager.write { bookWriteTarget(asked)?.let { castQueries.deleteCastChaptersForBook(it) } }
    }

    override suspend fun clearBook(bookId: String) {
        // Follows a rename like the writes; for a deleted book (no target) it still clears leftover rows under the id given.
        databaseManager.write { deleteCastRows(bookWriteTarget(bookId) ?: bookId) }
    }

    override suspend fun clearAllData() {
        databaseManager.write {
            transaction {
                castQueries.deleteAllCast()
                castQueries.deleteAllCastCharacters()
                castQueries.deleteAllCastChapters()
            }
        }
    }

    private companion object {
        const val ALIAS_SEP = "|"
    }
}

private fun Cast_character.toEntity() = CastCharacterEntity(
    id = character_id, name = name, aliases = aliases.split("|").filter { it.isNotEmpty() }.toSet(), gender = gender,
    ageHint = age_hint, voiceId = voice_id, voiceLocked = voice_locked != 0L,
)

private fun Cast_quote.toEntity() = CastQuoteEntity(start_offset.toInt(), end_offset.toInt(), character_id, confidence, source)

/** Everything the cast holds for one book, user corrections included; the book's removal runs this in its own transaction. */
internal fun AppDatabase.deleteCastRows(bookId: String) {
    transaction {
        castQueries.deleteCastForBook(bookId)
        castQueries.deleteCastCharactersForBook(bookId)
        castQueries.deleteCastChaptersForBook(bookId)
    }
}

/** A merge: the kept book has no cast of its own, so the merged-away book's (user corrections included) becomes its cast; else the kept book's stays and these are dropped. */
internal fun AppDatabase.mergeCastRows(fromId: String, intoId: String) {
    transaction {
        val intoHasCast = castQueries.selectCastCharacters(intoId).executeAsList().isNotEmpty() ||
            castQueries.selectCastChapters(intoId).executeAsList().isNotEmpty()
        if (intoHasCast) {
            deleteCastRows(fromId)
        } else {
            castQueries.moveCastCharacters(intoId, fromId)
            castQueries.moveCastQuotes(intoId, fromId)
            castQueries.moveCastChapters(intoId, fromId)
        }
    }
}
