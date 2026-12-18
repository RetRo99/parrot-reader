package com.retro99.reader.ui.tts

/**
 * "Start from here": which sentence the preparation job works on, and in which order.
 *
 * The job prepares from the sentence being read to the end of the chapter, then wraps round
 * and fills in the beginning. The manifest's sentence order stays canonical — first sentence
 * to last — because the store compares the ordered key list and a rotated one would throw
 * away the partial manifest and the audio under it (the investigation's section 5). So only
 * the order of *work* changes, and nothing new is written to disk.
 *
 * Everything here is a function of the total and the start alone. That is what lets a job
 * resume after a cancel or an app kill: the same order is recomputed from the two numbers
 * the queue row already carries, and the sentences the manifest already has are skipped.
 */

/**
 * Which sentence a press of Prepare starts from.
 *
 * Read-aloud's own index is the truth when read-aloud is reading **this** chapter: it is
 * the sentence the user is hearing. The engine's index belongs to the chapter the engine
 * loaded, so for any other chapter it means nothing and the sentence on screen is used
 * instead. With neither — the sheet opened on a chapter nobody has read — the chapter is
 * prepared from the beginning, which is the whole chapter either way.
 */
internal fun preparationStartIndex(
    chapterHref: String,
    engineChapterHref: String?,
    engineSentenceIndex: Int?,
    visibleSentenceIndex: Int?,
): Int {
    val fromEngine = engineSentenceIndex.takeIf { engineChapterHref == chapterHref }
    return (fromEngine ?: visibleSentenceIndex ?: 0).coerceAtLeast(0)
}

/** The start, clamped into the chapter. A chapter with no sentences has no start. */
internal fun preparationStartSentence(total: Int, startSentenceIndex: Int): Int =
    if (total <= 0) 0 else startSentenceIndex.coerceIn(0, total - 1)

/**
 * Every sentence index exactly once: the start to the last, then the first to just before
 * the start. A start of 0 returns `0 until total`, which is exactly the order the job used
 * before this existed.
 */
internal fun preparationWorkOrder(total: Int, startSentenceIndex: Int): List<Int> {
    if (total <= 0) return emptyList()
    val start = preparationStartSentence(total, startSentenceIndex)
    return (start until total) + (0 until start)
}

/**
 * How far the forward pass has reached as a sentence number, after [step] sentences of
 * [preparationWorkOrder] have been walked. This is the design's "Ready to sentence <n> of
 * <total>": it climbs from the start towards the end and then stands still at [total],
 * because once the wrap begins the end is already reached and the second bar note takes
 * over with the plain count.
 */
internal fun preparationForwardFrontier(total: Int, startSentenceIndex: Int, step: Int): Int {
    if (total <= 0) return 0
    val start = preparationStartSentence(total, startSentenceIndex)
    return (start + step.coerceAtLeast(0)).coerceAtMost(total)
}

/**
 * Whether the job has finished the run to the end of the chapter and is filling in the
 * beginning. A chapter prepared from the front never wraps: there is nothing to come back to.
 */
internal fun preparationHasWrapped(total: Int, startSentenceIndex: Int, step: Int): Boolean {
    if (total <= 0) return false
    val start = preparationStartSentence(total, startSentenceIndex)
    if (start == 0) return false
    return step >= total - start
}

/**
 * RA-36: the sentence number up to which everything from the start is ready, so playing from
 * the start reaches it without a pause. From the first sentence this is the number made.
 */
internal fun preparationReadyTo(total: Int, startSentenceIndex: Int, isReady: (Int) -> Boolean): Int {
    if (total <= 0) return 0
    var index = preparationStartSentence(total, startSentenceIndex)
    while (index < total && isReady(index)) index++
    return index
}
