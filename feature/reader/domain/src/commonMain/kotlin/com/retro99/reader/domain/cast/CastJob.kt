package com.retro99.reader.domain.cast

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.database.api.cast.CastCharacterEntity
import com.retro99.database.api.cast.CastDatabase
import com.retro99.database.api.cast.CastQuoteEntity
import com.retro99.epub.api.EpubSpineReader
import com.retro99.epub.api.EpubTextReader
import com.retro99.epub.api.EpubWebManifestReader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.koin.core.annotation.Single

/** Cast stays off for 1.0 while speaker detection coverage is too low (QA-BUG-0511). */
const val CAST_MODE = false

/** The chapter text the cast works on: the reader's blocks (one '\n' apart) become paragraphs the quote finder reads. */
object CastText {
    fun paragraphs(text: String): String = text.replace(Regex("\n+"), "\n\n")
}

/** Where a name of [characters] stands in [text]: longest spelling first, never inside a longer word, ambiguous spellings left out. */
object CastMentionFinder {
    fun find(text: String, characters: List<CastCharacter>): List<CastMention> {
        val owners = HashMap<String, Long?>()
        for (c in characters) for (a in c.aliases) if (a.length >= 2) owners[a] = if (owners.containsKey(a) && owners[a] != c.id) null else c.id
        val spellings = owners.filterValues { it != null }.keys.sortedByDescending { it.length }
        if (spellings.isEmpty()) return emptyList()
        val regex = Regex("(?<![A-Za-z])(" + spellings.joinToString("|") { Regex.escape(it) } + ")(?![A-Za-z])")
        // Matched in pieces: on Android every match copies the whole text into the regex engine, so a long chapter takes minutes.
        // shortcut: a piece ends at a line break (else a space) after 16k characters; a name across that one cut is missed.
        val out = ArrayList<CastMention>()
        var from = 0
        while (from < text.length) {
            var to = minOf(text.length, from + 16_000)
            if (to < text.length) {
                val cut = text.indexOf('\n', to).let { if (it in 0..to + 4_000) it else text.indexOf(' ', to) }
                to = if (cut < 0) text.length else cut
            }
            for (m in regex.findAll(text.substring(from, to))) out += CastMention(owners.getValue(m.value)!!, from + m.range.first, from + m.range.last + 1)
            from = to
        }
        return out
    }
}

/**
 * Which text the speech-tag rules may read. They know English verbs ("said"), pronouns and titles only, so on any other language
 * they are not run: its quotes are still found and keep the generic dialogue voice.
 */
object CastLanguage {
    private val COMMON = setOf("the", "and", "of", "to", "a", "in", "was", "he", "she", "it", "that", "said", "you", "her", "his", "not", "with", "had")
    private const val SAMPLE = 20_000
    private const val ENOUGH_WORDS = 100

    /** Not a language: a book that says "und" or "mul" says nothing, so its text decides. */
    private val NOT_A_LANGUAGE = setOf("und", "mul", "zxx", "mis")

    /**
     * [declared] is the book's `dc:language`. A book that names another language by its code ("de", "sl-SI") is not English. One that
     * names English, none, or something that is no code ("und", "English (US)") is English when [text] reads as English. A text too
     * short to tell goes by the declared English, else by [bookIsEnglish] (what the book's longer text reads as), else is not English.
     */
    fun isEnglish(declared: String?, text: String, bookIsEnglish: Boolean? = null): Boolean {
        val d = declared?.trim()?.lowercase().orEmpty()
        val primary = d.split('-', '_', ' ', '(').first()
        val saysEnglish = primary == "en" || primary == "eng" || primary == "english"
        if (d.isNotEmpty() && !saysEnglish && primary.length in 2..3 && primary !in NOT_A_LANGUAGE) return false
        return reads(text) ?: (saysEnglish || bookIsEnglish == true)
    }

    /** Whether [text] reads as English; null when it is too short to tell. */
    fun reads(text: String): Boolean? {
        var words = 0
        var common = 0
        var i = 0
        val end = minOf(text.length, SAMPLE)
        while (i < end) {
            if (!text[i].isLetter()) { i++; continue }
            var j = i
            while (j < end && text[j].isLetter()) j++
            words++
            if (text.substring(i, j).lowercase() in COMMON) common++
            i = j
        }
        if (words < ENOUGH_WORDS) return null
        // English prose: about three words in ten are these; German, French, Spanish or Slovenian: under one in twenty
        return common * 100 >= words * 15
    }

    /** No answers: every quote keeps the generic dialogue voice. */
    val NO_RULES = object : Attributor { override suspend fun attribute(chapter: CastChapter): Map<Int, Long> = emptyMap() }
}

/** One chapter, quotes found and attributed. Pure but for the [Attributor] call. */
object CastChapterProcessor {
    class Result(val quotes: List<CastQuote>, val attributions: List<Attribution?>)

    /** [text] is [CastText.paragraphs] text. A continuation quote reads in the voice of the quote before it. */
    suspend fun process(text: String, characters: List<CastCharacter>, rules: Attributor, models: Attributor? = null, narrator: Long = 0): Result {
        val quotes = CastQuoteFinder.find(text)
        if (quotes.isEmpty()) return Result(quotes, emptyList())
        val chapter = CastChapter(text, quotes, characters, CastMentionFinder.find(text, characters), narrator)
        val scored = (rules as? SpeechTagRules)?.answers(chapter)
        val ruleAnswers = scored?.mapValues { it.value.characterId } ?: rules.attribute(chapter)
        val modelAnswers = models?.attribute(chapter)
        val decided = AttributionPolicy.combine(chapter, ruleAnswers, modelAnswers, scored?.mapValues { it.value.confidence }.orEmpty()).toMutableList()
        for (i in 1 until decided.size) if (quotes[i].continuation && decided[i] == null) decided[i] = decided[i - 1]
        return Result(quotes, decided)
    }
}

/**
 * A book's stored people carried over to the ones today's name rules find: a person who is still there keeps their id, voice and
 * lock (matched by name, then by spelling); one who is gone stays only when the user gave them a voice or a quote.
 */
object CastMigration {
    class Result(val characters: List<CastCharacterEntity>, /** old id to the id of the person it was folded into, where they differ */ val remap: Map<Long?, Long>)

    /** [userTargets] are the people the user's own quotes name. */
    fun migrate(old: List<CastCharacterEntity>, found: List<CastCharacterEntity>, userTargets: List<Long?>): Result {
        val taken = HashMap<Long, CastCharacterEntity>() // found id to the old person who claims it first
        val claimed = HashMap<Long, Long>() // old id to found id
        fun match(o: CastCharacterEntity): CastCharacterEntity? {
            val n = o.name.lowercase()
            found.firstOrNull { it.name.lowercase() == n }?.let { return it }
            return found.filter { f -> f.aliases.any { it.lowercase() == n } || o.aliases.any { a -> a.lowercase() == f.name.lowercase() } }.singleOrNull()
        }
        for (o in old.sortedBy { it.id }) match(o)?.let { f -> claimed[o.id] = f.id; if (f.id !in taken) taken[f.id] = o }
        var next = maxOf(old.maxOfOrNull { it.id } ?: 0, found.maxOfOrNull { it.id } ?: 0) + 1
        val newIds = HashMap<Long, Long>()
        val out = found.map { f ->
            val o = taken[f.id]
            val id = o?.id ?: next++
            newIds[f.id] = id
            if (o == null) f.copy(id = id) else f.copy(id = id, voiceId = o.voiceId, voiceLocked = o.voiceLocked)
        }.toMutableList()
        val remap = HashMap<Long?, Long>()
        val keep = userTargets.toSet()
        for (o in old) {
            val target = claimed[o.id]?.let(newIds::getValue)
            if (target != null) { if (target != o.id) remap[o.id] = target; continue }
            if (o.voiceLocked || o.id in keep) out += o
        }
        return Result(out, remap)
    }
}

/**
 * The cast of one book, one chapter at a time: who the people are (from the whole text, once), then each chapter's quotes
 * and speakers into the database. A chapter that is done is skipped, so a stopped run goes on where it stopped; the
 * characters are kept, so a user's merge or voice survives a rerun.
 */
@Single
class CastJob(
    private val textReader: EpubTextReader,
    private val spineReader: EpubSpineReader,
    private val database: CastDatabase,
    private val manifest: EpubWebManifestReader,
) {
    sealed interface Outcome {
        data class Done(val chapters: Int, val characters: Int) : Outcome
        /** The book's text could not be read (not an EPUB, encrypted, missing). */
        data object Unreadable : Outcome
    }

    suspend fun run(bookId: String, filePath: String, rules: Attributor = SpeechTagRules(talk = CastTalk.ENABLED), onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): Outcome {
        val hrefs = spineReader.readReadingOrderHrefs(filePath).get()
        val language = manifest.readLanguage(filePath).get()
        var characters = database.characters(bookId)
        val stored = database.doneChapters(bookId)
        // The cast was found by the rules of the newest chapter's revision; no chapter yet, or an older revision: find the names again.
        val upgrade = characters.isNotEmpty() && (stored.values.maxOrNull() ?: 0) / REVISION_STEP < RULES_REVISION
        val old = if (upgrade) characters else emptyList()
        var bookEnglish: Boolean? = null
        // The chapters the naming pass already read, kept so the quote pass does not read the book a second time.
        var kept: List<Pair<String, String?>>? = null
        if (characters.isEmpty() || upgrade) {
            val joined = StringBuilder()
            val seen = ArrayList<Pair<String, String?>>()
            var truncated = false
            var read = 0
            val naming = textReader.forEachChapterText(filePath) { href, text ->
                currentCoroutineContext().ensureActive()
                val paragraphs = text?.let(CastText::paragraphs)
                // shortcut: names come from the first NAME_SAMPLE_CHARS of the book, a huge book's later cast is found only when named early.
                if (joined.length < NAME_SAMPLE_CHARS && paragraphs != null) { joined.append(paragraphs).append("\n\n"); seen += href to paragraphs } else if (paragraphs != null) truncated = true else seen += href to null
                onProgress(++read, maxOf(hrefs?.size ?: 0, read))
            }
            if (naming.getError() != null) return Outcome.Unreadable
            if (!truncated) kept = seen
            val (found, _) = CastNameFinder.find(joined.toString())
            bookEnglish = CastLanguage.reads(joined.toString())
            val fresh = found.map { CastCharacterEntity(it.id, it.name, it.aliases, it.gender.name, it.ageHint, null, false) }
            val user = if (upgrade) stored.keys.flatMap { h -> database.quotes(bookId, h).filter { it.source == "user" }.map { h to it } } else emptyList()
            val migrated = CastMigration.migrate(old, fresh, user.map { it.second.characterId })
            characters = migrated.characters
            database.saveCharacters(bookId, characters)
            // a correction whose person got another id goes to the person it named
            for ((href, q) in user) migrated.remap[q.characterId]?.let { database.correctQuote(bookId, href, q.copy(characterId = it)) }
        }
        val reuse = kept
        val people = characters.map { CastCharacter(it.id, it.name, it.aliases, CastGender.valueOf(it.gender), it.ageHint) }
        val done = database.doneChapters(bookId).filterValues { it >= RULES_REVISION * REVISION_STEP }.keys.toMutableSet()
        val total = maxOf(hrefs?.size ?: done.size, reuse?.size ?: 0)
        var count = done.size
        if (reuse == null) onProgress(count, total)
        // Who tells the book as "I" is seen only over the whole book, so it is read before the chapters (a second read when the names were stored already).
        val telling = CastNarrator()
        if (reuse != null) reuse.forEach { (_, paragraphs) -> if (paragraphs != null) telling.add(paragraphs, people) }
        else if (hrefs == null || !done.containsAll(hrefs)) textReader.forEachChapterText(filePath) { _, text -> text?.let(CastText::paragraphs)?.let { telling.add(it, people) } }
        val narrator = telling.narrator()
        val chapter: suspend (String, String?) -> Unit = { href, paragraphs ->
            currentCoroutineContext().ensureActive()
            if (href !in done && paragraphs != null) {
                // the rules read English only: any other chapter keeps its quotes and gets no speaker
                if (bookEnglish == null) bookEnglish = CastLanguage.reads(paragraphs)
                val result = CastChapterProcessor.process(paragraphs, people, if (CastLanguage.isEnglish(language, paragraphs, bookEnglish)) rules else CastLanguage.NO_RULES, narrator = narrator)
                val rows = result.quotes.mapIndexed { i, q ->
                    val a = result.attributions.getOrNull(i)
                    CastQuoteEntity(q.start, q.end, a?.characterId, a?.confidence ?: 0.0, (a?.source ?: AttributionSource.Rules).name.lowercase())
                }
                database.saveChapter(bookId, href, rows, RULES_REVISION * REVISION_STEP)
                done += href
                count++
                if (reuse == null) onProgress(count, maxOf(total, count))
            }
        }
        val read = if (reuse != null) { reuse.forEach { (href, paragraphs) -> chapter(href, paragraphs) }; null }
        else textReader.forEachChapterText(filePath) { href, text -> chapter(href, text?.let(CastText::paragraphs)) }
        if (reuse != null) onProgress(count, maxOf(total, count))
        if (read?.getError() != null) return Outcome.Unreadable
        return Outcome.Done(count, characters.size)
    }

    companion object {
        private const val NAME_SAMPLE_CHARS = 3_000_000
        /**
         * Raised whenever the rules get better: a chapter stored by rules older than this is found again (the user's corrections
         * stay). A chapter's stored revision is this times [REVISION_STEP], plus one for each correction made in it.
         */
        const val RULES_REVISION = 8
        const val REVISION_STEP = 1000
    }
}
