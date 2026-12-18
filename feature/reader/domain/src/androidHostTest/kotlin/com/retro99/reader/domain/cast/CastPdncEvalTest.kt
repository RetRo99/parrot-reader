package com.retro99.reader.domain.cast

import org.junit.Assume.assumeNotNull
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The repeatable evaluation of Cast attribution on the Project Dialogism Novel Corpus (see [PdncEval]). Skipped where the corpus is not
 * checked out. Writes `build/cast-eval/latest.md` (table), `rules.md` (each rule on its own) and `<novel>.tsv` (every quote, for reading
 * the mistakes; study novels only). `PDNC_EXTRA=held,final,calib` (any of them) adds novels never tuned on (tables and sums only);
 * `PDNC_TALK=0` / `=1` measures without / with the conversation model (unset: as the app runs, [CastTalk.ENABLED]); `PDNC_RULES=legacy` measures the rules develop had before (into `build/cast-eval/legacy/`, no floors).
 * The floors are on STRICT scoring.
 */
class CastPdncEvalTest {
    @Test fun `strict scoring needs the gold speaker's own name or listed alias`() {
        val styles = mapOf("Hercule Poirot" to setOf("Mr. Poirot", "Hercule Poirot", "Monsieur Poirot"), "Mr. Hastings" to setOf("Hastings"))
        assertTrue(PdncEval.strictRight("Mr. Poirot", setOf("Mr. Poirot"), "Hercule Poirot", styles))
        assertTrue(PdncEval.strictRight("the Admiral", emptySet(), "Admiral Croft", mapOf("Admiral Croft" to setOf("The Admiral"))))
        assertTrue(PdncEval.strictRight("Josie Pye", setOf("Josie Pye", "Josie"), "Josie Pye", styles), "a speaker the corpus names but does not list")
        // the person's own name is not listed, another of their spellings is, for this gold character only
        assertTrue(PdncEval.strictRight("Poirot", setOf("Poirot", "Mr. Poirot"), "Hercule Poirot", styles))
        assertFalse(PdncEval.strictRight("Poirot", setOf("Poirot", "Mr. Poirot"), "Mr. Hastings", styles))
        // no listed spelling at all: a shared name word is not enough
        assertFalse(PdncEval.strictRight("Charles", setOf("Charles"), "Charles Musgrove", mapOf("Charles Musgrove" to setOf("Musgrove"))))
        // two gold characters folded into one person: right for neither by the spellings, only by the person's own name
        val two = mapOf("Mr. Sowerberry" to setOf("Sowerberry"), "Mrs. Sowerberry" to setOf("Sowerberry"), "Charles Musgrove" to emptySet(), "Charles Hayter" to emptySet())
        assertFalse(PdncEval.strictRight("Mrs. Sowerberry", setOf("Mrs. Sowerberry", "Sowerberry"), "Mr. Sowerberry", two))
        assertTrue(PdncEval.strictRight("Mrs. Sowerberry", setOf("Mrs. Sowerberry", "Sowerberry"), "Mrs. Sowerberry", two))
        assertFalse(PdncEval.strictRight("Charles", setOf("Charles", "Charles Musgrove", "Charles Hayter"), "Charles Musgrove", two))
    }

    @Test fun `a name listed for two gold characters is right for neither unless it is the speaker's own name`() {
        val bennets = mapOf("Jane Bennet" to setOf("Miss Bennet", "Jane"), "Elizabeth Bennet" to setOf("Miss Bennet", "Lizzy"))
        assertFalse(PdncEval.strictRight("Miss Bennet", setOf("Miss Bennet"), "Jane Bennet", bennets))
        assertFalse(PdncEval.strictRight("Miss Bennet", setOf("Miss Bennet"), "Elizabeth Bennet", bennets))
        assertTrue(PdncEval.strictRight("Jane Bennet", setOf("Jane Bennet", "Miss Bennet"), "Jane Bennet", bennets), "her own name")
        assertTrue(PdncEval.strictRight("Lizzy", setOf("Lizzy"), "Elizabeth Bennet", bennets), "listed for her alone")
    }

    @Test fun `a person named only by a first name two gold characters share is right leniently and wrong strictly`() {
        val said = (1..4).joinToString("\n\n") { "They sat down, and Charles looked at Mary for a while. “It is day $it,” said Charles." }
        val text = "$said\n\n“Is it?” said Mary."
        val spans = Regex("“[^”]*”").findAll(text).map { it.range }.toList()
        val musgrove = PdncEval.GoldChar(0, "Charles Musgrove", setOf("Charles Musgrove"))
        val hayter = PdncEval.GoldChar(1, "Charles Hayter", setOf("Charles Hayter"))
        val mary = PdncEval.GoldChar(2, "Mary Musgrove", setOf("Mary"))
        val gold = spans.mapIndexed { i, r -> PdncEval.GoldQuote(if (i < 4) "Charles Musgrove" else "Mary Musgrove", "Explicit", listOf(r)) }
        val rows = PdncEval.run(PdncEval.Novel("made-up", text, listOf(musgrove, hayter, mary), gold)).stats.rows
        val charles = rows.filter { it.predicted == "Charles" }
        assertTrue(charles.size == 4 && charles.all { it.right }, "lenient: " + rows.map { it.predicted to it.right })
        assertTrue(charles.none { it.strict }, "strict: " + charles.map { it.strict })
        assertTrue(rows.last().predicted == "Mary" && rows.last().strict)
    }

    @Test fun `PDNC strict precision and coverage stay above the floors`() {
        val dir = PdncEval.dataDir()
        assumeNotNull(dir)
        val legacy = (System.getProperty("pdnc.rules") ?: System.getenv("PDNC_RULES")) == "legacy"
        val talk = System.getenv("PDNC_TALK")?.let { it != "0" } ?: CastTalk.ENABLED
        fun rules(): Attributor = if (legacy) PdncLegacyRules() else SpeechTagRules(talk = talk)
        val runs = LinkedHashMap<String, PdncEval.Run>()
        val out = File(if (legacy) "build/cast-eval/legacy" else "build/cast-eval").also { it.mkdirs() }
        val extra = (System.getProperty("pdnc.extra") ?: System.getenv("PDNC_EXTRA")).orEmpty()
        val sets = extra.split(',').mapNotNull { when (it) { "held" -> "held-out" to PdncEval.HELD_OUT; "final" -> "final" to PdncEval.FINAL_ONLY; "calib" -> "calibration" to PdncEval.CALIBRATION; else -> null } }.toMap()
        val calibration = ArrayList<PdncEval.Row>()
        for ((set, novels) in sets) {
            val heldRuns = novels.associateWithTo(LinkedHashMap()) { PdncEval.run(PdncEval.load(dir!!, it), rules()) }
            File(out, "$set.md").writeText(PdncEval.table(heldRuns).also(::println))
            File(out, "$set.rules.md").writeText(PdncEval.ruleTable(heldRuns.values.flatMap { it.stats.rows }))
            if (set == "calibration") calibration += heldRuns.values.flatMap { it.stats.rows }
            File(out, "$set.confusions.tsv").writeText(PdncEval.confusions(heldRuns.values.flatMap { it.stats.rows }))
            for ((n, r) in heldRuns) File(out, "$n.chars.txt").writeText(r.characters.joinToString("\n") { "${it.id}\t${it.name}\t${it.gender}\t${it.aliases}" })
        }
        for (n in PdncEval.STUDY_NOVELS) {
            val run = PdncEval.run(PdncEval.load(dir!!, n), rules())
            runs[n] = run
            File(out, "$n.chars.txt").writeText(run.characters.joinToString("\n") { "${it.id}\t${it.name}\t${it.gender}\t${it.aliases}" })
            File(out, "$n.tsv").writeText(run.stats.rows.joinToString("\n") { r ->
                fun mark(some: Boolean, strict: Boolean, lenient: Boolean) = if (!some) "none" else if (strict) "right" else if (lenient) "WRONG-strict" else "WRONG"
                listOf(r.start, r.type, r.goldSpeaker ?: "", r.predicted ?: "", mark(r.predicted != null, r.strict, r.right), r.rule, r.confidence ?: "", r.before, r.quote, r.after, r.candidate ?: "", mark(r.candidate != null, r.candidateStrict, r.candidateRight), if (r.labelled) "L" else "U").joinToString("\t")
            })
        }
        val table = PdncEval.table(runs)
        File(out, "narrators.txt").writeText(PdncEval.narratorSigns.entries.joinToString("\n") { "${it.key}\t${it.value}" })
        File(out, "latest.md").writeText(table)
        File(out, "rules.md").writeText(PdncEval.ruleTable(runs.values.flatMap { it.stats.rows }))
        File(out, "confusions.tsv").writeText(PdncEval.confusions(runs.values.flatMap { it.stats.rows }))
        // what the confidences in CastTagEngine are read from: study and calibration novels together
        if (calibration.isNotEmpty()) File(out, "study+calibration.rules.md").writeText(PdncEval.ruleTable(runs.values.flatMap { it.stats.rows } + calibration))
        println(table)
        if (legacy) return
        val all = PdncEval.Stats(runs.values.flatMap { it.stats.rows })
        assertTrue(all.precisionStrict >= FLOOR_PRECISION, "overall strict precision ${all.precisionStrict}")
        assertTrue(all.coverage >= (if (talk) FLOOR_COVERAGE else 0.33), "overall coverage ${all.coverage}")
        for ((n, r) in runs) assertTrue(r.stats.precisionStrict >= FLOOR_BOOK_PRECISION, "$n strict precision ${r.stats.precisionStrict}")
    }

    private companion object {
        const val FLOOR_PRECISION = 0.95
        const val FLOOR_BOOK_PRECISION = 0.92
        const val FLOOR_COVERAGE = 0.36
    }
}
