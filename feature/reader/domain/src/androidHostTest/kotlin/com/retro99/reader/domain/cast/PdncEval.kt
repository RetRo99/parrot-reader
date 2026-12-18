package com.retro99.reader.domain.cast

import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Scores the real cast pipeline on the Project Dialogism Novel Corpus (Vishnubhotla, Hammond and Hirst, LREC 2022, CC BY 4.0):
 * every quote's speaker is annotated by hand. The corpus is not in the repository (find it with `-Dpdnc.dir=` or in
 * `~/ParrotTestServers/cast-study/pdnc/data`, from `github.com/Priya22/project-dialogism-novel-corpus`).
 *
 * Coverage = quotes voiced / quotes found. Precision = voiced quotes with the gold speaker / voiced quotes that have a gold label.
 * Two scorings, both reported: STRICT (the bar) counts a voiced quote right only when the predicted person is the gold speaker by
 * that character's own name and listed aliases ([strictRight]); LENIENT also maps an ambiguous predicted person to the
 * corpus character sharing a name word who speaks most, and accepts the corpus's speaker phrase, so it can count a wrong answer right.
 */
object PdncEval {
    class GoldChar(val id: Int, val name: String, val aliases: Set<String>)
    class GoldQuote(val speaker: String, val type: String, val subs: List<IntRange>, val referring: String = "")
    class Novel(val name: String, val text: String, val chars: List<GoldChar>, val quotes: List<GoldQuote>)

    class Row(val novel: String, val start: Int, val type: String, val goldSpeaker: String?, val predicted: String?, val right: Boolean, val strict: Boolean, val nameOnly: Boolean, val labelled: Boolean, val source: AttributionSource?, val confidence: Double?, val before: String = "", val quote: String = "", val after: String = "", val rule: String = "", val candidate: String? = null, val candidateRight: Boolean = false, val candidateStrict: Boolean = false, val signs: Map<String, Pair<Long, Boolean>> = emptyMap())

    class Stats(val rows: List<Row>) {
        val found get() = rows.size
        val voiced get() = rows.count { it.predicted != null }
        val voicedLabelled get() = rows.count { it.predicted != null && it.labelled }
        val right get() = rows.count { it.right }
        val coverage get() = if (found == 0) 0.0 else voiced.toDouble() / found
        val precision get() = if (voicedLabelled == 0) 1.0 else right.toDouble() / voicedLabelled
        val rightStrict get() = rows.count { it.strict }
        val precisionStrict get() = if (voicedLabelled == 0) 1.0 else rightStrict.toDouble() / voicedLabelled
        /** Stricter still: only the predicted person's own name counts. Shows the corpus's alias holes, not used for the bar. */
        val rightNameOnly get() = rows.count { it.nameOnly }
    }

    val STUDY_NOVELS = listOf(
        "PrideAndPrejudice", "Emma", "OliverTwist", "SenseAndSensibility", "AnneOfGreenGables", "TheSignOfTheFour", "TheSunAlsoRises",
        "Persuasion", "NorthangerAbbey", "TheMysteriousAffairAtStyles",
    )

    /** Never read while tuning: measured at checkpoints, their mistakes not looked at. */
    val HELD_OUT = listOf("MansfieldPark", "HardTimes", "TheAgeOfInnocence", "ARoomWithAView")
    /** Round 2: read only as sums, to measure each rule's share on more quotes than the study novels have (their mistakes never read). */
    val CALIBRATION = listOf("AHandfulOfDust", "APassageToIndia", "AlicesAdventuresInWonderland", "DaisyMiller", "NightAndDay", "TheAwakening", "TheGambler", "TheSportOfTheGods", "WhereAngelsFearToTread", "WinnieThePooh")
    /** Run once, at the very end. */
    val FINAL_ONLY = listOf("TheManWhoWasThursday", "ThePictureOfDorianGray", "HowardsEnd", "TheInvisibleMan")
    private val TITLE_WORDS = setOf("mr", "mrs", "miss", "ms", "sir", "lady", "lord", "dr", "doctor", "captain", "colonel", "major", "general", "master", "the", "of", "little", "old", "young", "aunt", "uncle", "my", "dear")
    private val SPOKEN_TO = Regex("\\b(to|at|of|addressing|near|with)\\s+$")
    private fun norm(s: String) = s.lowercase().replace(".", "").replace('’', '\'').removePrefix("the ").trim()

    /**
     * Strict scoring. [gold] is every gold character's main name with its listed aliases. Right when the predicted person's own name
     * is the gold speaker's name, or an alias listed for the gold speaker and for nobody else, or when the predicted person's spellings are listed for exactly one gold character
     * and that is the gold speaker ("Poirot", also called "Mr. Poirot", is Hercule Poirot, whose list has "Mr. Poirot" but not
     * "Poirot"). A person whose spellings are listed for two gold characters (a merged "Mr." and "Mrs. Sowerberry") is right only by
     * their own name. Case, full stops and a leading "the" apart. No shared name words, no speaker phrase, no "speaks most" fallback.
     */
    fun strictRight(predictedName: String, predictedAliases: Set<String>, goldSpeaker: String, gold: Map<String, Set<String>>): Boolean {
        fun listed(name: String) = (gold[name].orEmpty() + name).map(::norm).toSet()
        val own = norm(predictedName)
        // a spelling the corpus lists for two characters ("Miss Bennet" for Jane and Elizabeth) names neither
        if (own == norm(goldSpeaker) || (own in listed(goldSpeaker) && gold.keys.none { it != goldSpeaker && own in listed(it) })) return true
        val mine = (predictedAliases + predictedName).map(::norm).toSet()
        val owners = (gold.keys + goldSpeaker).filter { g -> listed(g).any { it in mine } }
        return owners.size == 1 && owners[0] == goldSpeaker
    }

    /** The corpus character a quote's speaker field means: sometimes it is a listed alias ("Ellen Olenska" for "Madame Olenska"). */
    fun mainName(novel: Novel, speaker: String): String =
        if (novel.chars.any { it.name == speaker }) speaker else novel.chars.singleOrNull { g -> g.aliases.any { norm(it) == norm(speaker) } }?.name ?: speaker

    fun dataDir(): File? {
        val dir = System.getProperty("pdnc.dir") ?: System.getenv("PDNC_DIR") ?: (System.getProperty("user.home") + "/ParrotTestServers/cast-study/pdnc/data")
        return File(dir).takeIf { it.isDirectory }
    }

    fun load(dir: File, name: String): Novel {
        val folder = File(dir, name)
        val text = File(folder, "novel_text.txt").readText(Charsets.UTF_8)
        // gold spans are UTF-8 byte offsets
        val byteToChar = IntArray(text.toByteArray(Charsets.UTF_8).size + 2)
        var bytes = 0
        var ci = 0
        while (ci < text.length) {
            val cp = text.codePointAt(ci)
            val n = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
            for (k in 0 until n) byteToChar[bytes + k] = ci
            bytes += n
            ci += Character.charCount(cp)
        }
        byteToChar[bytes] = text.length
        byteToChar[bytes + 1] = text.length
        // A hole in the corpus's lists: its narrator, Jake Barnes, is called "Jake" all through the book and nobody else is.
        val missing = if (name == "TheSunAlsoRises") mapOf("Jake Barnes" to setOf("Jake")) else emptyMap()
        val chars = csv(File(folder, "character_info.csv").readText(Charsets.UTF_8)).drop(1).filter { it.size >= 3 }.map {
            GoldChar(it[0].toInt(), it[1], pyStrings(it[2]).toSet() + it[1] + missing[it[1]].orEmpty())
        }
        val quotes = csv(File(folder, "quotation_info.csv").readText(Charsets.UTF_8)).drop(1).filter { it.size >= 7 }.mapNotNull { r ->
            val nums = Regex("\\d+").findAll(r[3]).map { it.value.toInt() }.toList()
            if (nums.size < 2) return@mapNotNull null
            val subs = nums.chunked(2).filter { it.size == 2 }.map { byteToChar[it[0]] until byteToChar[it[1]] }
            GoldQuote(r[4], r[6].ifBlank { "Implicit" }, subs, r.getOrElse(7) { "" })
        }
        return Novel(name, text, chars, quotes)
    }

    private fun csv(s: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cur = StringBuilder()
        var inQ = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (inQ) {
                if (c == '"') { if (i + 1 < s.length && s[i + 1] == '"') { cur.append('"'); i++ } else inQ = false } else cur.append(c)
            } else when (c) {
                '"' -> inQ = true
                ',' -> { row += cur.toString(); cur.setLength(0) }
                '\n' -> { row += cur.toString(); cur.setLength(0); rows += row; row = ArrayList() }
                '\r' -> {}
                else -> cur.append(c)
            }
            i++
        }
        if (cur.isNotEmpty() || row.isNotEmpty()) { row += cur.toString(); rows += row }
        return rows
    }

    /** The strings of a Python set or list literal: `{'a', "b's"}`. */
    private fun pyStrings(s: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < s.length) {
            val q = s[i]
            if (q == '\'' || q == '"') {
                var j = i + 1
                val b = StringBuilder()
                while (j < s.length && s[j] != q) { if (s[j] == '\\' && j + 1 < s.length) j++; b.append(s[j]); j++ }
                out += b.toString()
                i = j
            }
            i++
        }
        return out
    }

    /** The text as the app gives it: a book's paragraphs are blocks, so a single line break inside a paragraph is a space (same length). */
    fun unwrap(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (text[i] == '\n') {
                var j = i
                while (j < text.length && text[j] == '\n') j++
                if (j - i == 1) sb.append(' ') else sb.append(text, i, j)
                i = j
            } else { sb.append(text[i]); i++ }
        }
        return sb.toString()
    }

    private val CHAPTER = Regex("(?m)^[ \t]*(CHAPTER|Chapter|CHAP\\.|BOOK|Book|VOLUME|Volume|PART|Part|[IVXL]+\\.)[ \t]*[IVXLC0-9A-Za-z.]*[ \t]*[.:]?[^\\n]{0,60}$")

    /** Chapter boundaries (offsets), by heading lines; chunks of about 25,000 characters when a book has fewer than six. */
    fun chapters(text: String): List<IntRange> {
        var cuts = CHAPTER.findAll(text).map { it.range.first }.toList()
        if (cuts.size < 6) {
            cuts = ArrayList<Int>().also { l -> var p = 0; while (p < text.length) { l += p; val n = text.indexOf("\n\n", p + 25_000); p = if (n < 0) text.length else n + 2 } }
        }
        val starts = (listOf(0) + cuts).distinct().sorted()
        return starts.mapIndexed { i, s -> s until (starts.getOrNull(i + 1) ?: text.length) }.filter { it.last > it.first }
    }

    /** Per novel, for reading: who was taken for the narrator and on what signs (names and counts only). */
    val narratorSigns = java.util.TreeMap<String, String>()

    class Run(val stats: Stats, val characters: List<CastCharacter>, val millis: Long)

    fun run(novel: Novel, rules: Attributor = SpeechTagRules()): Run {
        val t0 = System.nanoTime()
        val text = unwrap(novel.text)
        val (characters, _) = CastNameFinder.find(text)
        val rows = ArrayList<Row>()
        val goldByName = novel.chars.associateBy { it.name }
        // The corpus's alias lists have holes ("Charles" is not listed for Charles Musgrove, "Harvey" not for Harvey Stone) and slips
        // ("Miss Steele" is listed for Lucy, the text means Anne). So a predicted person maps to one corpus character like this:
        // an alias that is a corpus alias of exactly one character; else the corpus character sharing a name word (titles apart)
        // who speaks most in the book. The choice never looks at our answers.
        val aliasToGold = HashMap<String, MutableSet<Int>>()
        for (g in novel.chars) for (a in g.aliases) aliasToGold.getOrPut(norm(a)) { HashSet() } += g.id
        val goldQuotes = novel.quotes.groupingBy { it.speaker }.eachCount()
        fun words(x: String) = norm(x).split(' ').filter { it.isNotEmpty() && it !in TITLE_WORDS }.toSet()
        fun goldOf(c: CastCharacter): Int? {
            aliasToGold[norm(c.name)]?.singleOrNull()?.let { return it }
            val all = c.aliases.flatMap { aliasToGold[norm(it)].orEmpty() }.toSet()
            all.singleOrNull()?.let { return it }
            val mine = (c.aliases + c.name).flatMap { words(it) }.toSet()
            val pool = if (all.size > 1) novel.chars.filter { it.id in all } else novel.chars.filter { g -> g.aliases.any { a -> words(a).any { it in mine } } }
            return pool.maxByOrNull { goldQuotes[it.name] ?: 0 }?.id
        }
        val goldFor = HashMap<Long, Int?>()
        val goldLists = novel.chars.associate { it.name to it.aliases }
        val strictCache = HashMap<Pair<Long, String>, Boolean>()
        // a quote's speaker is sometimes written by a listed alias ("Ellen Olenska" for the character "Madame Olenska")
        val mainName = HashMap<String, String>()
        fun main(speaker: String) = mainName.getOrPut(speaker) { if (speaker in goldLists) speaker else novel.chars.singleOrNull { g -> g.aliases.any { norm(it) == norm(speaker) } }?.name ?: speaker }
        // sorted gold sub-spans for alignment
        class Sub(val range: IntRange, val q: GoldQuote)
        val subs = novel.quotes.flatMap { q -> q.subs.map { Sub(it, q) } }.sortedBy { it.range.first }
        val subStarts = subs.map { it.range.first }
        val telling = CastNarrator()
        for (chapter in chapters(text)) telling.add(text.substring(chapter.first, chapter.last + 1), characters)
        val narrator = telling.narrator()
        narratorSigns[novel.name] = "narrator " + (characters.firstOrNull { it.id == narrator }?.name ?: "-") + "; " + telling.signs().entries.sortedByDescending { it.value.first }.take(6).joinToString { (id, v) -> "${characters.first { it.id == id }.name} called ${v.first} narrated ${v.second}" }
        for (chapter in chapters(text)) {
            val chapterText = text.substring(chapter.first, chapter.last + 1)
            val result = runBlocking { CastChapterProcessor.process(chapterText, characters, rules, narrator = narrator) }
            // every answer the rules have, the ones too unsure to voice included (to tune the threshold)
            val engine = CastTagEngine(CastChapter(chapterText, result.quotes, characters, CastMentionFinder.find(chapterText, characters), narrator))
            val all = engine.run()
            for ((i, q) in result.quotes.withIndex()) {
                val gs = chapter.first + q.start
                val ge = chapter.first + q.end
                var lo = subStarts.binarySearch(gs - 6000).let { if (it < 0) -it - 1 else it }
                var best: GoldQuote? = null
                var bestOverlap = 0
                while (lo < subs.size && subs[lo].range.first < ge) {
                    val s = subs[lo]
                    val ov = minOf(ge, s.range.last + 1) - maxOf(gs, s.range.first)
                    if (ov > bestOverlap) { bestOverlap = ov; best = s.q }
                    lo++
                }
                val a = result.attributions.getOrNull(i)
                val goldId = best?.let { b -> goldByName[b.speaker]?.id ?: aliasToGold[norm(b.speaker)]?.singleOrNull() }
                fun isRight(c: CastCharacter?): Boolean {
                    if (c == null || best == null) return false
                    // Also right: the corpus's own speaker phrase for this quote ("said Miss Steele") names the predicted person first,
                    // or the corpus names a speaker its character list does not have ("Josie Pye") and that is the predicted person.
                    val r = norm(best.referring)
                    val byPhrase = c.aliases.any { al -> val x = norm(al); val at = r.indexOf(x); at >= 0 && !SPOKEN_TO.containsMatchIn(r.substring(0, at)) && (at + x.length == r.length || !r[at + x.length].isLetter()) && (at == 0 || !r[at - 1].isLetter()) }
                    val byName = goldId == null && c.aliases.any { norm(it) == norm(best.speaker) }
                    return byPhrase || byName || (goldId != null && goldFor.getOrPut(c.id) { goldOf(c) } == goldId)
                }
                fun isStrict(c: CastCharacter?) = c != null && best != null && strictCache.getOrPut(c.id to best.speaker) { strictRight(c.name, c.aliases, main(best.speaker), goldLists) }
                fun isNameOnly(c: CastCharacter?) = c != null && best != null && strictRight(c.name, emptySet(), main(best.speaker), mapOf(main(best.speaker) to goldLists[main(best.speaker)].orEmpty()))
                val predicted = characters.firstOrNull { it.id == a?.characterId }
                val cand = all[i]
                val candChar = characters.firstOrNull { it.id == cand?.characterId }
                fun flat(x: String) = x.replace('\n', '¶').replace('\t', ' ')
                rows += Row(novel.name, gs, best?.type ?: "-", best?.speaker, predicted?.name, isRight(predicted), isStrict(predicted), isNameOnly(predicted), best != null, a?.source, a?.confidence,
                    flat(text.substring(maxOf(0, gs - 160), gs)), flat(text.substring(gs, minOf(ge, gs + 70))), flat(text.substring(ge, minOf(text.length, ge + 140))),
                    cand?.rule ?: engine.tagOf[i]?.let { "tag " + it }.orEmpty(), candChar?.name, isRight(candChar), isStrict(candChar),
                    engine.signsOf[i].orEmpty().mapValues { (_, id) -> id to isStrict(characters.firstOrNull { it.id == id }) })
            }
        }
        return Run(Stats(rows), characters, (System.nanoTime() - t0) / 1_000_000)
    }

    fun table(runs: Map<String, Run>): String = buildString {
        appendLine("| book | quotes | voiced | coverage % | STRICT right / scored | STRICT % | STRICT 95% CI | lenient right | lenient % | lenient 95% CI | name-only right | Explicit cov | Anaphoric cov | Implicit cov | ms |")
        appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|")
        for ((n, r) in runs) appendLine(rowOf(n, r.stats, r.millis.toString()))
        val all = Stats(runs.values.flatMap { it.stats.rows })
        appendLine(rowOf("ALL", all, runs.values.sumOf { it.millis }.toString()))
    }

    /** Each rule on its own, strict scoring: voiced answers, then every answer the engine had (the unvoiced ones included). Sums only, no quote text. */
    fun ruleTable(rows: List<Row>): String = buildString {
        fun part(title: String, groups: Map<String, List<Boolean>>) {
            appendLine("## $title")
            appendLine("| rule | scored | STRICT right | % | 95% CI low |")
            appendLine("|---|---|---|---|---|")
            for ((rule, v) in groups.entries.sortedByDescending { it.value.size }) {
                val k = v.count { it }
                appendLine("| $rule | ${v.size} | $k | ${"%.1f".format(k * 100.0 / v.size)} | ${"%.1f".format(wilsonLow(k, v.size) * 100)} |")
            }
        }
        part("voiced", rows.filter { it.predicted != null && it.labelled }.groupBy({ it.rule.ifEmpty { "(continuation)" } }, { it.strict }))
        part("every answer", rows.filter { it.candidate != null && it.labelled }.groupBy({ it.rule }, { it.candidateStrict }))
        // each sign of the engine by itself ("!": no other sign names that person) and each pair that agrees, used for the answer or not
        val signs = HashMap<String, MutableList<Boolean>>()
        for (r in rows) if (r.labelled) for ((s, v) in r.signs) {
            signs.getOrPut(s) { ArrayList() } += v.second
            val same = r.signs.filter { it.key != s && it.value.first == v.first }.keys
            if (same.isEmpty()) signs.getOrPut("$s!") { ArrayList() } += v.second
            for (t in same) if (t > s) signs.getOrPut(s + "+" + t.substringAfter(':')) { ArrayList() } += v.second
        }
        part("signs", signs.filterValues { it.size >= 20 })
    }

    /** Who was taken for whom, strict scoring: names and counts only, no quote text (so the held-out novels' mistakes stay unread). */
    fun confusions(rows: List<Row>): String = rows.filter { it.predicted != null && it.labelled && !it.strict }
        .groupingBy { "${it.novel}\t${it.predicted} <- ${it.goldSpeaker}\t${if (it.right) "lenient-right" else "wrong"}" }.eachCount()
        .entries.sortedByDescending { it.value }.joinToString("\n") { "${it.value}\t${it.key}" }

    /** Lower end of the Wilson 95 percent interval of a share (0..1). */
    fun wilsonLow(k: Int, n: Int): Double {
        if (n == 0) return 0.0
        val z = 1.96; val p = k.toDouble() / n
        return (p + z * z / (2 * n) - z * Math.sqrt(p * (1 - p) / n + z * z / (4.0 * n * n))) / (1 + z * z / n)
    }

    /** Wilson 95 percent interval of a share, in percent. */
    fun wilson(k: Int, n: Int): String {
        if (n == 0) return "-"
        val z = 1.96; val p = k.toDouble() / n
        val mid = (p + z * z / (2 * n)) / (1 + z * z / n)
        val half = z * Math.sqrt(p * (1 - p) / n + z * z / (4.0 * n * n)) / (1 + z * z / n)
        return "%.1f–%.1f".format((mid - half) * 100, (mid + half) * 100)
    }

    private fun rowOf(name: String, s: Stats, ms: String): String {
        fun pct(x: Double) = "%.1f".format(x * 100)
        fun covOf(type: String): String { val r = s.rows.filter { it.type == type }; return if (r.isEmpty()) "-" else pct(r.count { it.predicted != null }.toDouble() / r.size) }
        return "| $name | ${s.found} | ${s.voiced} | ${pct(s.coverage)} | ${s.rightStrict} / ${s.voicedLabelled} | ${pct(s.precisionStrict)} | ${wilson(s.rightStrict, s.voicedLabelled)} | ${s.right} | ${pct(s.precision)} | ${wilson(s.right, s.voicedLabelled)} | ${s.rightNameOnly} | ${covOf("Explicit")} | ${covOf("Anaphoric")} | ${covOf("Implicit")} | $ms |"
    }
}
