package com.retro99.reader.domain.cast

import com.retro99.database.api.cast.CastCharacterEntity
import com.retro99.database.api.cast.CastDatabase
import com.retro99.database.api.cast.CastQuoteEntity
import com.retro99.epub.api.EpubTextReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.Single

/** A run of a sentence read in one voice. */
data class SpokenPiece(val text: String, val voiceId: String)

/** Which stretch of the chapter text each reader sentence is, by walking the chapter once; spaces and line breaks do not count. */
object CastSentenceMapper {
    private const val MAX_GAP = 20_000

    /** One entry per sentence: its offsets in [chapterText], or null when it was not found (the reader's text differs there). */
    fun map(chapterText: String, sentences: List<String>): List<IntRange?> {
        val compact = StringBuilder(chapterText.length)
        val origin = IntArray(chapterText.length)
        for ((i, c) in chapterText.withIndex()) if (!c.isWhitespace()) { origin[compact.length] = i; compact.append(c) }
        var cursor = 0
        return sentences.map { sentence ->
            val s = sentence.filterNot { it.isWhitespace() }
            if (s.isEmpty()) return@map null
            val at = compact.indexOf(s, cursor)
            if (at < 0 || at - cursor > MAX_GAP) return@map null
            cursor = at + s.length
            origin[at]..origin[at + s.length - 1]
        }
    }
}

/** A quote the reader pointed at: where it stands in its chapter's text and who the cast thinks says it. */
data class CastQuoteHit(val chapterHref: String, val start: Int, val end: Int, val text: String, val characterId: Long?, val byUser: Boolean = false)

object CastQuoteLocator {
    /**
     * Where [selected] stands in [chapterText] (spaces and line breaks do not count). [before] is the text just ahead of it
     * on the page, which tells apart a line said twice; without a match with it the first match of [selected] wins.
     */
    fun locate(chapterText: String, before: String, selected: String): IntRange? {
        val compact = StringBuilder(chapterText.length)
        val origin = IntArray(chapterText.length)
        for ((i, c) in chapterText.withIndex()) if (!c.isWhitespace()) { origin[compact.length] = i; compact.append(c) }
        val sel = selected.filterNot { it.isWhitespace() }
        if (sel.isEmpty()) return null
        val ahead = before.filterNot { it.isWhitespace() }.takeLast(40)
        var at = if (ahead.isEmpty()) -1 else compact.indexOf(ahead + sel).let { if (it < 0) -1 else it + ahead.length }
        if (at < 0) at = compact.indexOf(sel)
        if (at < 0) return null
        return origin[at]..origin[at + sel.length - 1]
    }

    /** The quote that holds any of [range]. */
    fun quoteAt(rows: List<CastQuoteEntity>, range: IntRange): CastQuoteEntity? = rows.firstOrNull { it.start <= range.last && range.first < it.end }
}

/** A character of the roster with the voice they read in and whether the user chose it. */
data class CastRosterEntry(val character: CastCharacterEntity, val voiceId: String?, val quotes: Int)

/** The people the lists show: only those with a line to give a voice to (and the header counts exactly these). */
fun List<CastRosterEntry>.listed(): List<CastRosterEntry> = filter { it.quotes > 0 }

object CastSentencePlanner {
    /**
     * For each sentence, the pieces and their voices, or null when the sentence reads in the narrator's voice alone
     * (those take the normal path, prepared audio included).
     */
    fun plan(
        chapterText: String,
        sentences: List<String>,
        quotes: List<CastQuote>,
        attributions: List<Attribution?>,
        narratorVoice: String,
        pool: CastVoicePool,
        choices: List<CastVoiceChoice>,
    ): List<List<SpokenPiece>?> {
        val voices = CastVoicePlan(narratorVoice, pool, choices, attributions)
        return CastSentenceMapper.map(chapterText, sentences).map { range ->
            if (range == null) return@map null
            val pieces = voices.planSentence(range.first, range.last + 1, quotes).mapNotNull { (piece, voice) ->
                chapterText.substring(piece.start, piece.end).trim().takeIf { it.any(Char::isLetterOrDigit) }?.let { SpokenPiece(it, voice) }
            }
            if (pieces.all { it.voiceId == narratorVoice }) null else pieces
        }
    }
}

object CastHrefs {
    /** The same chapter file named with or without a leading folder, slash or fragment. */
    fun same(a: String, b: String): Boolean {
        val x = a.substringBefore('#').trimStart('/')
        val y = b.substringBefore('#').trimStart('/')
        return x == y || x.endsWith("/$y") || y.endsWith("/$x")
    }
}

/** The roster (who reads in which voice) and the plan of a chapter, from what the cast job stored. */
@Single
class CastPlanSource(
    private val textReader: EpubTextReader,
    private val database: CastDatabase,
) {
    /** The last chapter text read; callers on the engine, the controller and the UI meet here, so one lock covers the read and the cache. */
    private val textLock = Mutex()
    private var cached: Triple<String, String, String>? = null

    /** The characters with the voices they read in: the user's picks, else [CastVoiceAssigner]'s defaults. */
    suspend fun roster(bookId: String, pool: CastVoicePool, maxVoices: Int = 6): List<CastRosterEntry> {
        val characters = database.characters(bookId)
        val counts = database.quoteCounts(bookId)
        val choices = choices(bookId, characters, counts, pool, maxVoices)
        return characters.map { c -> CastRosterEntry(c, choices.firstOrNull { it.characterId == c.id }?.voiceId, counts[c.id] ?: 0) }
            .sortedByDescending { it.quotes }
    }

    private fun choices(bookId: String, characters: List<CastCharacterEntity>, counts: Map<Long, Int>, pool: CastVoicePool, maxVoices: Int): List<CastVoiceChoice> {
        val locked = characters.filter { it.voiceLocked && it.voiceId != null }.map { CastVoiceChoice(it.id, it.voiceId!!, true) }
        val people = characters.map { CastCharacter(it.id, it.name, it.aliases, CastGender.valueOf(it.gender), it.ageHint) }
        return CastVoiceAssigner.assign(people, counts, pool, bookId, locked, maxVoices)
    }

    /** True once the job has done [chapterHref], so a plan exists. */
    suspend fun isDone(bookId: String, chapterHref: String): Boolean = database.doneChapters(bookId).keys.any { CastHrefs.same(it, chapterHref) }

    /** Null when the chapter is not done yet or its text cannot be read: the caller reads in the narrator's voice. */
    suspend fun pieces(
        bookId: String,
        filePath: String,
        chapterHref: String,
        sentences: List<String>,
        narratorVoice: String,
        pool: CastVoicePool,
    ): List<List<SpokenPiece>?>? {
        val key = database.doneChapters(bookId).keys.firstOrNull { CastHrefs.same(it, chapterHref) } ?: return null
        val rows = database.quotes(bookId, key)
        if (rows.isEmpty()) return null
        val text = chapterText(filePath, key) ?: return null
        val characters = database.characters(bookId)
        val choices = choices(bookId, characters, database.quoteCounts(bookId), pool, 6)
        val attributions = rows.map { r -> Attribution(r.characterId, r.confidence, if (r.source == "user") AttributionSource.User else AttributionSource.Rules) }
        return CastSentencePlanner.plan(text, sentences, rows.map { CastQuote(it.start, it.end) }, attributions, narratorVoice, pool, choices)
    }

    /** The quote of [chapterHref] the selected text lies in, or null when the cast found no quote there. */
    suspend fun quoteAt(bookId: String, filePath: String, chapterHref: String, before: String, selected: String): CastQuoteHit? {
        val key = database.doneChapters(bookId).keys.firstOrNull { CastHrefs.same(it, chapterHref) } ?: return null
        val text = chapterText(filePath, key) ?: return null
        val range = CastQuoteLocator.locate(text, before, selected) ?: return null
        val row = CastQuoteLocator.quoteAt(database.quotes(bookId, key), range) ?: return null
        return CastQuoteHit(key, row.start, row.end, text.substring(row.start, row.end), row.characterId, row.source == "user")
    }

    /**
     * "This is X": the quote [hit] was said by [characterId] (null: not spoken by anyone to voice), or by a new person named
     * [newName]. The correction is kept as the user's. When the words next to the quote name the speaker in a spelling the
     * cast did not know ("Lizzy"), that spelling is learned, and the chapters are put back to be found again with it
     * (the user's own corrections stay). Returns true when the chapters must be gone over again.
     */
    suspend fun thisIs(bookId: String, filePath: String, hit: CastQuoteHit, characterId: Long?, newName: String? = null): Boolean {
        val people = database.characters(bookId)
        var who = characterId
        var again = false
        val known = newName?.let { n -> people.firstOrNull { p -> p.aliases.any { it.equals(n.trim(), ignoreCase = true) } } }
        if (known != null) who = known.id
        else if (newName != null) {
            who = (people.maxOfOrNull { it.id } ?: 0L) + 1
            database.upsertCharacter(bookId, CastCharacterEntity(who, newName, setOf(newName), CastGender.Unknown.name, null, null, false))
            again = true
        }
        database.correctQuote(bookId, hit.chapterHref, CastQuoteEntity(hit.start, hit.end, who, 1.0, "user"))
        if ((newName == null || known != null) && who != null) {
            val text = chapterText(filePath, hit.chapterHref)
            val rows = database.quotes(bookId, hit.chapterHref)
            val index = rows.indexOfFirst { it.start == hit.start }
            if (text != null && index >= 0) {
                val cast = people.map { CastCharacter(it.id, it.name, it.aliases, CastGender.valueOf(it.gender), it.ageHint) }
                val chapter = CastChapter(text, rows.map { CastQuote(it.start, it.end) }, cast, CastMentionFinder.find(text, cast))
                val taught = CastCorrections.apply(chapter, emptyList(), index, who).characters
                for (c in taught) {
                    val before = people.first { it.id == c.id }
                    if (c.aliases == before.aliases) continue
                    // A name of someone of the other gender is not this person's spelling: the rule was wrong, not the name.
                    val owners = people.filter { it.id != c.id && it.aliases.any { a -> a in c.aliases } }
                    if (owners.any { it.gender != CastGender.Unknown.name && before.gender != CastGender.Unknown.name && it.gender != before.gender }) continue
                    database.upsertCharacter(bookId, before.copy(aliases = c.aliases))
                    // The spelling now names this person alone: it leaves the person the finder had made of it.
                    for (other in people) if (other.id != c.id && other.aliases.any { it in c.aliases }) {
                        database.upsertCharacter(bookId, other.copy(aliases = other.aliases - c.aliases))
                    }
                    again = true
                }
            }
        }
        if (again) database.reopenChapters(bookId)
        return again
    }

    private class Found : RuntimeException()

    private suspend fun chapterText(filePath: String, href: String): String? = textLock.withLock {
        cached?.takeIf { it.first == filePath && it.second == href }?.let { return@withLock it.third }
        var found: String? = null
        // The reader streams chapters in order; stop at the one asked for so a later chapter's text is never read.
        try {
            textReader.forEachChapterText(filePath) { h, text ->
                if (h == href) { found = text?.let(CastText::paragraphs); throw Found() }
            }
        } catch (_: Found) {
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
        found?.also { cached = Triple(filePath, href, it) }
    }
}
