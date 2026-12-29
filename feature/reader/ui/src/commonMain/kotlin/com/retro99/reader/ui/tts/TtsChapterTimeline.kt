package com.retro99.reader.ui.tts

data class TtsChapterPosition(
    val sentenceIndex: Int,
    val sentenceProgress: Double,
)

class TtsChapterTimeline private constructor(
    /** One start per sentence plus the end of the last sentence. */
    private val sentenceStartsMs: LongArray,
) {
    private val sentenceCount = sentenceStartsMs.lastIndex

    val durationMs: Long = sentenceStartsMs.last()

    val isEmpty: Boolean
        get() = sentenceCount == 0

    fun withSentenceDuration(sentenceIndex: Int, durationMs: Long): TtsChapterTimeline {
        if (sentenceIndex !in 0 until sentenceCount || durationMs <= 0L) return this
        val difference = durationMs - sentenceDurationMs(sentenceIndex)
        if (difference == 0L) return this

        val starts = sentenceStartsMs.copyOf()
        for (index in sentenceIndex + 1 until starts.size) starts[index] += difference
        return TtsChapterTimeline(starts)
    }

    private fun sentenceDurationMs(index: Int): Long = sentenceStartsMs[index + 1] - sentenceStartsMs[index]

    fun chapterPositionMs(
        sentenceIndex: Int,
        sentencePositionMs: Long,
        sentenceDurationMs: Long,
        /** Raw speech of the earlier parts of a sentence made in parts: the item played is a later part, [sentencePositionMs] is inside it. */
        partStartMs: Long? = null,
        /** The player's speed: raw speech to heard time, used only with a part offset. */
        speed: Float = 1f,
        /** The sentence the player's current item belongs to (-1: none). Another one is not [sentenceIndex]'s clip yet (QA-BUG-3030). */
        itemSentenceIndex: Int = sentenceIndex,
    ): Long {
        if (isEmpty) return 0L

        val safeIndex = sentenceIndex.coerceIn(0, sentenceCount - 1)
        val sentenceStartMs = sentenceStartsMs[safeIndex]
        // Only an item that names ANOTHER sentence: an id with no index (translated listening, "tN") is this sentence's own.
        if (itemSentenceIndex >= 0 && itemSentenceIndex != sentenceIndex) return sentenceStartMs
        val estimatedDurationMs = sentenceDurationMs(safeIndex)
        if (partStartMs != null) {
            return sentenceStartMs + ((partStartMs + sentencePositionMs) / speed.coerceAtLeast(0.1f)).toLong().coerceIn(0L, estimatedDurationMs)
        }
        val sentenceProgress = if (sentenceDurationMs > 0L) {
            sentencePositionMs.toDouble() / sentenceDurationMs
        } else {
            0.0
        }
        return sentenceStartMs + (estimatedDurationMs * sentenceProgress)
            .toLong()
            .coerceIn(0L, estimatedDurationMs)
    }

    fun locate(chapterPositionMs: Long): TtsChapterPosition {
        if (isEmpty) {
            return TtsChapterPosition(sentenceIndex = 0, sentenceProgress = 0.0)
        }

        val safePositionMs = chapterPositionMs.coerceIn(0L, durationMs)
        for (index in 0 until sentenceCount) {
            if (safePositionMs < sentenceStartsMs[index + 1]) {
                return TtsChapterPosition(
                    sentenceIndex = index,
                    sentenceProgress = (safePositionMs - sentenceStartsMs[index]).toDouble() /
                            sentenceDurationMs(index),
                )
            }
        }

        return TtsChapterPosition(
            sentenceIndex = sentenceCount - 1,
            sentenceProgress = 1.0,
        )
    }

    companion object {
        val EMPTY = TtsChapterTimeline(longArrayOf(0L))

        internal fun fromDurations(durationsMs: List<Long>) =
            fromEntries(durationsMs) { durationMs -> durationMs.coerceAtLeast(0L) }

        fun estimate(
            sentences: List<TtsSentence>,
            speechRate: Float,
        ): TtsChapterTimeline {
            val safeSpeechRate = TtsSpeechRate.coerce(speechRate)
            return fromEntries(sentences) { sentence ->
                val characterCount = sentence.text.count { character ->
                    !character.isWhitespace()
                }.coerceAtLeast(1)
                (characterCount * CHARACTER_DURATION_MS_AT_NORMAL_RATE / safeSpeechRate)
                    .toLong()
                    .coerceAtLeast(MIN_SENTENCE_DURATION_MS)
            }
        }

        private inline fun <T> fromEntries(entries: List<T>, durationOf: (T) -> Long): TtsChapterTimeline {
            val starts = LongArray(entries.size + 1)
            var index = 0
            for (entry in entries) {
                starts[index + 1] = starts[index] + durationOf(entry)
                index++
            }
            return TtsChapterTimeline(starts)
        }

        private const val CHARACTER_DURATION_MS_AT_NORMAL_RATE = 65L
        private const val MIN_SENTENCE_DURATION_MS = 750L
    }
}

/** The sentence a player item belongs to, from its media id ("tts:book:index"); -1 for none or a foreign id. */
internal fun ttsItemSentenceIndex(mediaId: String?): Int = mediaId?.takeIf { it.startsWith("tts:") }?.substringAfterLast(':')?.toIntOrNull() ?: -1
