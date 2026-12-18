package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.navigator.PlayWentBack
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What the notice's action is called (QA-BUG-0724, run 2). */
sealed interface PlayBackLabel {
    /** "Read from where you were": the same chapter, or one nothing is known about. */
    data object WhereYouWere : PlayBackLabel

    /** "Read from <title>": another chapter that has a title. */
    data class Titled(val title: String) : PlayBackLabel

    /** "Read from Chapter N": another chapter with no title. */
    data class Numbered(val number: Int) : PlayBackLabel
}

/** The notice shown when Play turned the page back: [toJump] picks the wording, [readerWas] is where the action goes. */
data class PlayBackNotice(val toJump: Boolean, val readerWas: LocatorState, val label: PlayBackLabel)

/** The notice for [went], null when Play did not turn the page back (or the reader moved it again). [readingOrder]: chapter hrefs. */
internal fun playBackNotice(went: PlayWentBack?, readingOrder: List<String>): PlayBackNotice? {
    went ?: return null
    val was = went.readerWas
    val chapter = was.href.substringBefore('#')
    val label = when {
        chapter == went.toHref.substringBefore('#') -> PlayBackLabel.WhereYouWere
        !was.title.isNullOrBlank() -> PlayBackLabel.Titled(was.title.trim())
        else -> readingOrder.indexOfFirst { it.substringBefore('#') == chapter }
            .takeIf { it >= 0 }?.let { PlayBackLabel.Numbered(it + 1) } ?: PlayBackLabel.WhereYouWere
    }
    return PlayBackNotice(went.toJump, was, label)
}

/** How the action ended: it read from the page, the go-to did not land, or the reader moved the page first. */
internal enum class ReadFromResult { Played, DidNotLand, Interrupted }

/** Whether the user is told the go-to did not land (the reader stays where it left them, nothing reads). */
internal fun playBackFailedMessage(result: ReadFromResult): Boolean = result == ReadFromResult.DidNotLand

/**
 * The page [shown] is the page [target] asked for: same chapter, and the same page number when both carry one, else a
 * progression a hair apart (a page of a long chapter is far more than 0.1% of it).
 */
internal fun pageShows(shown: LocatorState, target: LocatorState): Boolean =
    shown.href.substringBefore('#') == target.href.substringBefore('#') &&
        if (shown.position != null && target.position != null) shown.position == target.position
        else shown.progression != null && target.progression != null &&
            kotlin.math.abs(shown.progression!! - target.progression!!) < 0.001

/**
 * The action: stop the paused reading, go to [readerWas], wait for the page to show it, then play from it. Plays only
 * when [awaitPage] says it landed and the reader has not touched the page meanwhile ([awaitTouch] returns).
 */
internal suspend fun readFromWhereYouWere(
    readerWas: LocatorState,
    stop: () -> Unit,
    goTo: (LocatorState) -> Unit,
    awaitPage: suspend (LocatorState) -> Boolean,
    awaitTouch: suspend () -> Unit,
    play: () -> Unit,
): ReadFromResult {
    stop()
    goTo(readerWas)
    return coroutineScope {
        val touched = async { awaitTouch() }
        val landed = async { awaitPage(readerWas) }
        val result = select<ReadFromResult> {
            landed.onAwait { if (it) ReadFromResult.Played else ReadFromResult.DidNotLand }
            touched.onAwait { ReadFromResult.Interrupted }
        }
        touched.cancel()
        landed.cancel()
        if (result == ReadFromResult.Played) play()
        result
    }
}

/** Sentences the voice reads past the resumed one before the notice is old: the resumed one is often nearly done. */
internal const val PLAY_BACK_STALE_AFTER_SENTENCES = 5

/** The notice stays this long at least (Material's long snackbar): a fast voice reads five short sentences in less (QA-BUG-0792). */
internal val PLAY_BACK_NOTICE_MIN_TIME = 10.seconds

/**
 * When the notice goes stale by the voice itself: armed with the sentence being read at Play ([arm]); once the voice has read
 * [PLAY_BACK_STALE_AFTER_SENTENCES] other sentences it is past the resumed page, and the notice's "where you were" is old,
 * but never before [PLAY_BACK_NOTICE_MIN_TIME] has passed since it was armed.
 */
internal class PlayBackWatch<T : Any>(private val timeSource: TimeSource = TimeSource.Monotonic) {
    private var baseline: T? = null
    private val past = mutableSetOf<T>()
    private var armedAt: TimeMark = timeSource.markNow()

    /** Play went back while the voice was on [current] (null when nothing is read yet). */
    fun arm(current: T?) {
        baseline = current
        past.clear()
        armedAt = timeSource.markNow()
    }

    /** The voice is on [sentence] now; true when the notice should clear. */
    fun onSentence(sentence: T?): Boolean {
        sentence ?: return false
        val first = baseline ?: run { baseline = sentence; return false }
        if (sentence != first) past += sentence
        return past.size >= PLAY_BACK_STALE_AFTER_SENTENCES && armedAt.elapsedNow() >= PLAY_BACK_NOTICE_MIN_TIME
    }
}
