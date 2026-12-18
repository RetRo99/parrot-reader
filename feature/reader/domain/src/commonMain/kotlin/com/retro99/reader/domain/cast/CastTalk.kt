package com.retro99.reader.domain.cast

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** One paragraph of talk as the conversation model sees it (made by [CastTagEngine.talkTurns]). */
internal class TalkTurn(
    /** Its first quote. */
    val first: Int,
    /** The quotes the model may name: none when the rules voiced the paragraph or two people are tagged in it. */
    val open: List<Int>,
    /** Paragraphs of narration between the talk before and this. */
    val gap: Int,
    val tag: Int,
    /** Of a "he said" or "she said" tag. */
    val gender: CastGender,
    /** The speaker the rules are sure of ([CastTalk.NARRATOR] for "I said", [CastTalk.OTHER] for a paragraph of two speakers), or [NONE]. */
    val anchor: Long,
    /** The rules' answer that is too unsure to voice, 0 when none. */
    val guess: Long,
    val guessRule: String,
    val guessConfidence: Double,
    /** People named in the paragraph's own narration, in the narration before it, called out to in its quotes, named in its quotes. */
    val narr: List<Long>,
    val before: List<Long>,
    val voc: Long,
    val said: Set<Long>,
    val length: Int,
) {
    companion object {
        const val NO_TAG = 0
        const val HE_SHE = 1
        const val DESCRIBED = 2
        const val FIRST_PERSON = 3
        const val NAME = 4
        const val NONE = -9L
    }
}

/** What the conversation model weighs. The weights are in [CastTalkWeights] (trained: `scripts/cast-talk/fit.py`). */
internal enum class TalkF {
    OTHER, OTHER_DESC, OTHER_PRON, OTHER_NAME, OTHER_NOGUESS, NARR, NARR_UNTAGGED,
    GUESS_HI, GUESS_MID, GUESS_LO, G_NAME, G_HE, G_UN, G_DE, G_DESC, G_TWO, G_X, NOT_GUESS,
    PRON_MATCH, PRON_MISMATCH, PRON_UNKNOWN,
    NARR_IN, NARR_LAST, NARR_ONLY, NARR_ABSENT, BTW_IN, BTW_LAST, BTW_ONLY, SELF_VOC, SELF_SAID,
    NEAR0, NEAR1, NEAR2, NEAR4, RANK0, RANK1, RANK2, RANK3, TOP2_2P, CH_LO, CH_MID, CH_HI,
    OTHER_SAME, SAME0, SAME1, SAME2, SAME0_2P, SAME_UNTAGGED0, SAME_UNTAGGED1,
    VOC_NEXT0, VOC_NEXT1, MENT_NEXT0, MENT_NEXT1, VOC_PREV0, VOC_PREV1, MENT_PREV0, MENT_PREV1,
    THREE00, OTHER_TWO, TWO00, TWO00_2P, TWO01,
}

/**
 * The conversation model of one chapter: who says each paragraph of talk, read from the whole back-and-forth at once. The speakers the
 * rules are sure of are fixed (anchors); every other paragraph gets the person, or nobody ([OTHER]), that makes the best-scoring
 * sequence, where a score is a sum of [TalkF] weights over each paragraph alone, each pair of neighbours and each pair two apart
 * (talk alternates). A second model ([CastTalkModel.probability]) then says how likely each such answer is right, and only the
 * likely ones are voiced. It never changes a quote the rules voiced.
 */
internal class CastTalk(private val people: Map<Long, CastCharacter>, val turns: List<TalkTurn>) {
    /** A stretch of talk with at most [MAX_GAP] paragraphs of narration between two paragraphs of it: turns [lo] until [hi]. */
    class Run(val lo: Int, val hi: Int)

    val runs = ArrayList<Run>()
    /** Who each turn may be: the people with signs nearby (most first), then [NARRATOR] in a chapter told by "I", then [OTHER]. */
    val cands = Array(turns.size) { LongArray(0) }
    private val near = Array(turns.size) { IntArray(0) }
    private val nspk = IntArray(turns.size)
    private val chapterCount = HashMap<Long, Int>()
    private var anchors = 0

    init {
        for (t in turns) if (t.anchor > 0) { chapterCount[t.anchor] = (chapterCount[t.anchor] ?: 0) + 1; anchors++ }
        val narrator = turns.count { it.tag == TalkTurn.FIRST_PERSON }.let { it > 0 && it * 100 >= turns.size * 3 }
        var lo = 0
        while (lo < turns.size) {
            var hi = lo + 1
            while (hi < turns.size && turns[hi].gap <= MAX_GAP) hi++
            runs += Run(lo, hi)
            for (t in lo until hi) {
                val tr = turns[t]
                val nt = HashMap<Long, Int>()
                val sc = LinkedHashMap<Long, Double>()
                fun add(c: Long, x: Double) { sc[c] = (sc[c] ?: 0.0) + x }
                for (j in max(lo, t - WIN)..min(hi - 1, t + WIN)) {
                    val o = turns[j]
                    val d = 1.0 / (1 + abs(j - t))
                    if (o.anchor > 0) { add(o.anchor, 6 * d); if (j != t) nt[o.anchor] = (nt[o.anchor] ?: 0) + 1 }
                    if (o.guess > 0) add(o.guess, 3 * d + if (j == t) 50 else 0)
                    if (o.voc > 0) add(o.voc, 2 * d)
                    for (c in o.narr) add(c, 1.5 * d)
                    for (c in o.before) add(c, 0.5 * d)
                }
                nspk[t] = nt.size
                cands[t] = if (tr.anchor != TalkTurn.NONE) longArrayOf(tr.anchor) else {
                    val top = sc.entries.sortedByDescending { it.value }.take(KMAX).map { it.key }
                    (top + (if (narrator) listOf(NARRATOR) else emptyList()) + OTHER).toLongArray()
                }
                near[t] = IntArray(cands[t].size) { nt[cands[t][it]] ?: 0 }
            }
            lo = hi
        }
    }

    private inline fun unary(t: Int, k: Int, emit: (TalkF) -> Unit) {
        val tr = turns[t]
        if (tr.anchor != TalkTurn.NONE) return
        val c = cands[t][k]
        if (c == OTHER) {
            emit(TalkF.OTHER)
            when (tr.tag) { TalkTurn.DESCRIBED -> emit(TalkF.OTHER_DESC); TalkTurn.HE_SHE -> emit(TalkF.OTHER_PRON); TalkTurn.NAME -> emit(TalkF.OTHER_NAME); else -> {} }
            if (tr.guess == 0L) emit(TalkF.OTHER_NOGUESS)
            return
        }
        if (c == NARRATOR) { emit(TalkF.NARR); if (tr.tag == TalkTurn.NO_TAG) emit(TalkF.NARR_UNTAGGED); return }
        if (tr.guess == c) {
            emit(if (tr.guessConfidence >= 0.85) TalkF.GUESS_HI else if (tr.guessConfidence >= 0.75) TalkF.GUESS_MID else TalkF.GUESS_LO)
            emit(ruleFamily(tr.guessRule))
            if (several(tr.guessRule)) emit(TalkF.G_TWO)
            if (tr.guessRule.endsWith("/x")) emit(TalkF.G_X)
        } else if (tr.guess > 0) emit(TalkF.NOT_GUESS)
        if (tr.tag == TalkTurn.HE_SHE) {
            val g = people[c]?.gender ?: CastGender.Unknown
            emit(if (g == CastGender.Unknown) TalkF.PRON_UNKNOWN else if (g == tr.gender) TalkF.PRON_MATCH else TalkF.PRON_MISMATCH)
        }
        if (c in tr.narr) {
            emit(TalkF.NARR_IN)
            if (tr.narr.last() == c) emit(TalkF.NARR_LAST)
            if (tr.narr.all { it == c }) emit(TalkF.NARR_ONLY)
        } else if (tr.narr.isNotEmpty() && tr.tag == TalkTurn.NO_TAG) emit(TalkF.NARR_ABSENT)
        if (c in tr.before) {
            emit(TalkF.BTW_IN)
            if (tr.before.last() == c) emit(TalkF.BTW_LAST)
            if (tr.before.all { it == c }) emit(TalkF.BTW_ONLY)
        }
        if (tr.voc == c) emit(TalkF.SELF_VOC) else if (c in tr.said) emit(TalkF.SELF_SAID)
        val n = near[t][k]
        emit(if (n == 0) TalkF.NEAR0 else if (n == 1) TalkF.NEAR1 else if (n <= 3) TalkF.NEAR2 else TalkF.NEAR4)
        emit(when (k) { 0 -> TalkF.RANK0; 1 -> TalkF.RANK1; 2 -> TalkF.RANK2; else -> TalkF.RANK3 })
        if (k <= 1 && nspk[t] <= 2) emit(TalkF.TOP2_2P)
        val ch = chapterCount[c] ?: 0
        emit(if (ch < 2) TalkF.CH_LO else if (ch < 8) TalkF.CH_MID else TalkF.CH_HI)
    }

    /** [a] says turn t - 1 and [b] turn [t]. */
    private inline fun pair(t: Int, a: Long, b: Long, emit: (TalkF) -> Unit) {
        val tr = turns[t]
        val prev = turns[t - 1]
        val tight = tr.gap == 0
        if (a == b) {
            if (a == OTHER) emit(TalkF.OTHER_SAME) else {
                emit(if (tight) TalkF.SAME0 else if (tr.gap == 1) TalkF.SAME1 else TalkF.SAME2)
                if (tight && nspk[t] <= 2) emit(TalkF.SAME0_2P)
                if (tr.tag == TalkTurn.NO_TAG && prev.tag == TalkTurn.NO_TAG) emit(if (tight) TalkF.SAME_UNTAGGED0 else TalkF.SAME_UNTAGGED1)
            }
        }
        if (b > 0) {
            if (prev.voc == b) emit(if (tight) TalkF.VOC_NEXT0 else TalkF.VOC_NEXT1)
            else if (b in prev.said) emit(if (tight) TalkF.MENT_NEXT0 else TalkF.MENT_NEXT1)
        }
        if (a > 0) {
            if (tr.voc == a) emit(if (tight) TalkF.VOC_PREV0 else TalkF.VOC_PREV1)
            else if (a in tr.said) emit(if (tight) TalkF.MENT_PREV0 else TalkF.MENT_PREV1)
        }
    }

    /** [z] says turn t - 2 and [b] turn [t]. */
    private inline fun triple(t: Int, z: Long, b: Long, emit: (TalkF) -> Unit) {
        val tight = turns[t].gap == 0 && turns[t - 1].gap == 0
        if (z != b) { if (z != OTHER && b != OTHER && tight) emit(TalkF.THREE00); return }
        if (b == OTHER) { if (tight) emit(TalkF.OTHER_TWO); return }
        if (tight) { emit(TalkF.TWO00); if (nspk[t] <= 2) emit(TalkF.TWO00_2P) } else emit(TalkF.TWO01)
    }

    /** The best sequence of a run: per turn the index into [cands], how far it is ahead of the next best choice there, and that choice. */
    class Decoded(val label: IntArray, val margin: DoubleArray, val second: IntArray, val unary: Array<DoubleArray>)

    /** [cost] (training only) is added to each choice's score. */
    fun decode(run: Run, w: DoubleArray, cost: Array<DoubleArray>? = null): Decoded {
        val n = run.hi - run.lo
        val size = IntArray(n) { cands[run.lo + it].size }
        val u = Array(n) { DoubleArray(size[it]) }
        for (t in 0 until n) for (k in 0 until size[t]) {
            var s = cost?.get(t)?.get(k) ?: 0.0
            unary(run.lo + t, k) { s += w[it.ordinal] }
            u[t][k] = s
        }
        val m = Array(n) { DoubleArray(size[it]) { NEG } }
        if (n == 1) u[0].copyInto(m[0]) else {
            // alpha[t][a][b]: the best score up to turn t with a at t - 1 and b at t; beta: the best score after it
            val alpha = arrayOfNulls<Array<DoubleArray>>(n)
            val beta = arrayOfNulls<Array<DoubleArray>>(n)
            val p = arrayOfNulls<Array<DoubleArray>>(n)
            val d = arrayOfNulls<Array<DoubleArray>>(n)
            for (t in 1 until n) {
                val g = run.lo + t
                p[t] = Array(size[t - 1]) { a -> DoubleArray(size[t]) { b -> var s = 0.0; pair(g, cands[g - 1][a], cands[g][b]) { s += w[it.ordinal] }; s } }
                if (t >= 2) d[t] = Array(size[t - 2]) { z -> DoubleArray(size[t]) { b -> var s = 0.0; triple(g, cands[g - 2][z], cands[g][b]) { s += w[it.ordinal] }; s } }
            }
            alpha[1] = Array(size[0]) { a -> DoubleArray(size[1]) { b -> u[0][a] + u[1][b] + p[1]!![a][b] } }
            for (t in 2 until n) {
                val before = alpha[t - 1]!!
                alpha[t] = Array(size[t - 1]) { a -> DoubleArray(size[t]) { b ->
                    var best = NEG
                    for (z in 0 until size[t - 2]) { val s = before[z][a] + d[t]!![z][b]; if (s > best) best = s }
                    best + u[t][b] + p[t]!![a][b]
                } }
            }
            beta[n - 1] = Array(size[n - 2]) { DoubleArray(size[n - 1]) }
            for (t in n - 2 downTo 1) {
                val after = beta[t + 1]!!
                beta[t] = Array(size[t - 1]) { a -> DoubleArray(size[t]) { b ->
                    var best = NEG
                    for (c in 0 until size[t + 1]) { val s = u[t + 1][c] + p[t + 1]!![b][c] + d[t + 1]!![a][c] + after[b][c]; if (s > best) best = s }
                    best
                } }
            }
            for (t in 1 until n) for (a in 0 until size[t - 1]) for (b in 0 until size[t]) {
                val s = alpha[t]!![a][b] + beta[t]!![a][b]
                if (s > m[t][b]) m[t][b] = s
                if (t == 1 && s > m[0][a]) m[0][a] = s
            }
        }
        val label = IntArray(n)
        val second = IntArray(n) { -1 }
        val margin = DoubleArray(n) { MAX_MARGIN }
        for (t in 0 until n) {
            for (k in 1 until size[t]) if (m[t][k] > m[t][label[t]]) label[t] = k
            for (k in 0 until size[t]) if (k != label[t] && (second[t] < 0 || m[t][k] > m[t][second[t]])) second[t] = k
            if (second[t] >= 0) margin[t] = min(MAX_MARGIN, m[t][label[t]] - m[t][second[t]])
        }
        return Decoded(label, margin, second, u)
    }

    /** Training: adds [sign] to [into] for every feature of the run's sequence [label]. */
    fun count(run: Run, label: IntArray, into: DoubleArray, sign: Double) {
        for (t in label.indices) {
            val g = run.lo + t
            unary(g, label[t]) { into[it.ordinal] += sign }
            if (t >= 1) pair(g, cands[g - 1][label[t - 1]], cands[g][label[t]]) { into[it.ordinal] += sign }
            if (t >= 2) triple(g, cands[g - 2][label[t - 2]], cands[g][label[t]]) { into[it.ordinal] += sign }
        }
    }

    /** What [CastTalkModel.probability] reads of the answer for turn [t] of [run]. The order is the trees' feature order: add at the end only. */
    fun confidenceRow(run: Run, t: Int, d: Decoded): DoubleArray {
        val g = run.lo + t
        val n = run.hi - run.lo
        val tr = turns[g]
        val c = cands[g][d.label[t]]
        fun who(j: Int) = if (j in 0 until n) cands[run.lo + j][d.label[j]] else TalkTurn.NONE
        fun anchored(j: Int) = j in 0 until n && turns[run.lo + j].anchor.let { it > 0 || it == NARRATOR }
        fun flag(x: Boolean) = if (x) 1.0 else 0.0
        var unaryMargin = MAX_MARGIN
        for (k in d.unary[t].indices) if (k != d.label[t]) unaryMargin = min(unaryMargin, d.unary[t][d.label[t]] - d.unary[t][k])
        var anchorBefore = 99
        for (j in t - 1 downTo 0) if (anchored(j)) { anchorBefore = t - j; break }
        var anchorAfter = 99
        for (j in t + 1 until n) if (anchored(j)) { anchorAfter = j - t; break }
        val gender = people[c]?.gender ?: CastGender.Unknown
        val second = if (d.second[t] < 0) TalkTurn.NONE else cands[g][d.second[t]]
        val r = tr.guessRule
        return doubleArrayOf(
            d.margin[t], unaryMargin, tr.tag.toDouble(),
            if (tr.guess == 0L) 0.0 else if (tr.guess == c) 1.0 else -1.0, tr.guessConfidence,
            if (r.isEmpty()) 0.0 else when (ruleFamily(r)) { TalkF.G_NAME -> 1.0; TalkF.G_HE -> 2.0; TalkF.G_UN -> 3.0; TalkF.G_DE -> 4.0; else -> 5.0 },
            flag(several(r)), flag(r.endsWith("/x")), flag('~' in r),
            cands[g].size.toDouble(), tr.gap.toDouble(), if (t + 1 < n) turns[g + 1].gap.toDouble() else 9.0,
            flag(who(t - 1) == c), flag(anchored(t - 1)), flag(who(t + 1) == c), flag(anchored(t + 1)),
            flag(who(t - 2) == c), flag(anchored(t - 2)), flag(who(t + 2) == c), flag(anchored(t + 2)),
            flag(c in tr.narr), tr.narr.size.toDouble(), flag(c in tr.before),
            flag(t > 0 && turns[g - 1].voc == c), flag(t + 1 < n && turns[g + 1].voc == c),
            if (tr.voc == c) 2.0 else if (c in tr.said) 1.0 else 0.0,
            if (tr.tag != TalkTurn.HE_SHE || gender == CastGender.Unknown) 0.0 else if (gender == tr.gender) 1.0 else -1.0,
            near[g][d.label[t]].toDouble(), (chapterCount[c] ?: 0).toDouble(), (chapterCount[c] ?: 0).toDouble() / max(1, anchors),
            d.label[t].toDouble(), n.toDouble(), anchorBefore.toDouble(), anchorAfter.toDouble(),
            tr.open.size.toDouble(), tr.length.toDouble(), nspk[g].toDouble(),
            when { second == TalkTurn.NONE -> -1.0; second == OTHER -> 0.0; second == NARRATOR -> 2.0; else -> 1.0 },
            people.size.toDouble(), flag(gender != CastGender.Unknown), flag(who(t - 1) == OTHER), flag(who(t + 1) == OTHER),
            flag(who(t - 2) == c && who(t + 2) == c), turns.size.toDouble(),
        )
    }

    /** Quote index to the person the talk points to and how likely that is right, for quotes the rules did not voice. */
    fun answers(threshold: Double = CastTalkWeights.THRESHOLD): Map<Int, RuleAnswer> {
        val out = HashMap<Int, RuleAnswer>()
        for (run in runs) {
            if ((run.lo until run.hi).none { turns[it].open.isNotEmpty() }) continue
            val d = decode(run, CastTalkModel.weights)
            for (t in 0 until run.hi - run.lo) {
                val tr = turns[run.lo + t]
                val c = cands[run.lo + t][d.label[t]]
                if (tr.open.isEmpty() || c <= 0) continue
                val p = CastTalkModel.probability(confidenceRow(run, t, d))
                if (p >= threshold) for (q in tr.open) out[q] = RuleAnswer(c, RULE, p)
            }
        }
        return out
    }

    companion object {
        /**
         * Off in the app (cast-rules-push, 2026-11-14): once the rules took the sure quotes, no threshold kept the model's own quotes
         * 95% right on novels its trees did not see (0.95 read 92.6), and at 0.94 one held-out novel fell under the 92 floor.
         * Turn on again only when `scripts/cast-talk/fit.py` picks a threshold, and bump [CastJob.RULES_REVISION] with it.
         */
        const val ENABLED = false
        const val OTHER = 0L
        const val NARRATOR = -1L
        const val RULE = "talk"
        private const val KMAX = 10
        private const val WIN = 10
        private const val MAX_GAP = 3
        private const val NEG = -1e18
        private const val MAX_MARGIN = 20.0

        /** The rule had two or more signs that agree ("un:x2", "he:sj2", "he:sn3~"). */
    private fun several(rule: String) = rule.substringBefore('/').trimEnd('~').lastOrNull()?.isDigit() == true

    private fun ruleFamily(rule: String) = when {
            rule == "desc" -> TalkF.G_DESC
            rule.startsWith("he:") -> TalkF.G_HE
            rule.startsWith("un:") -> TalkF.G_UN
            rule.startsWith("de:") -> TalkF.G_DE
            else -> TalkF.G_NAME
        }

        fun of(chapter: CastChapter, engine: CastTagEngine, scored: Map<Int, RuleAnswer>) = CastTalk(chapter.characters.associateBy { it.id }, engine.talkTurns(scored))
    }
}

/** The trained numbers of [CastTalk], read from [CastTalkWeights] on first use. */
internal object CastTalkModel {
    val weights: DoubleArray by lazy {
        val byName = TalkF.entries.associateBy { it.name }
        DoubleArray(TalkF.entries.size).also { w ->
            for (kv in CastTalkWeights.LINEAR.split(' ')) { val at = kv.indexOf('='); if (at > 0) byName[kv.substring(0, at)]?.let { w[it.ordinal] = kv.substring(at + 1).toDouble() } }
        }
    }

    /** A boosted tree: node 0 is the root; a node with [feature] under 0 is a leaf. */
    private class Tree(val feature: IntArray, val threshold: DoubleArray, val left: IntArray, val right: IntArray, val value: DoubleArray)

    private val trees: List<Tree> by lazy {
        CastTalkWeights.TREES.flatMap { it.split('|') }.filter { it.isNotEmpty() }.map { tree ->
            val nodes = tree.split(';').map { it.split(',') }
            Tree(
                IntArray(nodes.size) { if (nodes[it].size == 1) -1 else nodes[it][0].toInt() },
                DoubleArray(nodes.size) { if (nodes[it].size == 1) 0.0 else nodes[it][1].toDouble() },
                IntArray(nodes.size) { if (nodes[it].size == 1) 0 else nodes[it][2].toInt() },
                IntArray(nodes.size) { if (nodes[it].size == 1) 0 else nodes[it][3].toInt() },
                DoubleArray(nodes.size) { if (nodes[it].size == 1) nodes[it][0].toDouble() else 0.0 },
            )
        }
    }

    /** How likely the answer described by [row] ([CastTalk.confidenceRow]) is right, 0..1; 0 when there are no trees. */
    fun probability(row: DoubleArray): Double {
        if (trees.isEmpty()) return 0.0
        var s = CastTalkWeights.BASE
        for (t in trees) {
            var i = 0
            while (t.feature[i] >= 0) i = if (row[t.feature[i]] <= t.threshold[i]) t.left[i] else t.right[i]
            s += t.value[i]
        }
        return 1.0 / (1.0 + exp(-s))
    }
}
