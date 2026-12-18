package com.retro99.reader.domain.cast

enum class CastGender { Male, Female, Unknown }

/** A named person of one book. [aliases] are the spellings that name them in the text ("Mr. Darcy", "Darcy"). */
data class CastCharacter(
    val id: Long,
    val name: String,
    val aliases: Set<String>,
    val gender: CastGender = CastGender.Unknown,
    /** "old", "young" or null, from words next to the name. */
    val ageHint: String? = null,
)

/** A mention of a character's alias at [start] until [end] in the chapter text. */
data class CastMention(val characterId: Long, val start: Int, val end: Int)

/**
 * Finds the people of a book from its text: capitalised words that are rarely seen in lower case (the X-Ray idea), joined
 * with their titles (Mr, Mrs, Lady, Colonel...), then merged ("Mr. Darcy" and "Darcy", "Elizabeth" and "Elizabeth Bennet").
 * A bare family name is not merged into a first-name entity, because Jane and Elizabeth are both Bennet.
 */
object CastNameFinder {
    private val titleGender = mapOf(
        "mr" to CastGender.Male, "sir" to CastGender.Male, "lord" to CastGender.Male, "master" to CastGender.Male,
        "mrs" to CastGender.Female, "miss" to CastGender.Female, "ms" to CastGender.Female, "lady" to CastGender.Female,
        "colonel" to CastGender.Unknown, "captain" to CastGender.Unknown, "dr" to CastGender.Unknown, "doctor" to CastGender.Unknown,
        "major" to CastGender.Unknown, "general" to CastGender.Unknown, "professor" to CastGender.Unknown,
        "madame" to CastGender.Female, "mademoiselle" to CastGender.Female, "countess" to CastGender.Female, "duchess" to CastGender.Female,
        "signora" to CastGender.Female, "frau" to CastGender.Female,
        "monsieur" to CastGender.Male, "count" to CastGender.Male, "duke" to CastGender.Male, "signor" to CastGender.Male, "herr" to CastGender.Male,
    )
    private val stop = setOf(
        "Oh", "Yes", "No", "Well", "Lord", "God", "Heaven", "Good", "Dear", "Pray", "Why", "What", "Ah", "Come", "Now", "But",
        "Then", "And", "Thank", "Poor", "How", "Do", "Let", "Look", "See", "Here", "There", "I", "English", "French",
        "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday", "Christmas",
        "Tis", "Twas", "Ladyship", "Lordship", "Majesty", "Highness", "Excellency",
    )
    /** "Lady Catherine de Bourgh" is one name: a particle between two name words does not end it. */
    private val particles = setOf("de", "von", "van", "der", "den", "la", "le", "du", "di", "da")
    /** Pet forms that mean the same person as the full first name ("Lizzy" is Elizabeth). Only unambiguous ones. */
    private val nicknames = mapOf(
        "lizzy" to "elizabeth", "lizzie" to "elizabeth", "eliza" to "elizabeth", "liz" to "elizabeth", "beth" to "elizabeth", "betsy" to "elizabeth",
        "charlie" to "charles", "harry" to "henry", "jack" to "john", "tom" to "thomas", "will" to "william", "bill" to "william",
        "ned" to "edward", "fanny" to "frances", "peggy" to "margaret",
    )
    /** Titles that mean the same in another language: "Monsieur Poirot" is "Mr. Poirot". */
    private val sameTitle = mapOf("monsieur" to "mr", "signor" to "mr", "herr" to "mr", "madame" to "mrs", "signora" to "mrs", "frau" to "mrs", "mademoiselle" to "miss")
    private fun canon(first: String): String = first.lowercase().let { nicknames[it] ?: it }
    private class Token(val text: String, val start: Int, val end: Int)

    private fun isAsciiLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'

    /**
     * Words: letters, with an inner apostrophe and more letters kept ("Bennet's"), a trailing 's dropped. Scanned by hand: on Android
     * `Regex.findAll` copies the whole text into the regex engine again for every match, which made a book take minutes.
     */
    private fun tokens(text: String): List<Token> {
        val out = ArrayList<Token>(text.length / 5)
        var i = 0
        while (i < text.length) {
            if (!isAsciiLetter(text[i])) { i++; continue }
            var j = i + 1
            while (j < text.length) {
                if (isAsciiLetter(text[j])) j++
                else if ((text[j] == '\'' || text[j] == '’') && j + 1 < text.length && isAsciiLetter(text[j + 1])) j += 2
                else break
            }
            val w = text.substring(i, j)
            val bare = if (w.endsWith("'s") || w.endsWith("’s")) w.dropLast(2) else w
            out += Token(bare, i, i + bare.length)
            i = j
        }
        return out
    }

    /** Characters (ids from 1) and every place they are named, in text order. */
    fun find(text: String): Pair<List<CastCharacter>, List<CastMention>> {
        val toks = tokens(text)
        val lowerCount = HashMap<String, Int>()
        val capMid = HashMap<String, Int>()
        for ((i, t) in toks.withIndex()) {
            if (t.text[0].isLowerCase()) lowerCount[t.text] = (lowerCount[t.text] ?: 0) + 1
            else if (!startsSentence(text, t.start) && i > 0) capMid[t.text] = (capMid[t.text] ?: 0) + 1
        }
        val names = capMid.filter { (w, c) ->
            c >= 3 && w !in stop && w.lowercase() !in titleGender &&
                c.toDouble() / (c + (lowerCount[w.lowercase()] ?: 0)) >= 0.8
        }.keys
        data class Run(val form: String, val core: List<String>, val title: String?, val start: Int, val end: Int)
        val runs = ArrayList<Run>()
        var i = 0
        while (i < toks.size) {
            var j = i
            var title: String? = null
            while (j < toks.size && toks[j].text[0].isUpperCase() && toks[j].text.lowercase() in titleGender) { title = toks[j].text.lowercase().let { sameTitle[it] ?: it }; j++ }
            var k = j
            fun spaced(a: Int) = text.substring(toks[a - 1].end, toks[a].start) == " "
            while (k < toks.size && (k == j || spaced(k))) {
                if (toks[k].text in names) { k++; continue }
                // "Catherine de Bourgh", "Mr. van der Luyden": one or two particles between name words, or between a title and a name
                var m = k
                while (m < toks.size && m - k < 2 && toks[m].text in particles && (m == k || spaced(m))) m++
                if (m == k || (k == j && title == null) || m >= toks.size || toks[m].text !in names || !spaced(m)) break
                k = m + 1
            }
            if (k > j) {
                val core = (j until k).map { toks[it].text }
                runs += Run(text.substring(toks[i].start, toks[k - 1].end).replace(SPACES, " "), core, title, toks[i].start, toks[k - 1].end)
                i = k
            } else i = if (j > i) j else i + 1
        }
        class Ent(var core: List<String>, var title: String?, var gender: CastGender, var bare: Boolean, val forms: LinkedHashMap<String, Int> = LinkedHashMap())
        val ents = ArrayList<Ent>()
        val byForm = HashMap<String, Int>()
        val counts = runs.groupingBy { it.form }.eachCount()
        val formRuns = runs.groupBy { it.form }
        // What a name without a title can stand for: the family names seen after a first name, the titles seen before a name.
        val fullByFirst = HashMap<String, HashSet<List<String>>>()
        val titlesOf = HashMap<List<String>, HashSet<String>>()
        val coreCount = runs.groupingBy { it.core }.eachCount()
        for ((_, rs) in formRuns) {
            val r = rs[0]
            // seen twice: a chapter heading ("Anne Says Her Prayers") is not a family
            if (r.core.size > 1 && coreCount.getValue(r.core) >= 2) fullByFirst.getOrPut(r.core[0]) { HashSet() } += r.core
            if (r.title != null) titlesOf.getOrPut(r.core) { HashSet() } += r.title
        }
        fun oneFamily(first: String) = (fullByFirst[first]?.size ?: 0) <= 1
        for (form in counts.keys.sortedByDescending { counts[it] }) {
            val r = formRuns.getValue(form)[0]
            var title = r.title
            var gender = titleGender[title ?: ""] ?: CastGender.Unknown
            if (title == null) {
                // "Charles" beside Charles Musgrove and Charles Hayter is neither for sure: nobody's, so the quote keeps the generic voice
                if (r.core.size == 1 && !oneFamily(r.core[0])) continue
                val titles = titlesOf[r.core].orEmpty()
                if (titles.size >= 2) {
                    // "Sowerberry" beside Mr. and Mrs. Sowerberry is the man; beside Miss and Mrs. Morland it is nobody's
                    title = titles.singleOrNull { titleGender[it] != CastGender.Female } ?: continue
                    gender = titleGender[title] ?: CastGender.Unknown
                } else if (titles.size == 1) {
                    // "Archer ... he" is not Mrs. Archer, "Elizabeth ... she" is Miss Elizabeth
                    gender = genderOf(text, formRuns.getValue(form).map { it.end })
                }
            }
            val hit = ents.indexOfFirst { e ->
                val sameTitle = title == null || e.title == null || title == e.title
                val sameSex = gender == CastGender.Unknown || e.gender == CastGender.Unknown || gender == e.gender
                sameTitle && sameSex && (r.core == e.core ||
                    // "Lizzy" is Elizabeth; "Tom" is not Sir Thomas
                    (r.core.size == 1 && e.core.size == 1 && title == null && e.bare && canon(r.core[0]) == canon(e.core[0])) ||
                    // "Elizabeth" and "Elizabeth Bennet"; "Sir John" and "John Dashwood" only when no other John has a family name
                    (maxOf(r.core.size, e.core.size) > 1 && r.core[0] == e.core[0] && r.core.size != e.core.size && (oneFamily(r.core[0]) || (title != null && title == e.title))) ||
                    (title != null && r.core.size == 1 && e.core.last() == r.core[0] && e.title != null))
            }
            val idx = if (hit >= 0) hit else { ents += Ent(r.core, title, gender, false); ents.size - 1 }
            val e = ents[idx]
            if (e.title == null && title != null) e.title = title
            if (e.gender == CastGender.Unknown) e.gender = gender
            if (r.title == null && r.core.size == 1) e.bare = true
            e.forms[form] = counts.getValue(form)
            byForm[form] = idx
        }
        val people = ents.indices.filter { ix ->
            val mine = runs.filter { byForm[it.form] == ix }
            mine.isNotEmpty() && isPerson(text, ents[ix].title != null, ents[ix].core, mine.map { it.start to it.end }, names)
        }
        val idOf = people.withIndex().associate { (n, ix) -> ix to (n + 1).toLong() }
        val characters = people.map { ix ->
            val e = ents[ix]
            val mentionsEnd = runs.filter { byForm[it.form] == ix }.map { it.end }
            val g = titleGender[e.title ?: ""]?.takeIf { it != CastGender.Unknown } ?: genderOf(text, mentionsEnd)
            CastCharacter(idOf.getValue(ix), e.forms.keys.first(), e.forms.keys.toSet(), g)
        }
        val mentions = runs.mapNotNull { r -> byForm[r.form]?.let { idOf[it] }?.let { CastMention(it, r.start, r.end) } }
        return characters to mentions
    }

    /**
     * Whether a name is a person and not a place, a plural family ("the Lucases") or a word that is only capitalised. Signals:
     * an honorific, a speech tag beside the name, or "he/she" agreeing after most mentions (at least four of them, seven in ten
     * the same). A name that mostly follows "in/at/to/from/of" and has no honorific and no speech tag is a place.
     */
    private fun isPerson(text: String, titled: Boolean, core: List<String>, spans: List<Pair<Int, Int>>, names: Set<String>): Boolean {
        val last = core.last()
        if (core.size == 1 && last.length > 3 && ((last.endsWith("s") && last.dropLast(1) in names) || (last.endsWith("es") && last.dropLast(2) in names))) return false
        val speech = spans.count { (a, b) -> nextToSpeechVerb(text, a, b) }
        if (speech > 0) return true
        if (titled) return true
        val placeLike = spans.count { (a, _) -> AFTER_PLACE_WORD.containsMatchIn(text.substring(maxOf(0, a - 12), a)) } * 10 >= spans.size * 4
        if (placeLike) return false
        val (m, f) = pronounCounts(text, spans.map { it.second })
        val hits = m + f
        return hits >= 4 && maxOf(m, f) * 10 >= hits * 7
    }

    private fun nextToSpeechVerb(text: String, start: Int, end: Int): Boolean =
        SPEECH_VERB_BEFORE.containsMatchIn(text.substring(maxOf(0, start - 14), start)) || SPEECH_VERB_AFTER.containsMatchIn(text.substring(end, minOf(text.length, end + 14)))

    private fun startsSentence(text: String, at: Int): Boolean {
        var p = at - 1
        while (p >= 0 && (text[p] == ' ' || text[p] == '"' || text[p] == '“' || text[p] == '‘' || text[p] == '\'')) p--
        if (p >= 0 && text[p] == '.' && ABBREVIATION.containsMatchIn(text.substring(maxOf(0, p - 5), p + 1))) return false
        return p < 0 || text[p] == '.' || text[p] == '!' || text[p] == '?' || text[p] == '\n' || text[p] == ':'
    }

    /** How many mentions have a "he" (first) and a "she" (second) right after them, inside the same sentence. */
    private fun pronounCounts(text: String, ends: List<Int>): Pair<Int, Int> {
        var m = 0; var f = 0
        for (e in ends) {
            val after = text.substring(e, minOf(text.length, e + 60)).lowercase().split('.', '!', '?', ';', '\n').first()
            val p = PRONOUN.find(after)?.value ?: continue
            if (p == "he" || p == "his" || p == "him") m++ else f++
        }
        return m to f
    }

    /** Gender by the first he/she right after each mention, inside the same sentence. */
    private fun genderOf(text: String, ends: List<Int>): CastGender {
        val (m, f) = pronounCounts(text, ends)
        return if (m > f * 1.5 && m > 0) CastGender.Male else if (f > m * 1.5 && f > 0) CastGender.Female else CastGender.Unknown
    }
}

private val ABBREVIATION = Regex("(?i)\\b(mr|mrs|ms|dr|st)\\.$")
private val PRONOUN = Regex("\\b(he|his|him|she|her|hers)\\b")
private val SPACES = Regex("\\s+")
private val AFTER_PLACE_WORD = Regex("(?i)\\b(in|at|near|from|to|towards|through|of|for)\\s+(the\\s+)?$")

private const val VERBS = "said|says|replied|cried|answered|asked|returned|added|observed|exclaimed|continued|resumed|rejoined|repeated|whispered|muttered|murmured|shouted|called|remarked|responded|inquired|enquired|demanded|began|interrupted|suggested|declared|protested|laughed|sighed|spoke|urged|persisted|retorted|growled|snapped|stammered|faltered|pursued|insisted|admitted|agreed"
internal val SPEECH_VERB_BEFORE = Regex("\\b($VERBS)\\s+$")
internal val SPEECH_VERB_AFTER = Regex("^\\s*,?\\s*($VERBS)\\b")
internal val SPEECH_VERBS = Regex("\\b($VERBS)\\b")
