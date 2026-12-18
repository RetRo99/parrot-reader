package com.retro99.reader.domain.cast

/**
 * Reads one chapter's speech tags by their grammar, not by what name stands nearest: "said Mr. Darcy", "Elizabeth replied",
 * "he withdrew his eyes and coldly said," before a quote, the tag a paragraph ends on before the quote that opens the next.
 * A tag whose subject is not a name ("said the housekeeper, watching Oliver") is still read as a tag, so the name beside it
 * is not taken for the speaker.
 */
internal class CastTagEngine(private val chapter: CastChapter) {
    private val text = chapter.text
    private val quotes = chapter.quotes
    private val people = chapter.characters.associateBy { it.id }
    private val mentionAt = HashMap<Int, CastMention>(chapter.mentions.size * 2).also { m -> for (x in chapter.mentions) m[x.start] = x }

    /** A paragraph, or a speech that runs over several (each opens a quote, only the last closes it). Quotes [first]..[last], none when first > last. */
    private class Para(val start: Int, var end: Int, val first: Int, var last: Int)

    private val paras = ArrayList<Para>()
    private val paraOf = IntArray(quotes.size)

    /** Who a tag names: a person, "he" or "she", a description ("the old lady", "her father") or the narrator ("I"). */
    private class Subj(val kind: Int, val id: Long, val gender: CastGender, val desc: String, val rule: String, val at: Int, val cap: Double = 1.0) {
        fun key(): String = when (kind) { NAMED -> "n$id"; PRON -> "p$gender"; FIRST -> "i"; else -> "d$desc" }
        /** The same speaker for another quote, by [rule], and no surer than the tag it was taken from ([cap]). */
        fun with(rule: String, cap: Double) = Subj(kind, id, gender, desc, rule, at, cap)
    }

    /** A word of narration, or a whole name ([id] > 0). [gap] is what stood before it: 0 spaces, 1 a comma or dash, 2 a sentence or clause end. */
    private class Tok(val word: String, val start: Int, val end: Int, val id: Long, val gap: Int, val possessive: Boolean) {
        val tight get() = gap == 0
    }

    init {
        var q = 0
        var at = 0
        while (at <= text.length) {
            val gap = text.indexOf("\n\n", at)
            val end = if (gap < 0) text.length else gap
            val first = q
            while (q < quotes.size && quotes[q].start < end) q++
            val last = paras.lastOrNull()
            if (first < q && quotes[first].continuation && last != null && last.first <= last.last) { last.end = end; last.last = q - 1 }
            else paras += Para(at, end, first, q - 1)
            for (i in first until q) paraOf[i] = paras.size - 1
            if (gap < 0) break
            at = gap + 2
        }
    }

    /** For the evaluation: what the tag of each quote was read as ("pFemale b-sv", "dold lady a-vs"), for quotes that have one. */
    val tagOf = HashMap<Int, String>()

    /** For the evaluation: every sign [infer] had for a quote and the person it names ("he:subj" to 12), the ones not used to answer included. */
    val signsOf = HashMap<Int, Map<String, Long>>()
    private val lab = HashMap<Int, Map<String, Long>>()

    private var subj: Array<Subj?> = emptyArray()
    private var speech = BooleanArray(0)
    private var turns: Array<Turn> = emptyArray()

    /** The tags as written and one speaker per paragraph: what [run] and [narratorSigns] both start from. */
    private fun prepare() {
        if (turns.isNotEmpty() || paras.isEmpty()) return
        val n = quotes.size
        val subj = arrayOfNulls<Subj>(n)
        val speech = BooleanArray(n) { isSpeech(it) }
        for (i in 0 until n) if (speech[i]) subj[i] = directTag(i)
        for (i in 0 until n) subj[i]?.let { tagOf[i] = it.key() + " " + it.rule }
        // One paragraph, one speaker: the quotes beside a tagged one are the same person's, unless two people are tagged in it.
        val turns = Array(paras.size) { Turn() }
        for ((pi, p) in paras.withIndex()) {
            if (p.first > p.last) continue
            val turn = turns[pi]
            turn.speech = (p.first..p.last).any { speech[it] }
            val tagged = (p.first..p.last).mapNotNull { subj[it] }
            val one = single(tagged)
            turn.mixed = tagged.isNotEmpty() && one == null
            if (one == null) continue
            turn.subj = one
            if (one.kind == NAMED) { turn.who = one.id; turn.rule = one.rule; turn.sure = true }
            // "said I" inside a speech that runs over paragraphs is the "I" of a story somebody tells, not of the book
            if (one.kind == FIRST && (p.first..p.last).none { quotes[it].continuation || quotes[it].unclosed }) { turn.who = NARRATOR; turn.sure = true }
            // a quote beside a tagged one is no surer than that tag
            val cap = tagged.filter { it.key() == one.key() }.maxOf { confidence(it.rule) }
            for (i in p.first..p.last) {
                if (!speech[i]) continue
                val own = subj[i]
                subj[i] = if (own == null) one.with("para", cap) else if (own.kind != NAMED && one.kind == NAMED) one.with(own.rule + "+name", cap) else own
            }
        }
        this.subj = subj; this.speech = speech; this.turns = turns
    }

    /**
     * For [CastNarrator]: who the paragraphs of talk next to an "I said" call by name (person to times), and how often the
     * narration itself names each person (a narrator does not call themself "Jake").
     */
    fun narratorSigns(votes: HashMap<Long, Int>, narrated: HashMap<Long, Int>) {
        prepare()
        for (pi in turns.indices) {
            if (turns[pi].who != NARRATOR) continue
            for (k in intArrayOf(pi - 1, pi + 1)) {
                if (k !in turns.indices || !turns[k].speech || turns[k].who == NARRATOR) continue
                vocative(k)?.let { votes[it] = (votes[it] ?: 0) + 1 }
            }
        }
        var q = 0
        for (m in chapter.mentions) {
            while (q < quotes.size && quotes[q].end <= m.start) q++
            if (q >= quotes.size || quotes[q].start > m.start) narrated[m.characterId] = (narrated[m.characterId] ?: 0) + 1
        }
    }

    fun run(): Map<Int, RuleAnswer> {
        prepare()
        val n = quotes.size
        val subj = subj
        val speech = speech
        val turns = turns
        // "I said": the narrator, once the talk beside such tags shows who that is.
        val me = chapter.narrator
        if (me > 0) for (turn in turns) if (turn.who == NARRATOR) { turn.who = me; turn.rule = "i" }
        // Tags with "he", "she" or a description, and quotes with no tag: who the talk around them and the words beside them point to.
        // Scenes: talk with no more than one paragraph of narration between its paragraphs. Who is there: the speakers known so far and the people its narration names.
        val sceneOf = IntArray(paras.size)
        val named = ArrayList<HashSet<Long>>()
        var gap = SCENE_GAP
        for ((pi, p) in paras.withIndex()) {
            if (turns[pi].speech) { if (gap >= SCENE_GAP) named += HashSet<Long>(); gap = 0 } else gap++
            sceneOf[pi] = named.size - 1
            if (named.isEmpty() || gap >= SCENE_GAP) continue
            var from = p.start
            for (i in p.first..p.last) { for (t in toks(from, quotes[i].start)) if (t.id > 0 && !t.possessive) named.last() += t.id; from = quotes[i].end }
            for (t in toks(from, p.end)) if (t.id > 0 && !t.possessive) named.last() += t.id
        }
        for (pass in 0 until 3) {
            val scenes = Array(named.size) { Scene(named[it]) }
            for (pi in paras.indices) if (turns[pi].speech && turns[pi].who > 0) scenes[sceneOf[pi]].let { it.cast += turns[pi].who; it.sure++ }
            val found = ArrayList<Triple<Int, Long, String>>()
            for (pi in paras.indices) {
                val turn = turns[pi]
                if (!turn.speech || turn.mixed || turn.who != 0L) continue
                val s = turn.subj
                if (s != null && s.kind != PRON && s.kind != DESC) continue
                val (id, rule) = infer(pi, s, turns, scenes[sceneOf[pi]]) ?: continue
                // "~": found only once an earlier answer of this kind was taken as known
                found += Triple(pi, id, if (pass == 0 || (turn.guess == id && turn.rule == rule)) rule else "$rule~")
            }
            var gained = false
            for ((pi, id, rule) in found) {
                val turn = turns[pi]
                turn.rule = rule
                turn.capped = -1.0
                turn.guess = id
                if (confidence(rule) >= SpeechTagRules.MIN_CONFIDENCE) { turn.who = id; turn.sure = true; gained = true }
            }
            // "said the Jew": when the talk around such tags points to one person again and again in this chapter, it is that person every time.
            // It is no surer than the weakest of the three answers it needed (the surest three of its votes): agreeing guesses can share one cause ("the old woman" beside Rachael).
            val byDesc = HashMap<String, HashMap<Long, Int>>()
            val seen = HashMap<Pair<String, Long>, ArrayList<Double>>()
            for (turn in turns) {
                val d = turn.subj?.takeIf { it.kind == DESC }?.desc ?: continue
                val id = if (turn.who > 0) turn.who else turn.guess
                if (id <= 0) continue
                byDesc.getOrPut(d) { HashMap() }.let { it[id] = (it[id] ?: 0) + 1 }
                seen.getOrPut(d to id) { ArrayList() } += turn.confidence()
            }
            for (turn in turns) {
                val d = turn.subj?.takeIf { it.kind == DESC }?.desc ?: continue
                if (turn.who != 0L) continue
                val votes = byDesc[d] ?: continue
                val top = votes.maxByOrNull { it.value } ?: continue
                if (top.value >= 3 && top.value * 5 >= votes.values.sum() * 4) {
                    turn.capped = minOf(confidence("desc"), seen.getValue(d to top.key).sortedDescending()[2])
                    turn.rule = "desc"; turn.guess = top.key
                    if (turn.capped >= SpeechTagRules.MIN_CONFIDENCE) { turn.who = top.key; turn.sure = true; gained = true }
                }
            }
            if (!gained) break
        }
        val out = HashMap<Int, RuleAnswer>()
        for (i in 0 until n) {
            val s = subj[i]
            if (s != null && s.kind == NAMED) { out[i] = RuleAnswer(s.id, s.rule, minOf(confidence(s.rule), s.cap)); continue }
            if (!speech[i]) continue
            val turn = turns[paraOf[i]]
            val id = if (turn.who > 0) turn.who else turn.guess
            if (id > 0 && turn.rule.isNotEmpty() && !turn.mixed) out[i] = RuleAnswer(id, turn.rule, turn.confidence())
            lab[paraOf[i]]?.let { signsOf[i] = it }
        }
        return out
    }

    /** After [run]: every paragraph of talk as [CastTalk] reads it. [answers] is what [run] returned. */
    fun talkTurns(answers: Map<Int, RuleAnswer>): List<TalkTurn> {
        val out = ArrayList<TalkTurn>()
        var between = ArrayList<Long>()
        var lastPara = -1
        for ((pi, p) in paras.withIndex()) {
            val turn = turns[pi]
            if (p.first > p.last || !turn.speech) {
                for (t in toks(p.start, p.end)) if (t.id > 0 && !t.possessive) between += t.id
                continue
            }
            val narr = ArrayList<Long>()
            var from = p.start
            for (i in p.first..p.last) { for (t in toks(from, quotes[i].start)) if (t.id > 0 && !t.possessive) narr += t.id; from = quotes[i].end }
            for (t in toks(from, p.end)) if (t.id > 0 && !t.possessive) narr += t.id
            val said = HashSet<Long>()
            for (i in p.first..p.last) for (m in mentionsIn(quotes[i].start, quotes[i].end)) said += m.characterId
            val sure = (p.first..p.last).mapNotNull { i -> answers[i]?.takeIf { it.confidence >= SpeechTagRules.MIN_CONFIDENCE }?.characterId }.distinct()
            val unsure = (p.first..p.last).firstNotNullOfOrNull { i -> answers[i]?.takeIf { it.confidence < SpeechTagRules.MIN_CONFIDENCE } }
            val s = turn.subj
            out += TalkTurn(
                first = p.first,
                open = if (turn.mixed || sure.isNotEmpty()) emptyList() else (p.first..p.last).filter { speech[it] },
                gap = pi - lastPara - 1,
                tag = when (s?.kind) { null -> TalkTurn.NO_TAG; PRON -> TalkTurn.HE_SHE; DESC -> TalkTurn.DESCRIBED; FIRST -> TalkTurn.FIRST_PERSON; else -> TalkTurn.NAME },
                gender = s?.gender ?: CastGender.Unknown,
                anchor = when { turn.mixed || sure.size > 1 -> CastTalk.OTHER; sure.size == 1 -> sure[0]; s?.kind == FIRST -> CastTalk.NARRATOR; else -> TalkTurn.NONE },
                guess = unsure?.characterId ?: 0L, guessRule = unsure?.rule.orEmpty(), guessConfidence = unsure?.confidence ?: 0.0,
                narr = narr, before = between, voc = vocative(pi) ?: 0L, said = said, length = p.end - p.start,
            )
            between = ArrayList()
            lastPara = pi
        }
        return out
    }

    /** A stretch of talk: [cast] spoke in it for sure ([sure] paragraphs), [named] are the people its narration names. */
    private class Scene(val named: Set<Long>) { val cast = HashSet<Long>(); var sure = 0 }

    /** One paragraph of talk: who says it ([who] > 0 a person, [NARRATOR], 0 not known), by which rule. */
    private inner class Turn {
        /** A confidence lower than the rule's own, when the answer rests on unsure answers; negative when the rule's own holds. */
        var capped = -1.0
        fun confidence() = if (capped >= 0) capped else confidence(rule)
        var speech = false
        var mixed = false
        var subj: Subj? = null
        var who = 0L
        var guess = 0L
        var rule = ""
        var sure = false
    }

    /**
     * Who says paragraph [pi], which has a "he"/"she" tag ([tag]) or none. Each source names at most one person: a name in the
     * paragraph's own narration, the speaker two paragraphs back or ahead (talk goes back and forth), the name the paragraph
     * before or after calls out to. Never someone the quote itself names, never the speaker of the paragraph next to it,
     * never someone of the other sex than the tag. The rule's name lists the sources that agree.
     */
    private fun infer(pi: Int, tag: Subj?, turns: Array<Turn>, scene: Scene): Pair<Long, String>? {
        val p = paras[pi]
        // the paragraph's own narration, each stretch between its quotes apart
        val stretches = ArrayList<List<Tok>>()
        var from = p.start
        for (i in p.first..p.last) { stretches += toks(from, quotes[i].start); from = quotes[i].end }
        stretches += toks(from, p.end)
        val own = stretches.flatten()
        // no tag, but "He smiled." beside the quote: a man speaks
        val beat = if (tag == null) stretches.mapNotNull { st -> st.firstOrNull()?.takeIf { it.id == 0L && (it.word == "he" || it.word == "she") && st.size > 1 && st[1].tight }?.word }.toSet().singleOrNull() else null
        val g = tag?.gender?.takeIf { tag.kind == PRON } ?: beat?.let { if (it == "he") CastGender.Male else CastGender.Female }
        fun talk(k: Int) = k in paras.indices && turns[k].speech && !turns[k].mixed
        val prev = if (talk(pi - 1)) turns[pi - 1] else null
        val next = if (talk(pi + 1)) turns[pi + 1] else null
        val inQuote = HashSet<Long>()
        for (i in p.first..p.last) for (m in mentionsIn(quotes[i].start, quotes[i].end)) inQuote += m.characterId
        fun fits(id: Long): Boolean {
            if (id <= 0 || id in inQuote) return false
            if (prev != null && prev.who == id) return false
            if (next != null && next.who == id) return false
            val pg = people[id]?.gender ?: CastGender.Unknown
            return g == null || pg == g
        }
        val votes = LinkedHashMap<String, Long>()
        val named = own.filter { it.id > 0 && !it.possessive }
        if (tag != null && tag.kind == PRON) named.lastOrNull { it.start < tag.at && fits(it.id) }?.let { votes["para"] = it.id }
        else if (tag == null) named.map { it.id }.distinct().singleOrNull()?.takeIf { fits(it) }?.let { votes["beat"] = it }
        // back and forth
        if (prev != null && talk(pi - 2) && fits(turns[pi - 2].who)) votes[if (prev.who != 0L || prev.subj != null) "alt" else "alt?"] = turns[pi - 2].who
        if (next != null && talk(pi + 2) && fits(turns[pi + 2].who)) votes[if (next.who != 0L || next.subj != null) "altn" else "altn?"] = turns[pi + 2].who
        // called by name next door
        if (prev != null) vocative(pi - 1)?.takeIf { fits(it) }?.let { votes["voc"] = it }
        if (next != null) vocative(pi + 1)?.takeIf { fits(it) }?.let { votes["vocn"] = it }
        // a "he said" with nothing else: the last such person the narration before spoke of
        if (tag != null && tag.kind == PRON && pi > 0 && paras[pi - 1].first > paras[pi - 1].last) {
            toks(paras[pi - 1].start, paras[pi - 1].end).lastOrNull { it.id > 0 && !it.possessive && fits(it.id) }?.let { votes["narr"] = it.id }
        }
        // "she said" where one woman is in the scene, and every other person there is known to be a man
        if (g != null && scene.cast.size >= 2) {
            val there = scene.cast + scene.named
            val same = there.filter { people[it]?.gender == g }
            if (same.size == 1 && same[0] in scene.cast && fits(same[0]) && there.none { people[it]?.gender == CastGender.Unknown }) votes["scene"] = same[0]
        }
        // two people talking: the one who did not say the paragraph before, or the one after
        if (scene.cast.size == 2 && scene.sure >= 3) {
            if (prev != null && prev.who in scene.cast) scene.cast.first { it != prev.who }.takeIf { fits(it) }?.let { votes["turn"] = it }
            if (next != null && next.who in scene.cast) scene.cast.first { it != next.who }.takeIf { fits(it) }?.let { votes["turnn"] = it }
        }
        if (tag != null && tag.kind == PRON) {
            // the subject of the last sentence that has one of that sex: in the paragraph before the tag, else in the narration before the paragraph
            val before = own.filter { it.start < tag.at }
            lastSubject(before, ::fits)?.let { votes["subj"] = it }
            var k = pi - 1
            var around = before
            while (k >= 0 && k >= pi - 2 && paras[k].first > paras[k].last) {
                val t = toks(paras[k].start, paras[k].end)
                if ("subj" !in votes && "subjn" !in votes) lastSubject(t, ::fits)?.let { votes["subjn"] = it }
                around = around + t
                k--
            }
            // one person of that sex is spoken of in all that narration
            around.filter { it.id > 0 && people[it.id]?.gender == g }.map { it.id }.distinct().singleOrNull()?.takeIf { fits(it) }?.let { votes["only"] = it }
        }
        if (tag == null) {
            // "Darcy smiled." beside the quote: the name opens that narration
            stretches.mapNotNull { st -> st.firstOrNull()?.takeIf { it.id > 0 && !it.possessive && st.size > 1 && st[1].tight && st[1].word != "and" }?.id }.distinct().singleOrNull()?.takeIf { fits(it) }?.let { votes["beats"] = it }
        }
        if (tag != null && tag.kind == DESC) kin(tag, listOfNotNull(prev?.who, next?.who) + scene.cast)?.takeIf { fits(it) }?.let { votes["kin"] = it }
        val prefix = if (tag == null) (if (beat != null) "hb:" else "un:") else if (tag.kind == PRON) "he:" else "de:"
        lab[pi] = votes.mapKeys { prefix + it.key }
        if (votes.isEmpty()) return null
        // Signs of one kind share their mistakes (the narration names the wrong woman three ways), so the person most kinds of sign agree on wins.
        fun kinds(id: Long) = votes.filterValues { it == id }.keys.map { if (it in TALK_SIGNS) 'b' else if (it in CALL_SIGNS) 'c' else 'a' }.toSet()
        val count = votes.values.groupingBy { it }.eachCount()
        val best = votes.values.maxByOrNull { kinds(it).size * 100 + count.getValue(it) } ?: return null
        val agree = votes.filterValues { it == best }.keys
        val kinds = kinds(best)
        val how = when {
            agree.size < 2 -> agree.first()
            kinds.size >= 2 -> "x2"
            'c' in kinds -> "c2"
            // two pairs of one kind that hold: the other of two people talking is also who spoke two paragraphs back; the one name beside the quote also opens that narration
            ("turn" in agree && ("alt" in agree || "alt?" in agree)) || ("beat" in agree && "beats" in agree) -> "st2"
            'b' in kinds -> "b2"
            "subj" in agree && ("para" in agree || "only" in agree) -> "sj2"
            "narr" in agree && "only" in agree && "subjn" in agree -> "sn3"
            else -> "a2"
        }
        val rule = prefix + how + (if (agree.size < votes.size) "/x" else "")
        return best to rule
    }

    /** The name that is the subject of the last sentence of [t] that has one [ok] allows: it opens the sentence ("But Emma ..."), is nobody's ("Emma's") and not one of two ("Emma and Harriet"). */
    private fun lastSubject(t: List<Tok>, ok: (Long) -> Boolean): Long? {
        for (k in t.indices.reversed()) {
            val x = t[k]
            if (x.id <= 0 || x.possessive || !ok(x.id)) continue
            val opens = k == 0 || x.gap == 2 || (x.tight && t[k - 1].word in OPENERS && (k == 1 || t[k - 1].gap == 2))
            val nxt = t.getOrNull(k + 1)
            if (opens && !(nxt != null && nxt.tight && nxt.word == "and")) return x.id
        }
        return null
    }

    private val families = HashMap<Long, String>()
    private fun familyOf(c: CastCharacter): String = families.getOrPut(c.id) { (c.aliases + c.name).firstOrNull { ' ' in it }?.substringAfterLast(' ').orEmpty() }
    private fun titled(c: CastCharacter, titles: Set<String>) = (c.aliases + c.name).any { it.substringBefore(' ').removeSuffix(".").lowercase() in titles }

    /** "said his wife", "her father replied": the one person of that family name who can be that to somebody [near] (the speakers around, the people of the scene). */
    private fun kin(tag: Subj, near: Collection<Long>): Long? {
        val (sex, titles) = KIN[tag.desc.substringAfterLast(' ')] ?: return null
        val owner = when (text.substring(tag.at, minOf(text.length, tag.at + 4)).lowercase().trim()) { "his" -> CastGender.Male; "her" -> CastGender.Female; else -> return null }
        val found = HashSet<Long>()
        for (id in near.toSet()) {
            val p = people[id] ?: continue
            val family = familyOf(p)
            if (p.gender != owner || family.isEmpty()) continue
            for (c in chapter.characters) if (c.id != id && c.gender == sex && familyOf(c) == family && (titles.isEmpty() || titled(c, titles))) found += c.id
        }
        return found.singleOrNull()
    }

    /** The one person the quotes of paragraph [pi] call out to ("My dear Mr. Bennet,"), null when none or two. */
    private fun vocative(pi: Int): Long? {
        val p = paras[pi]
        val ids = HashSet<Long>()
        for (i in p.first..p.last) {
            val q = quotes[i]
            for (m in mentionsIn(q.start, q.end)) {
                val after = text.getOrNull(m.end) ?: ' '
                if (!(after == ',' || after == '!' || after == '?' || after == '.' || after == ';' || after == '—' || after == '-' || m.end >= q.end - 1)) continue
                var b = m.start - 1
                while (b > q.start && text[b] == ' ') b--
                var w = b
                while (w > q.start && text[w].isLetter()) w--
                val word = text.substring(w + 1, b + 1).lowercase()
                val lead = if (word in ENDEARMENTS) { var c = w; while (c > q.start && text[c] == ' ') c--; var d = c; while (d > q.start && text[d].isLetter()) d--; if (text.substring(d + 1, c + 1).lowercase() in ENDEARMENTS) d else c } else b
                val before = text[lead]
                if (lead <= q.start || before == ',' || before == '!' || before == '?' || before == ';' || before == '—' || before == '-' || word == "oh") ids += m.characterId
            }
        }
        return ids.singleOrNull()
    }

    private fun mentionsIn(from: Int, to: Int): List<CastMention> {
        val all = chapter.mentions
        var lo = 0
        var hi = all.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (all[mid].start < from) lo = mid + 1 else hi = mid }
        val out = ArrayList<CastMention>()
        while (lo < all.size && all[lo].start < to) { if (all[lo].end <= to) out += all[lo]; lo++ }
        return out
    }

    /** The one speaker the tags of a paragraph agree on ("said Elizabeth ... she added" is Elizabeth), or null when they name two. */
    private fun single(tagged: List<Subj>): Subj? {
        if (tagged.isEmpty()) return null
        val keys = tagged.map { it.key() }.toSet()
        if (keys.size == 1) return tagged[0]
        val named = tagged.filter { it.kind == NAMED }
        if (named.map { it.id }.toSet().size != 1) return null
        val g = people[named[0].id]?.gender ?: CastGender.Unknown
        val rest = tagged.filter { it.kind != NAMED }
        return if (rest.all { it.kind == PRON && (g == CastGender.Unknown || it.gender == g) }) named[0] else null
    }

    /** A quoted word or phrase inside a sentence ("should be "farmed," or") is not something said aloud. */
    private fun isSpeech(i: Int): Boolean {
        val q = quotes[i]
        val p = paras[paraOf[i]]
        var b = q.start - 1
        while (b >= p.start && text[b] == ' ') b--
        if (b < p.start || !text[b].isLetterOrDigit()) return true
        var w = b
        while (w >= p.start && text[w].isLetter()) w--
        if (text.substring(w + 1, b + 1).lowercase() in VERBS) return true
        val first = text.getOrNull(q.start + 1)
        var words = 1
        for (k in q.start until q.end) if (text[k] == ' ') words++
        return !(first?.isLowerCase() == true || words <= 4)
    }

    private fun innerEnd(q: CastQuote): Char = if (q.unclosed || q.end - q.start < 3) ' ' else text[q.end - 2]

    private fun directTag(i: Int): Subj? {
        val q = quotes[i]
        val after = afterTag(i)
        val before = beforeTag(i)
        if (after != null && before != null && before.key() != after.key() && innerEnd(q) != ',' && !before.rule.startsWith("pb")) return before
        return after ?: before
    }

    private fun afterTag(i: Int): Subj? {
        val q = quotes[i]
        if (q.unclosed) return null
        val p = paras[paraOf[i]]
        val next = if (i + 1 < quotes.size && i + 1 <= p.last) quotes[i + 1].start else p.end
        val t = toks(q.end, minOf(next, q.end + 240))
        if (t.isEmpty() || t[0].gap == 2) return null
        val dot = if (innerEnd(q) == '.') "-dot" else ""
        val v = verbAt(t, 0)
        if (v > 0) {
            val s = subjAt(t, v, "a-vs$dot") ?: return null
            return s.first
        }
        val (s, len) = subjAt(t, 0, "a-sv$dot") ?: return null
        var k = len
        var adverbs = 0
        while (k < t.size && adverbs < 3 && t[k].tight && isAdverb(t[k].word)) { k++; adverbs++ }
        if (k >= t.size || !t[k].tight) return null
        val v2 = verbAt(t, k)
        if (v2 == 0) return null
        val nxt = t.getOrNull(k + v2)
        if (nxt != null && nxt.tight && (nxt.word in NOT_A_TAG || t[k].word in WEAK_VERBS) && !(nxt.word == "at" && t.getOrNull(k + v2 + 1)?.word in AT_ADVERBS)) return null
        return s
    }

    private fun beforeTag(i: Int): Subj? {
        val q = quotes[i]
        val p = paras[paraOf[i]]
        var from = if (i > p.first) quotes[i - 1].end else p.start
        var to = q.start
        var prefix = "b"
        if (isBlank(from, to)) {
            // the quote opens its paragraph: the paragraph before may end on its tag ("Mr. Bennet coolly observed,")
            val pi = paraOf[i]
            if (i != p.first || pi == 0) return null
            val prev = paras[pi - 1]
            from = if (prev.first <= prev.last) quotes[prev.last].end else prev.start
            to = prev.end
            prefix = "pb"
        }
        var e = to - 1
        while (e >= from && text[e].isWhitespace()) e--
        if (e < from) return null
        val endChar = text[e]
        val opens = endChar == ',' || endChar == ':' || endChar == '-' || endChar == '—'
        if (!opens && !(prefix == "b" && endChar.isLetter())) return null
        val t = toks(maxOf(from, to - 400), to)
        if (t.isEmpty()) return null
        var s0 = 0
        for (k in t.indices) if (t[k].gap == 2) s0 = k
        var v = -1
        var vl = 0
        var k = t.lastIndex
        while (k >= s0) { val len = verbAt(t, k, ing = true); if (len > 0) { v = k; vl = len; break }; k-- }
        if (v < 0 || t.size - (v + vl) > 14) return null
        val nxt = t.getOrNull(v + vl)
        if (nxt != null && nxt.tight && nxt.word in NOT_A_TAG && !(nxt.word == "at" && t.getOrNull(v + vl + 1)?.word in AT_ADVERBS)) return null
        // "Mrs. Bennet instantly answered," / "he replied,"
        var b = v - 1
        var adverbs = 0
        while (b >= s0 && adverbs < 3 && t[b + 1].tight && isAdverb(t[b].word)) { b--; adverbs++ }
        if (b >= s0 && t[b + 1].tight) subjEndingAt(t, b, s0, "$prefix-sv")?.let { return it }
        // "said Elizabeth,"
        if (nxt != null && nxt.tight) subjAt(t, v + vl, "$prefix-vs")?.let { return it.first }
        // "he withdrew his own and coldly said,": the nearest "he", "she" or name that can be a subject
        var c = v - 1
        while (c >= s0) {
            val x = t[c]
            val prevWord = if (c > 0 && x.tight) t[c - 1].word else ""
            if (x.id > 0 && !x.possessive && prevWord !in PREPOSITIONS) return Subj(NAMED, x.id, CastGender.Unknown, "", "$prefix-far", x.start)
            if (x.id == 0L && (x.word == "he" || x.word == "she")) return Subj(PRON, 0, if (x.word == "he") CastGender.Male else CastGender.Female, "", "$prefix-far", x.start)
            if (x.id == 0L && x.word == "i") return Subj(FIRST, NARRATOR, CastGender.Unknown, "", "$prefix-far", x.start)
            c--
        }
        return null
    }

    private fun isBlank(from: Int, to: Int): Boolean {
        for (k in from until to) if (!text[k].isWhitespace()) return false
        return true
    }

    /** The subject that starts at token [k], and how many tokens it takes. */
    private fun subjAt(t: List<Tok>, k: Int, rule: String): Pair<Subj, Int>? {
        val x = t.getOrNull(k) ?: return null
        if (k > 0 && !x.tight) return null
        if (x.id > 0 && !x.possessive) {
            val nxt = t.getOrNull(k + 1)
            if (nxt != null && nxt.tight && nxt.word == "and") return null
            return Subj(NAMED, x.id, CastGender.Unknown, "", rule, x.start) to 1
        }
        if (x.id == 0L && x.word == "he") return Subj(PRON, 0, CastGender.Male, "", rule, x.start) to 1
        if (x.id == 0L && x.word == "she") return Subj(PRON, 0, CastGender.Female, "", rule, x.start) to 1
        if (x.id == 0L && x.word == "i") return Subj(FIRST, NARRATOR, CastGender.Unknown, "", rule, x.start) to 1
        if (x.id > 0 || x.word in DESCRIBERS) {
            val words = ArrayList<String>()
            var j = k + 1
            while (j < t.size && words.size < 4 && t[j].tight && t[j].id == 0L && verbAt(t, j) == 0 && t[j].word !in PREPOSITIONS && t[j].word !in DESC_END) { words += t[j].word; j++ }
            if (words.isEmpty()) return null
            return Subj(DESC, 0, CastGender.Unknown, words.joinToString(" "), rule, x.start) to (j - k)
        }
        return null
    }

    /** The subject whose last token is [k] ("Mrs. Bennet", "he", "the old lady"). */
    private fun subjEndingAt(t: List<Tok>, k: Int, s0: Int, rule: String): Subj? {
        val x = t[k]
        if (x.id > 0) {
            if (x.possessive) return null
            val prev = if (k > s0 && x.tight) t[k - 1].word else ""
            if (prev == "and" || prev in PREPOSITIONS) return null
            return Subj(NAMED, x.id, CastGender.Unknown, "", rule, x.start)
        }
        if (x.word == "he") return Subj(PRON, 0, CastGender.Male, "", rule, x.start)
        if (x.word == "she") return Subj(PRON, 0, CastGender.Female, "", rule, x.start)
        if (x.word == "i") return Subj(FIRST, NARRATOR, CastGender.Unknown, "", rule, x.start)
        var j = k
        val words = ArrayList<String>()
        while (j >= s0 && words.size < 4 && t[j].id == 0L && t[j].word !in DESCRIBERS) { words.add(0, t[j].word); if (!t[j].tight) return null; j-- }
        if (j < s0 || words.isEmpty() || words.size >= 4) return null
        if (t[j].id > 0 && !t[j].possessive) return null
        return Subj(DESC, 0, CastGender.Unknown, words.joinToString(" "), rule, t[j].start)
    }

    /** How many tokens the speech verb at [k] takes ("said" 1, "went on" 2), 0 when there is none. */
    private fun verbAt(t: List<Tok>, k: Int, ing: Boolean = false): Int {
        val x = t.getOrNull(k) ?: return 0
        if (x.id != 0L) return 0
        val nxt = t.getOrNull(k + 1)?.takeIf { it.tight && it.id == 0L }?.word
        if ((x.word == "went" || x.word == "goes") && nxt == "on") return 2
        if (x.word in VERBS || (ing && x.word in ING_VERBS)) return if (nxt == "out" && x.word in OUT_VERBS) 2 else 1
        if ((x.word == "burst" || x.word == "broke") && nxt == "out") return 2
        return 0
    }

    private fun isAdverb(w: String) = (w.length > 3 && w.endsWith("ly")) || w in ADVERBS

    /** Words and names of [from] until [to], names as one token. A name beside a title or family name it does not carry is another person. */
    private fun toks(from: Int, to: Int): List<Tok> {
        val out = ArrayList<Tok>()
        var i = from
        var gapStart = from
        while (i < to) {
            val m = mentionAt[i]
            val c = text[i]
            if (m != null && m.end <= to && (i == from || !text[i - 1].isLetter())) {
                val poss = m.end + 1 < text.length && (text[m.end] == '\'' || text[m.end] == '’') && text[m.end + 1] == 's'
                val prev = out.lastOrNull()
                val g = gapOf(gapStart, i, prev)
                val foreign = (prev != null && g == 0 && prev.id == 0L && prev.word in TITLES) || followedByName(m.end, to)
                out += Tok(if (foreign) "?" else "", i, m.end, if (foreign) 0 else m.characterId, g, poss)
                i = if (poss) m.end + 2 else m.end
                gapStart = i
                continue
            }
            if (c.isLetter()) {
                var j = i + 1
                while (j < to && (text[j].isLetter() || ((text[j] == '\'' || text[j] == '’' || text[j] == '-') && j + 1 < to && text[j + 1].isLetter()))) j++
                var w = text.substring(i, j)
                val poss = w.endsWith("'s") || w.endsWith("’s")
                if (poss) w = w.dropLast(2)
                out += Tok(w.lowercase(), i, j, 0, gapOf(gapStart, i, out.lastOrNull()), poss)
                i = j
                gapStart = j
                continue
            }
            i++
        }
        return out
    }

    private fun followedByName(end: Int, to: Int): Boolean =
        end + 1 < to && text[end] == ' ' && text[end + 1].isUpperCase() && end + 2 < to && text[end + 2].isLowerCase() && mentionAt[end + 1] == null

    private fun gapOf(from: Int, to: Int, prev: Tok?): Int {
        var g = 0
        var k = from
        if (prev != null && prev.id == 0L && prev.word in ABBREVIATIONS && k < to && text[k] == '.') k++
        while (k < to) {
            val c = text[k]
            if (c == '.' || c == '!' || c == '?' || c == ';' || c == ':') return 2
            if (!c.isWhitespace()) g = 1
            k++
        }
        return g
    }

    /** A rule that was not measured apart (two signs that disagree, a rare mix) counts as a coin toss. */
    private fun confidence(rule: String): Double = CONFIDENCE[rule] ?: CONFIDENCE[rule.removeSuffix("~")]?.minus(0.03) ?: 0.5

    private companion object {
        const val NAMED = 0
        const val PRON = 1
        const val DESC = 2
        const val FIRST = 3
        const val NARRATOR = -1L
        const val SCENE_GAP = 2
        val SCENE_SIGNS = setOf("scene", "turn", "turnn")
        val TALK_SIGNS = SCENE_SIGNS + setOf("alt", "alt?", "altn", "altn?")
        val CALL_SIGNS = setOf("voc", "vocn")
        val OPENERS = setOf("but", "and", "then", "so", "yet", "here", "now")
        private val MARRIED_MAN = setOf("mr", "sir", "lord", "colonel", "captain", "general", "admiral", "dr", "doctor", "major")
        private val MARRIED_WOMAN = setOf("mrs", "lady")
        /** A word of kin to the sex of that person and the titles such a person carries (none: anyone of the family). */
        val KIN: Map<String, Pair<CastGender, Set<String>>> = mapOf(
            "wife" to (CastGender.Female to MARRIED_WOMAN), "mother" to (CastGender.Female to MARRIED_WOMAN), "husband" to (CastGender.Male to MARRIED_MAN), "father" to (CastGender.Male to MARRIED_MAN),
            "sister" to (CastGender.Female to emptySet()), "daughter" to (CastGender.Female to emptySet()), "brother" to (CastGender.Male to emptySet()), "son" to (CastGender.Male to emptySet()),
        )

        val VERBS = (
            "said says replied cried answered asked returned added observed exclaimed continued resumed rejoined repeated whispered muttered murmured " +
                "shouted called remarked responded inquired enquired demanded began interrupted suggested declared protested laughed sighed spoke urged " +
                "persisted retorted growled snapped stammered faltered pursued insisted admitted agreed interposed screamed sobbed pleaded announced " +
                "explained echoed groaned grumbled roared shrieked yelled bawled ejaculated commented objected argued assented thought"
            ).split(' ').toSet()
        /** Verbs that also mean something else ("returned to her room"): a tag only when nothing follows them. */
        val WEAK_VERBS = "returned called began laughed sighed spoke pursued resumed continued observed agreed admitted insisted urged suggested interrupted repeated thought added".split(' ').toSet()
        val OUT_VERBS = setOf("cried", "called", "spoke", "shouted", "roared", "bawled")
        val ING_VERBS = "saying adding crying exclaiming replying observing whispering asking continuing answering calling muttering".split(' ').toSet()
        val ADVERBS = "then now soon again only also still however at last once length too here presently always never merely simply just had".split(' ').toSet()
        /** After "Elizabeth said": words that make it a sentence about speaking, not the tag of the quote ("replied that it was"). */
        val NOT_A_TAG = (
            "that nothing something anything everything it so this what how whether if no not a an he she they little much more all the of about " +
                "for upon on at up away back home from into down over"
            ).split(' ').toSet()
        val ENDEARMENTS = setOf("my", "dear", "dearest", "poor", "sweet", "good", "little", "old", "oh", "ah", "well", "yes", "no", "but", "and", "now", "come", "pray", "indeed", "why")
        val AT_ADVERBS = setOf("last", "length", "once")
        val PREPOSITIONS = "to at of with from by on upon for towards toward near about like than against behind beside into between in as and".split(' ').toSet()
        val DESC_END = "who whose which that when while after before but or nor".split(' ').toSet()
        val DESCRIBERS = "the his her my their our a an that this one another".split(' ').toSet()
        val TITLES = "mr mrs miss ms sir lady lord dr doctor captain colonel major general master professor aunt uncle old young little".split(' ').toSet()
        val ABBREVIATIONS = setOf("mr", "mrs", "ms", "dr", "st", "messrs")

        /**
         * Each rule's share of right answers at its worst: the lower end of the 95 percent interval, strict scoring, on the ten study
         * novels and ten more read only as sums (notes, "Round 2"; `study+calibration.rules.md` of the evaluation). An answer under
         * [SpeechTagRules.MIN_CONFIDENCE] is not voiced, so a rule seen too few times to be shown right is not voiced either.
         */
        val CONFIDENCE: Map<String, Double> = mapOf(
            "i" to 0.99, "a-vs" to 0.97, "a-sv" to 0.98, "b-vs" to 0.97, "b-sv" to 0.93, "para" to 0.95,
            "un:x2" to 0.93, "he:x2" to 0.92, "he:sj2" to 0.90, "un:c2" to 0.91, "un:st2" to 0.91,
            // not voiced
            "un:x2~" to 0.85, "he:x2~" to 0.80, "he:sj2~" to 0.5, "un:c2~" to 0.5, "un:st2~" to 0.87, "he:sn3" to 0.86, "he:scene" to 0.84, "un:b2" to 0.82, "he:a2" to 0.73, "de:kin" to 0.77,
            // not voiced: too often wrong, or seen too few times (pb-sv 51 of 52)
            "pb-sv" to 0.89, "pb-far" to 0.74, "b-far" to 0.72, "a-sv+name" to 0.83, "b-sv+name" to 0.82,
            "un:alt?" to 0.87, "un:alt?~" to 0.84, "desc" to 0.97, "de:2" to 0.65,
            // one sign alone. he:altn was 75 of 77, but it is one of sixty rules looked at after the fact: held under the threshold
            "he:para" to 0.71, "he:narr" to 0.74, "he:voc" to 0.85, "he:vocn" to 0.79, "he:alt" to 0.71, "he:altn" to 0.85,
            "un:beat" to 0.74, "un:alt" to 0.74, "un:voc" to 0.68, "un:vocn" to 0.59, "un:altn" to 0.59, "un:altn?" to 0.60,
        )
    }
}
