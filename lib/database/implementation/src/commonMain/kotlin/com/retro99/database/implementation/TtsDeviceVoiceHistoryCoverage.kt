package com.retro99.database.implementation

internal fun mergeTtsHeardSentenceIndices(
    previous: List<Int>,
    previousFingerprint: String,
    fingerprint: String,
    sentenceIndex: Int,
    sentenceCount: Int,
): List<Int> {
    if (sentenceCount <= 0 || sentenceIndex !in 0 until sentenceCount) return emptyList()
    val coverage = if (previousFingerprint == fingerprint) previous else emptyList()
    return (coverage.asSequence() + sequenceOf(sentenceIndex))
        .filter { index -> index in 0 until sentenceCount }
        .distinct()
        .sorted()
        .toList()
}

internal fun List<Int>.isTtsChapterFullyHeard(sentenceCount: Int): Boolean =
    sentenceCount > 0 && size == sentenceCount && indices.all { index -> this[index] == index }
