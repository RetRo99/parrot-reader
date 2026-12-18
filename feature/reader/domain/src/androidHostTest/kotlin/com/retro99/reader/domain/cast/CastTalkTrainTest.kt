package com.retro99.reader.domain.cast

import org.junit.Assume.assumeNotNull
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.Test

/**
 * Trains [CastTalk] on the ten study and ten calibration novels of the corpus ([PdncEval]); never on the held-out or final ones.
 * A tool, not a check: runs only with `PDNC_TRAIN=1`. Writes into `build/cast-talk/`: `weights.txt` (the sequence weights, an
 * averaged structured perceptron over all twenty), `rows.csv` (one row per quote the model names, decoded with weights that never
 * saw that novel: three folds by novel) and `base.csv` (what the rules alone voice). `scripts/cast-talk/fit.py` turns these into
 * `CastTalkWeights.kt`.
 */
class CastTalkTrainTest {
    private class Chap(val offset: Int, val quotes: List<CastQuote>, val talk: CastTalk) {
        val gold = ArrayList<IntArray>()
        val cost = ArrayList<Array<DoubleArray>>()
    }
    private class Book(val chaps: List<Chap>, val rows: Map<Int, PdncEval.Row>, val people: Map<Long, CastCharacter>, val strict: (CastCharacter, String) -> Boolean)

    @Test fun `train the conversation model on the study and calibration novels`() {
        assumeTrue(System.getenv("PDNC_TRAIN") == "1")
        val dir = PdncEval.dataDir()
        assumeNotNull(dir)
        val out = File("build/cast-talk").also { it.mkdirs() }
        val names = PdncEval.STUDY_NOVELS.zip(PdncEval.CALIBRATION).flatMap { listOf(it.first, it.second) }
        val base = StringBuilder("novel,type,found,voiced,labelled,strict\n")
        val books = names.associateWith { name ->
            val novel = PdncEval.load(dir!!, name)
            val eval = PdncEval.run(novel)
            val rows = eval.stats.rows.associateBy { it.start }
            for ((type, rs) in eval.stats.rows.groupBy { it.type }) base.append("$name,$type,${rs.size},${rs.count { it.predicted != null }},${rs.count { it.predicted != null && it.labelled }},${rs.count { it.strict }}\n")
            val lists = novel.chars.associate { it.name to it.aliases }
            val right = HashMap<Pair<Long, String>, Boolean>()
            val strict = { c: CastCharacter, gold: String -> right.getOrPut(c.id to gold) { PdncEval.strictRight(c.name, c.aliases, PdncEval.mainName(novel, gold), lists) } }
            val people = eval.characters.associateBy { it.id }
            val text = PdncEval.unwrap(novel.text)
            val chaps = PdncEval.chapters(text).mapNotNull { range ->
                val ct = text.substring(range.first, range.last + 1)
                val quotes = CastQuoteFinder.find(ct)
                if (quotes.isEmpty()) return@mapNotNull null
                val chapter = CastChapter(ct, quotes, eval.characters, CastMentionFinder.find(ct, eval.characters))
                val engine = CastTagEngine(chapter)
                Chap(range.first, quotes, CastTalk.of(chapter, engine, engine.run()))
            }
            fun goldOf(ch: Chap, q: Int) = rows[ch.offset + ch.quotes[q].start]?.takeIf { it.labelled }?.goldSpeaker
            // who "I" is: the corpus speaker of most "I said" paragraphs
            val narrator = chaps.flatMap { ch -> ch.talk.turns.filter { it.anchor == CastTalk.NARRATOR }.mapNotNull { goldOf(ch, it.first) } }
                .groupingBy { it }.eachCount().maxByOrNull { it.value }?.takeIf { it.value >= 5 }?.key
            for (ch in chaps) for (run in ch.talk.runs) {
                val n = run.hi - run.lo
                val gold = IntArray(n)
                val cost = Array(n) { DoubleArray(ch.talk.cands[run.lo + it].size) }
                for (t in 0 until n) {
                    val tr = ch.talk.turns[run.lo + t]
                    val cs = ch.talk.cands[run.lo + t]
                    if (tr.anchor != TalkTurn.NONE) continue
                    val g = tr.open.firstOrNull()?.let { goldOf(ch, it) }
                    var k = if (g == null) -1 else cs.indices.firstOrNull { cs[it] > 0 && strict(people.getValue(cs[it]), g) } ?: -1
                    if (k < 0 && g != null && g == narrator) k = cs.indexOf(CastTalk.NARRATOR)
                    if (k < 0) k = cs.indexOf(CastTalk.OTHER)
                    gold[t] = k
                    for (j in cs.indices) if (j != k) cost[t][j] = if (cs[j] > 0) WRONG else MISSED
                }
                ch.gold += gold
                ch.cost += cost
            }
            Book(chaps, rows, people, strict)
        }
        File(out, "base.csv").writeText(base.toString())
        val dim = TalkF.entries.size

        fun train(novels: List<String>): DoubleArray {
            val w = DoubleArray(dim)
            val sum = DoubleArray(dim)
            var steps = 0
            val items = novels.flatMap { n -> books.getValue(n).chaps.flatMap { ch -> ch.talk.runs.indices.filter { ri -> ch.cost[ri].any { it.size > 1 } }.map { ch to it } } }.toMutableList()
            val random = java.util.Random(7)
            repeat(PASSES) {
                items.shuffle(random)
                for ((ch, ri) in items) {
                    val run = ch.talk.runs[ri]
                    val d = ch.talk.decode(run, w, ch.cost[ri])
                    if (!d.label.contentEquals(ch.gold[ri])) {
                        val delta = DoubleArray(dim)
                        ch.talk.count(run, ch.gold[ri], delta, STEP)
                        ch.talk.count(run, d.label, delta, -STEP)
                        for (i in 0 until dim) w[i] += delta[i]
                    }
                    for (i in 0 until dim) sum[i] += w[i]
                    steps++
                }
            }
            return DoubleArray(dim) { sum[it] / steps }
        }

        val csv = StringBuilder()
        for (fold in 0 until FOLDS) {
            val held = names.filterIndexed { i, _ -> i % FOLDS == fold }
            val w = train(names - held.toSet())
            for (name in held) {
                val book = books.getValue(name)
                for (ch in book.chaps) for (run in ch.talk.runs) {
                    if ((run.lo until run.hi).none { ch.talk.turns[it].open.isNotEmpty() }) continue
                    val d = ch.talk.decode(run, w)
                    for (t in 0 until run.hi - run.lo) {
                        val tr = ch.talk.turns[run.lo + t]
                        val c = ch.talk.cands[run.lo + t][d.label[t]]
                        if (tr.open.isEmpty() || c <= 0) continue
                        val features = ch.talk.confidenceRow(run, t, d).joinToString(",")
                        for (q in tr.open) {
                            val r = book.rows.getValue(ch.offset + ch.quotes[q].start)
                            val strict = r.labelled && book.strict(book.people.getValue(c), r.goldSpeaker!!)
                            csv.append("$name,${r.type},${if (r.labelled) 1 else 0},${if (strict) 1 else 0},${if (r.predicted != null) 1 else 0},$features\n")
                        }
                    }
                }
            }
        }
        File(out, "rows.csv").writeText(csv.toString())
        val w = train(names)
        File(out, "weights.txt").writeText(TalkF.entries.joinToString(" ") { "${it.name}=${"%.4f".format(java.util.Locale.ROOT, w[it.ordinal])}" })
        println(File(out, "weights.txt").readText())
    }

    private companion object {
        const val PASSES = 8
        const val STEP = 0.1
        const val WRONG = 1.0
        const val MISSED = 0.3
        const val FOLDS = 3
    }
}
