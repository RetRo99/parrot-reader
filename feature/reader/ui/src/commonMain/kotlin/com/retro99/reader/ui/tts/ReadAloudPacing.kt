package com.retro99.reader.ui.tts

import kotlin.math.max
import kotlin.math.min

/** One piece (sentence) ahead of the one being started: its speech length and whether its audio is already made. */
internal data class PacingPiece(val speechSec: Double, val ready: Boolean = false)

/**
 * QA-BUG-3003: when a slow voice may start speaking and how far it must look ahead. Pieces are made one at a time, so
 * piece k is ready `rate x speech(1..k)` after piece 0 and is needed `speech(0..k-1)` after the start; no platform types.
 */
internal object ReadAloudPacing {
    /** Work every piece costs apart from its length (per-piece set-up): the value range (100 to 125 ms) in which every replayed wait stays within -0.5 s and +1 s of what was needed; 400 ms, read off one pair of pieces, left silence (QA-BUG-3011). */
    const val PIECE_WORK_MS = 115.0

    /** The longest the engine holds the first sound for a slow voice. */
    const val HOLD_CAP_SEC = 8.0

    /** A shortfall under this is cheaper to hear than to wait for. */
    private const val MIN_HOLD_SEC = 1.0

    /** At real time or slower, waiting cannot save the read: the engine keeps its stall handling. */
    private const val HOPELESS_RATE = 1.0

    /** A settled rate under this is a voice that needs no parts (Brave wasm 0.23 to 0.34); Safari wasm (0.51 to 0.64) does. */
    const val CUT_RATE = 0.4

    /** The parts to make [text] in: one when the voice is known fast, else cut (a slow voice, or nothing known yet). [rate] is the net slope ([ProductionMeter.workSlope]): the per-piece set-up cost is not in it, so the size of the pieces measured never flips the decision. */
    fun cutsFor(text: String, fastSeen: Boolean, rate: Double?, settled: Boolean): List<String> =
        if (fastSeen || (settled && rate != null && rate < CUT_RATE)) listOf(text) else TtsSentenceChunker.parts(text)

    /** How far past the sentence being started the look-ahead may reach. */
    const val MAX_LOOKAHEAD = 12

    /** Speech per character when nothing has been measured yet (the chapter timeline's own figure, at normal speed). */
    const val DEFAULT_MS_PER_CHAR = 65.0

    /**
     * The pieces from [from] on, at most [max]: their speech length is the one measured ([speechMs]), else [chars] x [msPerChar].
     * [ready] is true for audio already made or prepared.
     */
    fun view(
        from: Int, size: Int, max: Int, msPerChar: Double,
        chars: (Int) -> Int, speechMs: (Int) -> Long?, ready: (Int) -> Boolean,
        estimateMs: ((Int) -> Long?)? = null,
    ): List<PacingPiece> = (maxOf(from, 0) until minOf(from + max, size)).map { i ->
        val n = chars(i).coerceAtLeast(1)
        PacingPiece((speechMs(i) ?: estimateMs?.invoke(n) ?: (n * msPerChar).toLong()) / 1000.0, ready(i))
    }

    /**
     * Seconds to wait, once the first piece (of [firstSpeechSec]) is ready, so that [ahead] never leaves silence. The speech lengths
     * are playback lengths; [rate] is work per second of raw speech, which plays [speed] times as fast, so a piece costs
     * `rate x speechSec x speed` to make (QA-BUG-3003, send-back 1).
     */
    fun holdSec(firstSpeechSec: Double, ahead: List<PacingPiece>, rate: Double?, speed: Double = 1.0, pieceCostSec: Double = 0.0): Double {
        if (rate == null || rate <= 0.0 || rate >= HOPELESS_RATE) return 0.0
        var work = 0.0
        var banked = firstSpeechSec
        var shortfall = 0.0
        for (piece in ahead) {
            if (!piece.ready) work += pieceCostSec + rate * piece.speechSec * speed
            shortfall = max(shortfall, work - banked)
            banked += piece.speechSec
        }
        return if (shortfall < MIN_HOLD_SEC) 0.0 else min(shortfall, HOLD_CAP_SEC)
    }

    /** How many of [ahead] to make in advance: [base], widened while the next piece is longer to make than the window plays. */
    fun lookaheadCount(ahead: List<PacingPiece>, rate: Double?, base: Int, max: Int, speed: Double = 1.0): Int {
        var count = min(base, ahead.size)
        if (rate == null || rate <= 0.0 || rate >= HOPELESS_RATE) return count
        var windowSpeech = ahead.take(count).sumOf { it.speechSec }
        while (count < max && count < ahead.size) {
            val next = ahead[count]
            if (next.ready || rate * next.speechSec * speed <= windowSpeech) break
            windowSpeech += next.speechSec
            count++
        }
        return count
    }
}

/** Voices seen fast this session (the meter starts afresh at every Play): they are not cut again, until one falls back or measures slow. */
internal class FastVoices {
    private val ids = mutableSetOf<String?>()

    operator fun contains(id: String?): Boolean = id in ids

    /** Remembered once a piece came in fast; forgotten when a settled slope of [ReadAloudPacing.CUT_RATE] or more is measured. */
    fun update(id: String?, meter: ProductionMeter) {
        if (meter.fast) ids += id
        else if (meter.settled && (meter.workSlope ?: 0.0) >= ReadAloudPacing.CUT_RATE) ids -= id
    }

    /** The backend fell back (WebGPU to wasm) or the voice stalled: what was seen of it no longer holds. */
    fun fellBack(id: String?) { ids -= id }
}

/**
 * Production work time per second of speech, and speech per character, measured on live pieces.
 *
 * The first piece is the slowest per second of speech (model warm-up, per-piece set-up): measured first against the pieces after
 * it, 0.40 then 0.24 (Brave, fast), 0.67 then 0.55 (Safari a), 0.78 then 0.60 (Safari b), 0.66 then 0.62 (slowed). Alone it counts
 * [FIRST_WEIGHT]; once a second piece is measured it is left out.
 */
internal class ProductionMeter {
    private var first: Double? = null
    private var later: Double? = null
    private var firstNet: Double? = null
    private var laterNet: Double? = null

    /** Work per second of speech once every piece's own set-up cost is taken off: the rate a long piece runs at (QA-BUG-3011). */
    val workSlope: Double? get() = laterNet ?: firstNet?.let { it * FIRST_WEIGHT }

    val rate: Double? get() = later ?: first?.let { it * FIRST_WEIGHT }

    /** How many pieces counted for [rate] so far. */
    var samples = 0
        private set

    /** Every piece measured, fast ones too: the hold is decided again when it grows. */
    var made = 0
        private set
    private var fastSeen = false

    /** A piece came in under 5 % of its length: a fast voice (or the cache). */
    val fast: Boolean get() = fastSeen

    /**
     * QA-BUG-3013 and QA-BUG-3012: whether the readings so far decide if waiting can help. One reading alone never proves a voice
     * slower than real time (the first carries warm-up, or the redo of a failed WebGPU run): it settles only under 1.0, with a second
     * reading, or once a piece came in under 5 % of its length (a fast voice or the cache).
     */
    val settled: Boolean get() = fastSeen || later != null || (first?.let { it * FIRST_WEIGHT < 1.0 } == true)
    var msPerChar: Double? = null
        private set

    // Speech = a start cost + a slope x characters. Short pieces say little of the slope (22 to 45 characters took 3270 to 4093 ms and the
    // 222 character one 17255 ms), so the start cost is taken as measured (556 ms, Brave; Safari 25 to 221 characters fits it too) and the slope
    // is the rest of the pieces measured, spread over their characters; a line fitted to near points read at 222 characters ran 17 to 25 % long.
    private var n = 0
    private var sumC = 0.0
    private var sumS = 0.0

    /** Speech length of a piece of [chars] characters; null until one is measured. */
    fun estimateSpeechMs(chars: Int): Long? {
        val mean = msPerChar ?: return null
        val slope = (sumS - n * START_SPEECH_MS) / sumC
        return if (slope <= 0.0) (chars * mean).toLong() else (START_SPEECH_MS + slope * chars).toLong()
    }

    fun record(chars: Int, speechMs: Long, workMs: Long) {
        if (speechMs <= 0L) return
        made++
        if (chars > 0) {
            msPerChar = blend(msPerChar, speechMs.toDouble() / chars)
            n++
            sumC += chars
            sumS += speechMs
        }
        // A piece made in under 5 % of its length came from the disk cache or a very fast voice: it says nothing about a slow one.
        if (workMs < speechMs * MIN_SAMPLE) {
            fastSeen = true
            return
        }
        val sample = workMs.toDouble() / speechMs
        val net = (workMs - ReadAloudPacing.PIECE_WORK_MS).coerceAtLeast(0.0) / speechMs
        samples++
        if (first == null) {
            first = sample
            firstNet = net
        } else {
            later = blend(later, sample)
            laterNet = blend(laterNet, net)
        }
    }

    fun reset() {
        first = null
        later = null
        firstNet = null
        laterNet = null
        samples = 0
        made = 0
        fastSeen = false
        n = 0
        sumC = 0.0
        sumS = 0.0
        msPerChar = null
    }

    private fun blend(old: Double?, sample: Double) = if (old == null) sample else (old + sample) / 2

    private companion object {
        const val MIN_SAMPLE = 0.05
        const val START_SPEECH_MS = 556.0

        /** 0.85: the slowed voice (first 0.66, needing a wait of at least 2.8 s) still waits, the fast one (first 0.40, 9.5 s of work for 9.6 s banked) keeps 1.5 s of margin. */
        const val FIRST_WEIGHT = 0.85
    }
}

/**
 * The first sound's wait for a slow voice, decided now and again each time a piece is finished (the estimate gets better with
 * every piece, so the wait may shrink or grow); the wait is never longer than [ReadAloudPacing.HOLD_CAP_SEC] in all.
 */
internal class FirstSoundHold {
    private var startedAtMs = 0L
    private var begun = false

    /** The time (on the caller's clock) the first sound may start. */
    var deadlineMs = 0L
        private set

    /** [rate]: the work per second of speech apart from the per-piece cost ([ProductionMeter.workSlope]). [settled] false: the readings cannot tell yet, so the first sound waits (inside the cap) for the next piece's reading when a piece is still to be made. */
    fun decide(nowMs: Long, firstSpeechSec: Double, ahead: List<PacingPiece>, rate: Double?, speed: Double = 1.0, settled: Boolean = true): Long {
        if (!begun) {
            begun = true
            startedAtMs = nowMs
        }
        val capMs = (ReadAloudPacing.HOLD_CAP_SEC * 1000).toLong()
        val holdMs = if (!settled && ahead.any { !it.ready }) capMs else (ReadAloudPacing.holdSec(firstSpeechSec, ahead, rate, speed, ReadAloudPacing.PIECE_WORK_MS / 1000.0) * 1000).toLong()
        deadlineMs = minOf(nowMs + holdMs, startedAtMs + capMs)
        return deadlineMs
    }
}

/**
 * The web's bookkeeping of a held first sound (QA-BUG-3003): which sentence a start waits for, and which sentences' audio is held back.
 * Held audio is never dropped, only let go early: the page's audio element must get every piece it asked for, or it waits for it
 * until its own time-out. Anything that ends a hold (the time, Pause, a skip) lets all of it go at once.
 */
internal class HeldStarts {
    private var wanted = NO_SENTENCE

    /** The sentence a start waits for: it may be made later than it, when the model loaded after the start. */
    val wantedSentence: Int get() = wanted
    private val held = linkedSetOf<Int>()

    val isHolding: Boolean get() = held.isNotEmpty()

    /** A "sentence" event: a sentence that follows the one that just finished goes on by itself; any other start may be held. Returns what to let go. */
    fun started(at: Int, lastFinished: Int): List<Int> {
        // A sentence that goes on by itself (one past the wanted) does not end a start still waiting for its first audio (QA-BUG-3013, run b);
        // a later one does: the voice was heard reading, a late model must not hold its takeover.
        if (lastFinished != at - 1) wanted = at else if (at != wanted + 1) wanted = NO_SENTENCE
        return release()
    }

    /**
     * True once, for the first sentence made at or after the one a start waits for (the model may load after the start and make a
     * later one first, or fail the wanted one): the caller then holds it back and calls [hold].
     */
    fun wantsHold(made: Int): Boolean {
        if (wanted == NO_SENTENCE || made < wanted) return false
        wanted = NO_SENTENCE
        return true
    }

    fun hold(sentence: Int) {
        held += sentence
    }

    /** Everything held, to be handed to the page now (the time is up, Pause, a skip). */
    fun release(): List<Int> = held.toList().also { held.clear() }

    /** A Stop or a new round: nothing is wanted and nothing is held (the page forgets its pieces itself); [keepWanted]: the voice's model loaded after the start, which still waits for its first audio. */
    fun clear(keepWanted: Boolean = false) {
        if (!keepWanted) wanted = NO_SENTENCE
        held.clear()
    }

    companion object {
        /** No sentence has just finished (-1 would match a start at sentence 0). */
        const val NO_SENTENCE = Int.MIN_VALUE
    }
}
