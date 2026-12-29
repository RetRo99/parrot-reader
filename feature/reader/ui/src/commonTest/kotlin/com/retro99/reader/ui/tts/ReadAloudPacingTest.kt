package com.retro99.reader.ui.tts

import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ReadAloudPacingTest {

    private fun pieces(vararg speech: Double) = speech.map { PacingPiece(it) }

    /** The longest silence after the first sound when speech starts [hold] s after the first piece, one piece made at a time. */
    private fun worstGap(first: Double, ahead: List<PacingPiece>, rate: Double, hold: Double): Double {
        var madeAt = 0.0
        var playedUntil = hold + first
        var worst = 0.0
        for (piece in ahead) {
            if (!piece.ready) madeAt += rate * piece.speechSec
            val gap = max(0.0, madeAt - playedUntil)
            worst = max(worst, gap)
            playedUntil = max(playedUntil, madeAt) + piece.speechSec
        }
        return worst
    }

    /** What a replay of measured pieces came to: the wait before the first sound, and the silence after it. */
    private class Replay(val holdSec: Double, val silenceSec: Double, val neededSec: Double, val decisions: List<Pair<Long, Long>> = emptyList())

    /**
     * Pieces made one at a time as measured ([speechMs] to [workMs], piece 0 already made when the clock starts), the wait decided
     * at the start and again as each piece finishes, as the engine does. Playback of a piece takes its speech / [speed].
     * [charList]: the characters of each piece (else speech / 62); [exactSpeech]: pieces not made yet are taken at their true speech
     * length (the table that tells the speech estimate's share of a wait from the work estimate's).
     */
    private fun replay(
        sequence: List<Pair<Long, Long>>, speed: Double = 1.0, unreadFirst: Boolean = false,
        charList: List<Int>? = null, exactSpeech: Boolean = false,
    ): Replay {
        val n = sequence.size
        val chars = { i: Int -> charList?.get(i) ?: (sequence[i].first / 62).toInt() }
        val meter = ProductionMeter()
        if (!unreadFirst) meter.record(chars(0), sequence[0].first, sequence[0].second)
        val done = LongArray(n)
        for (i in 1 until n) done[i] = done[i - 1] + sequence[i].second
        fun play(i: Int) = sequence[i].first / speed / 1000.0
        fun ahead(now: Long) = ReadAloudPacing.view(
            1, n, ReadAloudPacing.MAX_LOOKAHEAD, (meter.msPerChar ?: 62.0) / speed,
            chars = chars, speechMs = { if (done[it] <= now || exactSpeech) (sequence[it].first / speed).toLong() else null }, ready = { done[it] <= now },
            estimateMs = { c -> meter.estimateSpeechMs(c)?.let { (it / speed).toLong() } },
        )
        val hold = FirstSoundHold()
        val decisions = mutableListOf<Pair<Long, Long>>()
        var deadline = hold.decide(0L, play(0), ahead(0L), meter.workSlope, speed, meter.settled)
        decisions += 0L to deadline
        for (i in 1 until n) {
            if (done[i] >= deadline) break
            meter.record(chars(i), sequence[i].first, sequence[i].second)
            deadline = hold.decide(done[i], play(0), ahead(done[i]), meter.workSlope, speed, meter.settled)
            decisions += done[i] to deadline
        }
        var playedUntil = deadline / 1000.0 + play(0)
        var silence = 0.0
        var banked = play(0)
        var needed = 0.0
        for (i in 1 until n) {
            needed = max(needed, done[i] / 1000.0 - banked)
            banked += play(i)
            val start = max(playedUntil, done[i] / 1000.0)
            silence += start - playedUntil
            playedUntil = start + play(i)
        }
        return Replay(deadline / 1000.0, silence, needed, decisions)
    }

    // Characters of each piece, from the pacing.hold log of a Safari run (25, 29, 24, 221) and the Brave walk text (38, 45, 22, 222);
    // the fifth piece's characters were not logged and are taken from its speech at the fitted 556 ms + 75 ms a character.
    private val safariChars = listOf(25, 29, 24, 221, 105)
    private val braveChars = listOf(38, 45, 22, 222, 125)
    private val braveFast = listOf(3270L to 1320L, 4093L to 975L, 2206L to 533L, 17255L to 3970L)
    private val safariA = listOf(2508L to 1689L, 3274L to 1805L, 2229L to 1182L, 18947L to 9622L, 8916L to 4453L)
    private val safariB = listOf(2508L to 1945L, 3274L to 1979L, 2229L to 1321L, 18947L to 9952L, 8916L to 4558L)
    private val slowed = listOf(3270L to 2162L, 4093L to 2528L, 2206L to 1370L, 17255L to 9429L, 9920L to 5413L)

    @Test
    fun `a fast voice measured on the browser is never held`() {
        assertEquals(0.0, replay(braveFast).holdSec)
    }

    @Test
    fun `the measured slow voices leave under a second of silence and are held little over what they need`() {
        for ((name, run) in listOf("safari a" to (safariA to safariChars), "safari b" to (safariB to safariChars), "slowed" to (slowed to braveChars))) {
            val r = replay(run.first, charList = run.second)
            println("replay $name hold=${r.holdSec} silence=${r.silenceSec} needed=${r.neededSec}")
            assertTrue(r.silenceSec <= 1.0, "$name silence ${r.silenceSec}")
            assertTrue(r.holdSec <= r.neededSec + 2.0, "$name hold ${r.holdSec} needed ${r.neededSec}")
        }
    }

    @Test
    fun `a faster playback speed is held for as the bank runs out sooner`() {
        for (speed in listOf(1.5, 2.0)) {
            val r = replay(slowed, speed)
            println("replay slowed x$speed hold=${r.holdSec} silence=${r.silenceSec} needed=${r.neededSec}")
            assertTrue(r.silenceSec <= 1.0, "x$speed silence ${r.silenceSec}")
            assertTrue(r.holdSec <= r.neededSec + 2.0, "x$speed hold ${r.holdSec} needed ${r.neededSec}")
        }
    }

    @Test
    fun `a prepared first piece is held for when pieces behind it are not ready`() {
        // arithmetic: the first piece's audio is banked, the rest still has to be made at 0.55 of real time
        val ahead = pieces(3.3, 2.2, 18.9, 8.9)
        assertTrue(ReadAloudPacing.holdSec(2.5, ahead, 0.55) > 1.0)
    }

    @Test
    fun `pieces that are all ready are never held for at any rate`() {
        val ahead = listOf(PacingPiece(3.3, true), PacingPiece(18.9, true), PacingPiece(8.9, true))
        for (rate in listOf(0.1, 0.55, 0.95)) assertEquals(0.0, ReadAloudPacing.holdSec(2.5, ahead, rate, 1.5))
    }

    @Test
    fun `a shortfall under a second is not held`() {
        // 0.6 s of silence at most (a fast voice whose first sample carried the model warm-up): started as today
        assertEquals(0.0, ReadAloudPacing.holdSec(1.0, pieces(2.3), 0.7))
        assertTrue(ReadAloudPacing.holdSec(1.0, pieces(2.3), 0.9) > 1.0)
    }

    @Test
    fun `the measured walk leaves no silence and holds only what the arithmetic needs`() {
        val ahead = pieces(3.3, 2.2, 18.9, 8.9)
        val hold = ReadAloudPacing.holdSec(2.5, ahead, 0.55)
        assertEquals(5.4, hold, 0.05)
        assertEquals(0.0, worstGap(2.5, ahead, 0.55, hold), 0.001)
        assertTrue(worstGap(2.5, ahead, 0.55, hold - 0.1) > 0.05)
    }

    @Test
    fun `a fast voice starts at once`() {
        val ahead = pieces(3.3, 2.2, 18.9, 8.9)
        assertEquals(0.0, ReadAloudPacing.holdSec(2.5, ahead, 0.1))
        assertEquals(0.0, ReadAloudPacing.holdSec(2.5, ahead, 0.25))
    }

    @Test
    fun `prepared pieces never wait`() {
        val ahead = listOf(PacingPiece(3.3, true), PacingPiece(2.2, true), PacingPiece(18.9, true))
        assertEquals(0.0, ReadAloudPacing.holdSec(2.5, ahead, 0.55))
    }

    @Test
    fun `a long sentence second is held for`() {
        val ahead = pieces(18.9, 2.2, 3.3)
        val hold = ReadAloudPacing.holdSec(2.5, ahead, 0.55)
        assertEquals(7.9, hold, 0.05)
        assertEquals(0.0, worstGap(2.5, ahead, 0.55, hold), 0.001)
    }

    @Test
    fun `two long sentences in a row are held for together`() {
        val ahead = pieces(3.0, 18.9, 18.9, 2.0)
        val hold = ReadAloudPacing.holdSec(2.5, ahead, 0.55)
        assertEquals(0.0, worstGap(2.5, ahead, 0.55, hold), 0.001)
        assertTrue(hold > 5.0)
    }

    @Test
    fun `slower than real time is never held for`() {
        val ahead = pieces(3.3, 2.2, 18.9, 8.9)
        assertEquals(0.0, ReadAloudPacing.holdSec(2.5, ahead, 1.3))
        assertEquals(0.0, ReadAloudPacing.holdSec(2.5, ahead, 1.0))
    }

    @Test
    fun `a hold the voice would need more of is capped`() {
        val ahead = pieces(40.0, 40.0)
        assertEquals(ReadAloudPacing.HOLD_CAP_SEC, ReadAloudPacing.holdSec(2.5, ahead, 0.95))
    }

    @Test
    fun `a hold decided again never passes its cap in all and ends at once when nothing is missing`() {
        val hold = FirstSoundHold()
        val slow = pieces(19.0, 19.0)
        assertEquals(8_000L, hold.decide(nowMs = 0L, firstSpeechSec = 2.0, ahead = slow, rate = 0.9))
        // 6 s on the voice looks as slow: the wait still ends 8 s after the first decision, not 8 s from now
        assertEquals(8_000L, hold.decide(nowMs = 6_000L, firstSpeechSec = 2.0, ahead = slow, rate = 0.9))
        assertEquals(6_500L, hold.decide(nowMs = 6_500L, firstSpeechSec = 2.0, ahead = pieces(), rate = 0.9))
    }

    @Test
    fun `no rate measured yet means no hold`() {
        assertEquals(0.0, ReadAloudPacing.holdSec(2.5, pieces(3.3, 18.9), null))
    }

    @Test
    fun `zero length pieces and a one piece chapter need no hold`() {
        assertEquals(0.0, ReadAloudPacing.holdSec(2.5, emptyList(), 0.55))
        assertEquals(0.0, ReadAloudPacing.holdSec(0.0, pieces(0.0, 0.0), 0.55))
    }

    @Test
    fun `a long sentence just past the window widens the look ahead`() {
        val ahead = pieces(2.5, 3.3, 2.2, 3.0, 18.9, 2.0)
        assertEquals(4, ReadAloudPacing.lookaheadCount(ahead, 0.1, 4, 12))
        assertEquals(4, ReadAloudPacing.lookaheadCount(ahead, null, 4, 12))
        assertEquals(5, ReadAloudPacing.lookaheadCount(ahead, 0.9, 4, 12))
    }

    @Test
    fun `the look ahead never passes its cap or the chapter`() {
        val ahead = pieces(1.0, 1.0, 1.0, 1.0, 20.0, 20.0)
        assertEquals(5, ReadAloudPacing.lookaheadCount(ahead, 0.95, 4, 12))
        assertEquals(4, ReadAloudPacing.lookaheadCount(ahead, 0.95, 4, 4))
        assertEquals(3, ReadAloudPacing.lookaheadCount(ahead.take(3), 0.95, 4, 12))
    }

    @Test
    fun `the meter follows a rate that changes and ignores cache hits`() {
        val meter = ProductionMeter()
        assertEquals(null, meter.rate)
        meter.record(chars = 40, speechMs = 2_000, workMs = 2)
        assertEquals(null, meter.rate)
        meter.record(chars = 40, speechMs = 2_000, workMs = 600)
        // send-back 1: the first sample (warm-up) counts 0.85, and is left out once a second one is measured
        assertEquals(0.3 * 0.85, assertNotNull(meter.rate), 0.001)
        meter.record(chars = 40, speechMs = 2_000, workMs = 1_800)
        assertEquals(0.9, assertNotNull(meter.rate), 0.001)
        meter.record(chars = 40, speechMs = 2_000, workMs = 1_000)
        val rate = assertNotNull(meter.rate)
        assertTrue(rate > 0.6 && rate < 0.9, "rate $rate")
        meter.record(chars = 0, speechMs = 0, workMs = 500)
        assertEquals(rate, assertNotNull(meter.rate), 0.0001)
        meter.reset()
        assertEquals(null, meter.rate)
    }

    @Test
    fun `the view takes measured speech first then characters and stops at the chapter end`() {
        val view = ReadAloudPacing.view(
            from = 1, size = 4, max = 12, msPerChar = 100.0,
            chars = { 10 * (it + 1) }, speechMs = { if (it == 2) 5_000L else null }, ready = { it == 3 },
        )
        assertEquals(listOf(PacingPiece(2.0), PacingPiece(5.0), PacingPiece(4.0, true)), view)
        assertEquals(2, ReadAloudPacing.view(0, 9, 2, 100.0, { 1 }, { null }, { false }).size)
        assertEquals(0, ReadAloudPacing.view(5, 5, 12, 100.0, { 1 }, { null }, { false }).size)
    }

    // QA-BUG-3013 and QA-BUG-3012: one measurement alone never proves a voice slower than real time.
    private val safariB2 = listOf(2499L to 3023L, 3270L to 2107L, 2226L to 1407L, 18906L to 10238L, 8869L to 4612L)
    private val safariFb1 = listOf(2499L to 3717L, 3270L to 1986L, 2226L to 1366L, 18906L to 10061L, 8869L to 4934L)
    private val safariFb2 = listOf(2499L to 3073L, 3270L to 2132L, 2226L to 1438L, 18906L to 10468L, 8869L to 4705L)
    private val safariFb3 = listOf(2499L to 3089L, 3270L to 2183L, 2226L to 1443L, 18906L to 11705L, 8869L to 4759L)
    private val safariWasm = listOf(2499L to 1769L, 3270L to 1808L, 2226L to 1234L, 18906L to 9905L, 8869L to 4591L)
    private val safariNoReading = listOf(2499L to 0L, 3270L to 3066L, 2226L to 1405L, 18906L to 10196L, 8869L to 4588L)
    private val shortFirst = listOf(600L to 710L, 3274L to 1805L, 2229L to 1182L, 18947L to 9622L, 8916L to 4453L)

    private fun assertNoGapAndBounded(r: Replay) {
        assertTrue(r.silenceSec <= 1.0, "silence after the first sound ${r.silenceSec} s")
        assertTrue(r.holdSec <= 8.0, "first sound ${r.holdSec} s after the first piece")
    }

    @Test
    fun `Safari fallback with the redo in the first piece leaves no silence`() = assertNoGapAndBounded(replay(safariB2))

    @Test
    fun `Safari fallback with no reading of the first piece leaves no silence`() = assertNoGapAndBounded(replay(safariNoReading, unreadFirst = true))

    @Test
    fun `a very short first sentence leaves no silence before the long one`() = assertNoGapAndBounded(replay(shortFirst, charList = listOf(3, 29, 24, 221, 105)))

    @Test
    fun `a voice slower than real time on every piece waits for the second piece only`() {
        val slowEvery = listOf(3000L to 3900L, 3000L to 3900L, 3000L to 3900L, 18000L to 23400L, 8000L to 10400L)
        val r = replay(slowEvery)
        assertEquals(3.9, r.holdSec, 0.05)
    }

    @Test
    fun `fast voices keep a hold of exactly 0`() {
        assertEquals(0.0, replay(braveFast).holdSec)
        assertEquals(0.0, replay(listOf(17118L to 497L, 8201L to 299L, 3116L to 232L, 3000L to 200L)).holdSec)
    }

    @Test
    fun `a cold first piece on a fast voice waits for the second piece only`() {
        val r = replay(listOf(4093L to 4500L, 2206L to 180L, 17255L to 1400L))
        assertEquals(0.18, r.holdSec, 0.05)
    }

    @Test
    fun `table of the waits decided against the wait needed`() {
        val runs = listOf(
            "Safari a wasm" to (safariA to safariChars), "Safari b" to (safariB to safariChars),
            "Safari b2 fallback" to (safariB2 to safariChars), "Safari fb1" to (safariFb1 to safariChars),
            "Safari fb2" to (safariFb2 to safariChars), "Safari fb3" to (safariFb3 to safariChars), "Safari wasm" to (safariWasm to safariChars),
            "Brave slowed 2.7" to (slowed to braveChars), "Brave fast" to (braveFast to braveChars),
        )
        val lines = runs.map { (name, run) ->
            val (seq, c) = run
            val real = replay(seq, charList = c)
            val exact = replay(seq, charList = c, exactSpeech = true)
            val decided = real.decisions.joinToString(" ") { "${it.second}" }
            "TABLE $name needed=${(real.neededSec * 1000).toLong()} decisions=[$decided] final=${(real.holdSec * 1000).toLong()} " +
                "exactSpeechFinal=${(exact.holdSec * 1000).toLong()} silence=${(real.silenceSec * 1000).toLong()}"
        }
        lines.forEach(::println)
    }

    private fun assertWaitJustEnough(name: String, r: Replay) {
        val wait = r.holdSec
        val needed = minOf(r.neededSec, ReadAloudPacing.HOLD_CAP_SEC)
        assertTrue(wait <= ReadAloudPacing.HOLD_CAP_SEC, "$name waits past the cap: $wait")
        assertTrue(wait >= needed - 0.5, "$name waits $wait s, needed $needed s: more than 0.5 s short")
        assertTrue(wait <= needed + 1.0, "$name waits $wait s, needed $needed s: more than 1 s too long")
    }

    @Test
    fun `Safari forced wasm waits no more than one second past what it needs`() = assertWaitJustEnough("a", replay(safariA, charList = safariChars))

    @Test
    fun `Safari fallback waits no more than one second past what it needs`() {
        assertWaitJustEnough("b2", replay(safariB2, charList = safariChars))
        assertWaitJustEnough("fb2", replay(safariFb2, charList = safariChars))
    }

    @Test
    fun `the slowed Brave walk waits no more than one second past what it needs`() = assertWaitJustEnough("slowed", replay(slowed, charList = braveChars))

    @Test
    fun `a start at the first sentence is held for`() {
        val held = HeldStarts()
        assertEquals(emptyList(), held.started(0, HeldStarts.NO_SENTENCE))
        assertTrue(held.wantsHold(0))
        assertEquals(false, held.wantsHold(0), "only once")
    }

    @Test
    fun `a sentence going on by itself is not held for`() {
        val held = HeldStarts()
        held.started(4, lastFinished = 3)
        assertEquals(false, held.wantsHold(4))
    }

    @Test
    fun `a sentence made before the one a start waits for is not held`() {
        val held = HeldStarts()
        held.started(5, HeldStarts.NO_SENTENCE)
        assertEquals(false, held.wantsHold(4))
        assertTrue(held.wantsHold(5))
    }

    @Test
    fun `a start does not wait for a model piece once the voice read on`() {
        val held = HeldStarts()
        held.started(0, HeldStarts.NO_SENTENCE)
        held.started(1, lastFinished = 0)
        held.started(2, lastFinished = 1)
        assertEquals(false, held.wantsHold(7))
    }

    @Test
    fun `a start whose sentence gets no audio waits on the first one that does`() {
        val held = HeldStarts()
        held.started(0, HeldStarts.NO_SENTENCE)
        assertTrue(held.wantsHold(1))
        assertEquals(false, held.wantsHold(2), "only once")
    }

    @Test
    fun `a sentence going on by itself does not drop a start still waiting for audio`() {
        val held = HeldStarts()
        held.started(0, HeldStarts.NO_SENTENCE)
        held.started(1, lastFinished = 0)
        assertTrue(held.wantsHold(1))
        held.started(2, lastFinished = 1)
        assertEquals(false, held.wantsHold(2), "the start is over once its audio came")
    }

    @Test
    fun `a second hold does not lose the first and a skip lets it go`() {
        val held = HeldStarts()
        held.started(2, HeldStarts.NO_SENTENCE)
        held.wantsHold(2)
        held.hold(2)
        assertTrue(held.isHolding)
        // a skip to 7 while 2 is held: 2 goes to the page now, 7 is the one waited for
        assertEquals(listOf(2), held.started(7, HeldStarts.NO_SENTENCE))
        assertEquals(false, held.isHolding)
        held.wantsHold(7)
        held.hold(7)
        held.hold(8)
        assertEquals(listOf(7, 8), held.release())
        assertEquals(emptyList(), held.release())
    }

    @Test
    fun `a model that loads after the start keeps the start waiting`() {
        // QA-BUG-3013 run b: the voice's own round began (clear) while the first sentence was still wanted; the model made sentence 1 first
        val held = HeldStarts()
        held.started(0, HeldStarts.NO_SENTENCE)
        held.clear(keepWanted = true)
        assertTrue(held.wantsHold(1))
    }

    @Test
    fun `a stop leaves nothing wanted or held`() {
        val held = HeldStarts()
        held.started(3, HeldStarts.NO_SENTENCE)
        held.hold(3)
        held.clear()
        assertEquals(false, held.isHolding)
        assertEquals(false, held.wantsHold(3))
    }

    @Test
    fun `a long piece is estimated from short ones with the line of overhead and slope`() {
        val meter = ProductionMeter()
        // measured on the walk text: characters and speech of the first three pieces, the fourth (222 characters) took 17255 ms
        meter.record(38, 3270, 2000)
        meter.record(45, 4093, 2500)
        meter.record(22, 2206, 1300)
        val estimate = assertNotNull(meter.estimateSpeechMs(222))
        assertTrue(estimate in 16_000..18_500, "estimate $estimate")
        // the plain mean per character overstates it by a fifth
        assertTrue(222 * assertNotNull(meter.msPerChar) > 19_500)
        assertEquals(null, ProductionMeter().estimateSpeechMs(10))
    }

    // ---- QA-BUG-3014: a long sentence made live in parts ----

    private fun text(chars: Int) = buildString { while (length < chars) append("one two three, "); setLength(chars - 1); append('.') }

    /** Each sentence as the pieces it is made in: a long one cut, speech by share of characters, work = per-piece cost + share of the rest. */
    private fun asParts(seq: List<Pair<Long, Long>>, chars: List<Int>): Pair<List<Pair<Long, Long>>, List<Int>> {
        val out = mutableListOf<Pair<Long, Long>>()
        val outChars = mutableListOf<Int>()
        for ((k, s) in seq.withIndex()) {
            val parts = TtsSentenceChunker.parts(text(chars[k]))
            val total = parts.sumOf { it.length }
            for (p in parts) {
                val share = p.length.toDouble() / total
                out += (s.first * share).toLong() to (ReadAloudPacing.PIECE_WORK_MS + (s.second - ReadAloudPacing.PIECE_WORK_MS) * share).toLong()
                outChars += p.count { !it.isWhitespace() }
            }
        }
        return out to outChars
    }

    private fun partsReplay(seq: List<Pair<Long, Long>>, chars: List<Int>): Replay {
        val (flat, flatChars) = asParts(seq, chars)
        return replay(flat, charList = flatChars)
    }

    @Test
    fun `Safari sample book in parts waits for the second reading only and leaves under a second of silence`() {
        for ((name, run) in listOf("b2" to safariB2, "fb1" to safariFb1, "fb2" to safariFb2, "fb3" to safariFb3, "wasm" to safariWasm, "a" to safariA)) {
            val r = partsReplay(run, safariChars)
            // The wait is the second piece's reading (2.1 s: it cannot be had sooner); past it the rule adds at most 1.5 s (was about 5 s).
            val settledAt = r.decisions.last().first
            println("parts replay $name hold=${r.holdSec} settledAt=$settledAt silence=${r.silenceSec}")
            assertTrue(r.holdSec * 1000 - settledAt <= 1500, "$name waits ${r.holdSec * 1000 - settledAt} ms past the reading that settles it")
            assertTrue(r.silenceSec <= 1.0, "$name silence ${r.silenceSec}")
        }
    }

    /** Playback of sentences (speech s, characters) made in parts one at a time by a voice at [rate], the maker never more than the look-ahead past the playing sentence; the longest silence after the first sound. */
    private fun bookSilence(speech: List<Double>, rate: Double, cut: Boolean): Double {
        val chars = speech.map { (it * 15).toInt().coerceAtLeast(10) }
        class Piece(val sentence: Int, val speech: Double)
        val pieces = speech.indices.flatMap { i ->
            val parts = if (cut) TtsSentenceChunker.parts(text(chars[i])) else listOf(text(chars[i]))
            val total = parts.sumOf { it.length }
            parts.map { Piece(i, speech[i] * it.length / total) }
        }
        val dt = 0.01
        val ready = DoubleArray(pieces.size) { Double.MAX_VALUE }
        var now = 0.0
        var making = 0
        var workLeft = ReadAloudPacing.PIECE_WORK_MS / 1000 + rate * pieces[0].speech
        var playingSentence = -1
        var playPiece = 0
        var playEnd = 0.0
        var worst = 0.0
        var silentSince = -1.0
        var started = false
        val hold = ReadAloudPacing.holdSec(
            pieces[0].speech, pieces.drop(1).filter { it.sentence <= pieces[0].sentence + 2 }.map { PacingPiece(it.speech) }, rate, 1.0,
            ReadAloudPacing.PIECE_WORK_MS / 1000,
        )
        val sentenceViews = speech.map { PacingPiece(it) }
        while (playPiece < pieces.size && now < 600) {
            // the maker
            if (making < pieces.size) {
                val ahead = ReadAloudPacing.lookaheadCount(sentenceViews.drop(maxOf(playingSentence, 0) + 1), rate, 2, ReadAloudPacing.MAX_LOOKAHEAD)
                if (pieces[making].sentence <= maxOf(playingSentence, 0) + ahead) {
                    workLeft -= dt
                    if (workLeft <= 0) {
                        ready[making] = now
                        making++
                        if (making < pieces.size) workLeft = ReadAloudPacing.PIECE_WORK_MS / 1000 + rate * pieces[making].speech
                    }
                }
            }
            // the player: the first sound after the first piece, then each piece when the one before it ends
            if (!started && ready[0] <= now) { started = true; playEnd = now + hold }
            if (started && now >= playEnd && ready[playPiece] <= now) {
                if (silentSince >= 0) { worst = maxOf(worst, now - silentSince); silentSince = -1.0 }
                playingSentence = pieces[playPiece].sentence
                playEnd = now + pieces[playPiece].speech
                playPiece++
            } else if (started && now >= playEnd && silentSince < 0 && playPiece > 0) silentSince = playEnd
            now += dt
        }
        return worst
    }

    @Test
    fun `the QA-BUG-3014 books play with no silence over a second when long sentences are made in parts`() {
        val first = listOf(1.4, 2.5, 2.8, 2.6, 13.3, 2.6)
        val second = listOf(2.5, 2.8, 2.6, 2.6, 2.6, 2.6, 13.3, 12.8)
        for ((name, book) in listOf("first" to first, "second" to second)) {
            val whole = bookSilence(book, 0.6, cut = false)
            val parts = bookSilence(book, 0.6, cut = true)
            println("QA-BUG-3014 $name: silence whole=$whole parts=$parts")
            assertTrue(parts <= 1.0, "$name: silence $parts s with parts (whole sentences: $whole s)")
        }
    }

    @Test
    fun `a 19 second first sentence at 0_55 sounds after its first part and not after ten seconds`() {
        val chars = 285
        val seq = listOf(19_000L to (ReadAloudPacing.PIECE_WORK_MS + 0.55 * 19_000 - 0.55 * ReadAloudPacing.PIECE_WORK_MS).toLong())
        val (flat, flatChars) = asParts(seq, listOf(chars))
        assertTrue(flat.size >= 3, "cut into ${flat.size} parts")
        val r = replay(flat, charList = flatChars)
        val firstPartWorkMs = flat[0].second
        println("19 s sentence: ${flat.size} parts, first part work $firstPartWorkMs ms, hold ${r.holdSec} s, silence ${r.silenceSec} s")
        assertTrue(r.holdSec <= 1.0, "hold ${r.holdSec}")
        assertTrue(r.silenceSec <= 1.0, "silence ${r.silenceSec}")
        assertTrue(firstPartWorkMs < 4_000, "first part took $firstPartWorkMs ms")
    }

    @Test
    fun `fast voices cut nothing and keep a hold of exactly 0`() {
        val fast = listOf(braveFast to braveChars, listOf(17118L to 497L, 8201L to 299L, 3116L to 232L, 3000L to 200L) to listOf(222, 110, 40, 40))
        for ((seq, c) in fast) {
            val meter = ProductionMeter()
            meter.record(c[0], seq[0].first, seq[0].second)
            val t = text(222)
            assertEquals(listOf(t), ReadAloudPacing.cutsFor(t, meter.fast, meter.rate, meter.settled), "cut after the first reading")
            meter.record(c[1], seq[1].first, seq[1].second)
            assertEquals(listOf(t), ReadAloudPacing.cutsFor(t, meter.fast, meter.rate, meter.settled), "cut after the second reading")
        }
        assertEquals(0.0, replay(braveFast, charList = braveChars).holdSec)
    }

    @Test
    fun `a voice seen fast is never cut`() {
        val t = text(250)
        assertEquals(listOf(t), ReadAloudPacing.cutsFor(t, fastSeen = true, rate = 0.9, settled = true))
        assertEquals(listOf(t), ReadAloudPacing.cutsFor(t, fastSeen = true, rate = null, settled = false))
    }

    @Test
    fun `a settled rate of 0_3 is never cut`() {
        val t = text(250)
        assertEquals(listOf(t), ReadAloudPacing.cutsFor(t, fastSeen = false, rate = 0.3, settled = true))
    }

    @Test
    fun `a settled rate of 0_55 is cut`() {
        val t = text(250)
        val parts = ReadAloudPacing.cutsFor(t, fastSeen = false, rate = 0.55, settled = true)
        assertTrue(parts.size >= 3, "parts ${parts.size}")
        assertEquals(t, parts.joinToString(" "))
    }

    @Test
    fun `nothing known yet is cut`() {
        val t = text(250)
        assertTrue(ReadAloudPacing.cutsFor(t, fastSeen = false, rate = null, settled = false).size >= 3)
        assertTrue(ReadAloudPacing.cutsFor(t, fastSeen = false, rate = 0.3, settled = false).size >= 3, "one unsettled reading proves nothing")
    }

    @Test
    fun `a short sentence is never cut`() {
        val t = text(140)
        assertEquals(listOf(t), ReadAloudPacing.cutsFor(t, fastSeen = false, rate = 0.9, settled = true))
    }

    // QA-BUG-3016 review: cutsFor reads the net slope, so the piece size (set-up cost per piece) never flips the decision.
    private fun measure(net: Double, speechMs: List<Long>): ProductionMeter {
        val meter = ProductionMeter()
        for (ms in speechMs) meter.record((ms / 62).toInt(), ms, (ReadAloudPacing.PIECE_WORK_MS + net * ms).toLong())
        return meter
    }

    @Test
    fun `a voice at 0_38 net is not cut whatever the size of the pieces it was measured on`() {
        val t = text(250)
        for (sizes in listOf(listOf(2_500L, 3_000L), listOf(2_500L, 18_000L), listOf(4_500L, 4_500L, 4_500L))) {
            val m = measure(0.38, sizes)
            assertEquals(listOf(t), ReadAloudPacing.cutsFor(t, m.fast, m.workSlope, m.settled), "sizes $sizes slope ${m.workSlope} gross ${m.rate}")
        }
    }

    @Test
    fun `a voice at 0_45 net stays cut as its pieces turn from whole sentences into parts`() {
        val t = text(250)
        for (sizes in listOf(listOf(2_500L, 3_000L), listOf(18_000L, 17_000L), listOf(4_500L, 4_500L, 4_500L), listOf(2_500L, 4_500L, 18_000L))) {
            val m = measure(0.45, sizes)
            assertTrue(ReadAloudPacing.cutsFor(t, m.fast, m.workSlope, m.settled).size > 1, "sizes $sizes slope ${m.workSlope}")
        }
    }

    @Test
    fun `a voice seen fast is forgotten when the backend falls back or a slow rate is settled`() {
        val fast = FastVoices()
        val m = ProductionMeter()
        m.record(40, 2_000, 10)
        fast.update("v", m)
        assertTrue("v" in fast)
        fast.fellBack("v")
        assertEquals(false, "v" in fast)
        fast.update("v", m)
        assertTrue("v" in fast)
        val slow = measure(0.6, listOf(2_500L, 3_000L))
        fast.update("v", slow)
        assertEquals(false, "v" in fast)
    }
}
