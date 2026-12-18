package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.LocatorState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Which sentence the page lights, as a pure function of what read aloud is doing. A double-tap lights its sentence
 * at once, while the voice loads; the playing sentence takes over when the voice speaks; a start that fails or is
 * cancelled gives the page back what the voice still holds.
 */
internal sealed interface ReadAloudHighlight {
    /** Nothing is starting: the page lights [sentence], or nothing. */
    data class Idle(val sentence: LocatorState? = null) : ReadAloudHighlight

    /** A double-tap asked to read from [target] and the voice has not spoken yet; [before] was lit when the first tap came. */
    data class Loading(val target: LocatorState, val before: LocatorState?) : ReadAloudHighlight

    data class Playing(val sentence: LocatorState) : ReadAloudHighlight

    /** The start failed and the voice stopped; the page lights [sentence], what the voice still holds (nothing, when it stopped). */
    data class Failed(val sentence: LocatorState?) : ReadAloudHighlight

    /** The start was cancelled (a pause); the page lights [sentence], what it lit before the tap. */
    data class Cancelled(val sentence: LocatorState?) : ReadAloudHighlight
}

internal fun ReadAloudHighlight.highlighted(): LocatorState? = when (this) {
    is ReadAloudHighlight.Idle -> sentence
    is ReadAloudHighlight.Loading -> target
    is ReadAloudHighlight.Playing -> sentence
    is ReadAloudHighlight.Failed -> sentence
    is ReadAloudHighlight.Cancelled -> sentence
}

/**
 * A double tap, while loading or not: the new sentence is the one lit. [lit] is what the page lit when the tap came; a
 * second tap while loading keeps what the first found, for the light that was there before any tap is the one to give back.
 */
internal fun ReadAloudHighlight.sentenceTapped(target: LocatorState, lit: LocatorState?): ReadAloudHighlight =
    ReadAloudHighlight.Loading(target, before = if (this is ReadAloudHighlight.Loading) before else lit)

private fun LocatorState.elementId(): String? = fragments?.firstOrNull()

/**
 * Whether the page should draw [sentence] the voice has started: not an old sentence that comes up while a tapped one is
 * still loading ([startPending]; the light would go to the tapped sentence, back to the old one, and to the tapped one
 * again). Once the start is over, whatever the voice reads is lit, the tapped sentence or not.
 */
internal fun ReadAloudHighlight.drawsStarted(sentence: LocatorState, startPending: Boolean): Boolean =
    this !is ReadAloudHighlight.Loading || !startPending || target.elementId() == sentence.elementId()

/**
 * The reader moved the page while a tapped sentence loads: [tappedOnPage] is whether that sentence is still on the page
 * shown. A page of another chapter, or one without the sentence, loses the early light and gives nothing back: the light
 * the tap found belongs to a page the reader left. A cancel or failure that already gave a light back ([Cancelled], [Failed])
 * loses it too when it belongs to another chapter than the page now shown: the page report may come after the cancel.
 */
internal fun ReadAloudHighlight.pageMoved(pageHref: String, tappedOnPage: Boolean): ReadAloudHighlight = when {
    this is ReadAloudHighlight.Loading &&
        (pageHref.substringBefore('#') != target.href.substringBefore('#') || !tappedOnPage) -> ReadAloudHighlight.Idle()
    this is ReadAloudHighlight.Cancelled && sentence.isOfOtherChapterThan(pageHref) -> ReadAloudHighlight.Idle()
    this is ReadAloudHighlight.Failed && sentence.isOfOtherChapterThan(pageHref) -> ReadAloudHighlight.Idle()
    else -> this
}

private fun LocatorState?.isOfOtherChapterThan(pageHref: String): Boolean =
    this != null && href.substringBefore('#') != pageHref.substringBefore('#')

/** The tapped sentence, now known as the part the voice will read: the light narrows before the audio, not after. */
internal fun ReadAloudHighlight.sentenceRefined(target: LocatorState): ReadAloudHighlight =
    if (this is ReadAloudHighlight.Loading && this.target != target && this.target.elementId() == target.elementId()) copy(target = target) else this

/** The voice started [sentence]: the tapped one plays; another one while the start is pending (the old voice, still running) leaves the loading as it was. */
internal fun ReadAloudHighlight.sentenceStarted(sentence: LocatorState, startPending: Boolean): ReadAloudHighlight =
    if (drawsStarted(sentence, startPending)) ReadAloudHighlight.Playing(sentence) else this

/** A start that is not loading has nothing to give back: a failure while playing is not about the tapped sentence. */
internal fun ReadAloudHighlight.startFailed(held: LocatorState?): ReadAloudHighlight =
    if (this is ReadAloudHighlight.Loading) ReadAloudHighlight.Failed(held) else this

internal fun ReadAloudHighlight.startCancelled(): ReadAloudHighlight =
    if (this is ReadAloudHighlight.Loading) ReadAloudHighlight.Cancelled(before) else this

/**
 * Draws the target of a double tap immediately. The callback also receives whether a failed or cancelled
 * start is restoring the held sentence, so the follower can keep its timing.
 */
internal class TappedSentenceHighlight(
    private val show: suspend (locator: LocatorState?, restoreHeld: Boolean) -> Unit,
) {
    private var state: ReadAloudHighlight = ReadAloudHighlight.Idle()
    private val lock = Mutex()

    /** [lit] is what the page lights now: what a cancelled start gives back. */
    suspend fun tapped(target: LocatorState, lit: LocatorState?) = lock.withLock {
        // A tap handled late: the voice already started this sentence. It is drawn as before, but nothing is loading.
        val alreadyPlaying = (state as? ReadAloudHighlight.Playing)?.sentence
            ?.let { it.elementId() == target.elementId() && it.href == target.href } == true
        if (alreadyPlaying) return@withLock show(target, false)
        state = state.sentenceTapped(target, lit)
        show(target, false)
    }

    /** The tapped sentence is known as the part the voice will read: drawn as that part, if still the one loading. */
    suspend fun refined(target: LocatorState) = lock.withLock {
        val next = state.sentenceRefined(target)
        if (next !== state) show(target, false)
        state = next
    }

    /** True when the page should draw [sentence] (the follower does it); false for an old sentence while a tapped one loads. */
    suspend fun started(sentence: LocatorState, startPending: Boolean): Boolean = lock.withLock {
        val draws = state.drawsStarted(sentence, startPending)
        state = state.sentenceStarted(sentence, startPending)
        draws
    }

    /**
     * The reader moved the page. [tappedOnPage] is asked only while a sentence loads, and tells whether the tapped sentence
     * is still on the page shown; if not, the early light comes off and a cancel gives nothing back. A light a cancel or
     * failure already gave back comes off too when it is of another chapter than the page shown.
     */
    suspend fun pageMoved(pageHref: String, tappedOnPage: suspend (elementId: String) -> Boolean) = lock.withLock {
        val loading = state as? ReadAloudHighlight.Loading
        val onPage = loading?.let { tappedOnPage(it.target.fragments?.firstOrNull().orEmpty()) } ?: true
        val next = state.pageMoved(pageHref, onPage)
        if (next !== state) show(null, false)
        state = next
    }

    /**
     * The start failed; [held] is what the voice still holds, if anything. [pageHref] is the page shown now: a light of
     * another chapter is not given back to it, whether or not the page report has been handled yet.
     */
    suspend fun failed(held: LocatorState?, pageHref: String? = null) = lock.withLock {
        val next = state.startFailed(held)
        if (next !== state) giveBack(next, pageHref)
    }

    suspend fun cancelled(pageHref: String? = null) = lock.withLock {
        val next = state.startCancelled()
        if (next !== state) giveBack(next, pageHref)
    }

    private suspend fun giveBack(next: ReadAloudHighlight, pageHref: String?) {
        val lit = next.highlighted()
        val elsewhere = pageHref != null && lit != null && lit.href.substringBefore('#') != pageHref.substringBefore('#')
        state = if (elsewhere) ReadAloudHighlight.Idle() else next
        show(if (elsewhere) null else lit, true)
    }
}
