package com.retro99.reader.domain.cast

/** The voices a cast can draw on, by gender, none being the narrator's. Ids are the engine's voice ids (`kokoro:11`...). */
class CastVoicePool(val female: List<String>, val male: List<String>, val generic: String)

/** The voice a character reads in: chosen by the user (locked) or by [CastVoiceAssigner]. */
data class CastVoiceChoice(val characterId: Long, val voiceId: String, val locked: Boolean)

object CastVoiceAssigner {
    /**
     * Gives the [maxVoices] characters with the most voiced quotes their own voice of their gender, deterministic for a
     * book ([seed]) so a book always sounds the same; the others, and characters of unknown gender, share the pool's
     * generic dialogue voice, which is never handed to a character, and are left out of the result. Locked user choices are kept and their voices are not handed out twice.
     */
    fun assign(
        characters: List<CastCharacter>,
        quoteCounts: Map<Long, Int>,
        pool: CastVoicePool,
        seed: String,
        locked: List<CastVoiceChoice> = emptyList(),
        maxVoices: Int = 6,
    ): List<CastVoiceChoice> {
        // The dialogue voice of unknown speakers is nobody's own: a quote read in it must not sound like a named character.
        val taken = (locked.map { it.voiceId } + pool.generic).toMutableSet()
        val out = ArrayList(locked)
        val lockedIds = locked.map { it.characterId }.toSet()
        val ranked = characters.filter { it.id !in lockedIds && (quoteCounts[it.id] ?: 0) > 0 && it.gender != CastGender.Unknown }
            .sortedWith(compareByDescending<CastCharacter> { quoteCounts[it.id] ?: 0 }.thenBy { it.id })
            .take((maxVoices - locked.size).coerceAtLeast(0))
        for (c in ranked) {
            val list = if (c.gender == CastGender.Female) pool.female else pool.male
            if (list.isEmpty()) continue
            val start = ((("$seed:${c.name}").hashCode() % list.size) + list.size) % list.size
            val voice = (list.indices).map { list[(start + it) % list.size] }.firstOrNull { it !in taken } ?: continue
            taken += voice
            out += CastVoiceChoice(c.id, voice, locked = false)
        }
        return out
    }
}

/** Which voice reads a piece of a sentence. */
class CastVoicePlan(
    private val narratorVoice: String,
    private val pool: CastVoicePool,
    choices: List<CastVoiceChoice>,
    private val attributions: List<Attribution?>,
) {
    private val byCharacter = choices.associate { it.characterId to it.voiceId }

    /** Narration reads in the narrator's voice; a quote in its speaker's voice, else in the generic dialogue voice. */
    fun voiceFor(piece: CastPiece): String {
        val q = piece.quoteIndex ?: return narratorVoice
        val who = attributions.getOrNull(q)?.characterId ?: return pool.generic
        return byCharacter[who] ?: pool.generic
    }

    /** The pieces of one sentence with the voice of each, adjacent pieces of one voice merged. */
    fun planSentence(start: Int, end: Int, quotes: List<CastQuote>): List<Pair<CastPiece, String>> {
        val out = ArrayList<Pair<CastPiece, String>>()
        for (p in splitAtQuotes(start, end, quotes)) {
            val v = voiceFor(p)
            val last = out.lastOrNull()
            if (last != null && last.second == v && last.first.end == p.start) out[out.lastIndex] = CastPiece(last.first.start, p.end, last.first.quoteIndex ?: p.quoteIndex) to v
            else out += p to v
        }
        return out
    }
}

/** "This is X": a user's correction of one quote, and what the job learns from it. */
object CastCorrections {
    data class Result(val attributions: List<Attribution?>, val characters: List<CastCharacter>)

    /**
     * Sets quote [index] to [characterId] (user source, confidence 1) and teaches the cast: when the text just beside the
     * quote names someone with a speech verb whose spelling is not yet an alias of [characterId], that spelling becomes one
     * (so a later "said Lizzy" resolves to Elizabeth). Null [characterId] marks the quote as narration-like: not voiced.
     */
    fun apply(chapter: CastChapter, attributions: List<Attribution?>, index: Int, characterId: Long?): Result {
        val updated = attributions.toMutableList().also {
            while (it.size <= index) it += null
            it[index] = Attribution(characterId, 1.0, AttributionSource.User)
        }
        if (characterId == null) return Result(updated, chapter.characters)
        val q = chapter.quotes.getOrNull(index) ?: return Result(updated, chapter.characters)
        val window = chapter.text.substring(maxOf(0, q.start - 160), minOf(chapter.text.length, q.end + 160))
        val spelled = chapter.mentions.filter { it.start >= maxOf(0, q.start - 160) && it.end <= minOf(chapter.text.length, q.end + 160) && it.characterId != characterId }
            .map { chapter.text.substring(it.start, it.end) }
        val hasVerb = Regex("\\b(said|replied|cried|answered|asked|returned|added|observed|exclaimed|continued)\\b").containsMatchIn(window)
        val chars = if (hasVerb && spelled.size == 1) chapter.characters.map { c ->
            if (c.id == characterId) c.copy(aliases = c.aliases + spelled.single()) else c
        } else chapter.characters
        return Result(updated, chars)
    }
}
