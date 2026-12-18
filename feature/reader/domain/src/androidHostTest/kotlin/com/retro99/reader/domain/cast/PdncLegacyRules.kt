package com.retro99.reader.domain.cast

/**
 * The rules develop had before feat-cast-attr (94f75c4d5, copied unchanged): the name nearest a speech verb. Kept in the tests only,
 * so the baseline can be measured again with today's scoring (`PDNC_RULES=legacy`).
 */
class PdncLegacyRules : Attributor {
    override suspend fun attribute(chapter: CastChapter): Map<Int, Long> {
        val text = chapter.text
        val out = HashMap<Int, Long>()
        for ((i, q) in chapter.quotes.withIndex()) {
            val prevEnd = if (i > 0) chapter.quotes[i - 1].end else 0
            val nextStart = chapter.quotes.getOrNull(i + 1)?.start ?: text.length
            val paraStart = text.lastIndexOf("\n\n", q.start).let { if (it < 0) 0 else it + 2 }
            val paraEnd = text.indexOf("\n\n", q.end).let { if (it < 0) text.length else it }
            val afterEnd = minOf(nextStart, paraEnd, q.end + 160)
            val beforeStart = maxOf(prevEnd, paraStart, q.start - 160)
            val id = tagged(chapter, q.end, afterEnd, after = true) ?: tagged(chapter, beforeStart, q.start, after = false)
            if (id != null) out[i] = id
        }
        return out
    }

    private fun tagged(chapter: CastChapter, from: Int, to: Int, after: Boolean): Long? {
        if (to <= from) return null
        val verb = SPEECH_VERBS.find(chapter.text.substring(from, to)) ?: return null
        val vStart = from + verb.range.first
        if (after && verb.range.first > 110) return null
        val near = chapter.mentions.filter { it.start >= from && it.end <= to }
        if (near.isEmpty()) return null
        return if (after) near.minByOrNull { kotlin.math.abs(it.start - vStart) }?.takeIf { kotlin.math.abs(it.start - vStart) < 70 }?.characterId
        else near.last().characterId
    }
}
