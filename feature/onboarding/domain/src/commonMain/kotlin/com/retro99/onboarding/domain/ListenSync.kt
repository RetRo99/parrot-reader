package com.retro99.onboarding.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One sentence of a clip, in seconds. Parrot syncs per sentence. */
data class SentenceSpan(val start: Double, val end: Double)

/** Reads `{"sentences":[{"start","end"}]}`; null when malformed, empty, negative, unordered or overlapping. */
fun parseTimings(json: String): List<SentenceSpan>? = try {
    val list = (Json.parseToJsonElement(json) as? JsonObject)?.get("sentences")?.jsonArray
    val spans = list?.map {
        val o = it.jsonObject
        SentenceSpan(o.getValue("start").jsonPrimitive.doubleOrNull!!, o.getValue("end").jsonPrimitive.doubleOrNull!!)
    }
    spans?.takeIf { s ->
        s.isNotEmpty() && s.all { it.start >= 0 && it.end > it.start } &&
            s.zipWithNext().all { (a, b) -> b.start >= a.end }
    }
} catch (_: Exception) {
    null
}

/** The sentence holding the playhead; in a gap the one just finished, before the first the first, after the last the last. */
fun currentSentence(spans: List<SentenceSpan>, positionSec: Double): Int =
    spans.indexOfLast { it.start <= positionSec }.coerceAtLeast(0)

sealed interface ListenStatus {
    data object Paused : ListenStatus
    /** [number] is 1-based. */
    data class Playing(val number: Int, val count: Int) : ListenStatus
    data object Finished : ListenStatus
}

fun listenStatus(isPlaying: Boolean, isEnded: Boolean, index: Int, count: Int): ListenStatus = when {
    isEnded -> ListenStatus.Finished
    isPlaying -> ListenStatus.Playing(index + 1, count)
    else -> ListenStatus.Paused
}

/** Where a tap on sentence [index] seeks to; null for an index outside the clip. */
fun seekTarget(spans: List<SentenceSpan>, index: Int): Double? = spans.getOrNull(index)?.start

private const val TIMER_CHARS_PER_SECOND = 15.0
private const val TIMER_GAP_SECONDS = 0.35

/** Dev-build fallback when a clip is missing: spans on a wall clock, from sentence length and the saved speed. */
fun timerSpans(sentences: List<String>, speed: Float): List<SentenceSpan> {
    var t = 0.0
    return sentences.mapIndexed { i, s ->
        if (i > 0) t += TIMER_GAP_SECONDS
        val start = t
        t += s.length / TIMER_CHARS_PER_SECOND / speed
        SentenceSpan(start, t)
    }
}

/** The saved speed is the player's rate (no re-synthesis). */
fun playerRate(speed: Float): Float = speed.coerceIn(OnboardingState.MIN_SPEED, OnboardingState.MAX_SPEED)

enum class MissingClipPlan { TimerHighlight, CalmMessage }

fun missingClipPlan(isDebug: Boolean): MissingClipPlan = if (isDebug) MissingClipPlan.TimerHighlight else MissingClipPlan.CalmMessage
