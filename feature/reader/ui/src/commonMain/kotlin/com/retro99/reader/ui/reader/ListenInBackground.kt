package com.retro99.reader.ui.reader

/** The reader leaves once an asked-for read aloud is going, and only where the voice goes on without the reader. */
internal fun leavesReaderAfterListenStart(
    inBackground: Boolean,
    listenStarted: Boolean,
    isReadingOn: Boolean,
    listeningEndsWithReader: Boolean,
): Boolean = inBackground && listenStarted && isReadingOn && !listeningEndsWithReader

/**
 * Home's Listen loads the reader out of sight where the voice goes on without the reader, [requested] by the icon and [opensPlayer]
 * false (an audiobook has its own player, which plays). Anywhere else the reader shows as for any open (QA-BUG-0901).
 */
fun listensWithoutReader(listenMode: Boolean, requested: Boolean, opensPlayer: Boolean): Boolean =
    listenMode && requested && !opensPlayer && !listeningEndsWithReader

/** What a reader does on its own account that only a reader the user sees may do (QA-BUG-0860, round 3). */
internal data class ReaderHostBehaviour(
    val registersBackHandler: Boolean,
    val requestsFocus: Boolean,
    val hidesSystemBars: Boolean,
    val exposedToAccessibility: Boolean,
    val countsReadingTime: Boolean,
)

/** A [hidden] reader (Home's Listen) is no reader: no Back handler, no focus, no system bars, nothing for TalkBack, no reading-time recap. */
internal fun readerHostBehaviour(hidden: Boolean): ReaderHostBehaviour = ReaderHostBehaviour(
    registersBackHandler = !hidden,
    requestsFocus = !hidden,
    hidesSystemBars = !hidden,
    exposedToAccessibility = !hidden,
    countsReadingTime = !hidden,
)

/** Why a hidden Listen cannot go on without the user: they must decide ([NeedsUser]), or the start failed ([Failed]). */
enum class ListenTrouble { NeedsUser, Failed }

/**
 * The start signal of a hidden Listen that is not "the voice is on": a question only the user can answer (a position
 * conflict, a linked copy offer, which [canStartListeningOnOpen] waits for) or a failure to open or to start the voice.
 */
internal fun listenStartTrouble(state: ReaderViewState): ListenTrouble? = when {
    state.linkedResumeOffer != null || state.positionConflict != null -> ListenTrouble.NeedsUser
    state.error != null || state.showTtsPlaybackFailed || state.ttsChapterUnavailable ||
        state.ttsVoiceMissingName != null || state.showNoAudioMessage -> ListenTrouble.Failed
    else -> null
}

/**
 * What a hidden reader reports to its host, for as long as the host shows it: a start counts as "voice on" while still pending, so a
 * failure after that signal (a rotation reloading the page under it, QA-BUG-0911) must still reach the host.
 */
internal fun hiddenListenTrouble(hidden: Boolean, state: ReaderViewState, startStalledAfterReload: Boolean = false): ListenTrouble? =
    if (!hidden) null else listenStartTrouble(state) ?: ListenTrouble.Failed.takeIf { startStalledAfterReload }

/**
 * QA-BUG-0911, round 4 item 7: a rotation re-creates the hidden reader's composition while its view model (and the saved "start was asked for")
 * lives on. A start asked for before this composition that is still not reading once [graceOver] stalled: the reload took the page it was
 * going to read. The visible reader then opens at once, as it does for a failed start, instead of waiting for the host's last resort.
 */
internal fun startStalledAfterReload(startedBeforeThisComposition: Boolean, graceOver: Boolean, isReadingOn: Boolean): Boolean =
    startedBeforeThisComposition && graceOver && !isReadingOn

/** How long after a reload the voice has to be reading before the start counts as stalled (the slowest start measured is 1.6 s). */
internal const val RELOAD_START_GRACE_MS = 3_000L

/** What the close of a reader writes (round 4, item 4). A hidden reader is no reading session: no statistics, no recap, no "book closed". */
internal data class CloseWrites(val statistics: Boolean, val recap: Boolean, val bookClosedEvent: Boolean)

internal fun closeWrites(hidden: Boolean): CloseWrites = CloseWrites(statistics = !hidden, recap = !hidden, bookClosedEvent = !hidden)

/**
 * The urgent checkpoint sync after a close: a hidden close syncs only when it saved a place, at the close or on a page before it
 * (the close drops the routine sync that place was waiting for); otherwise nothing changed to send.
 */
internal fun syncsAtClose(hidden: Boolean, positionSaved: Boolean): Boolean = !hidden || positionSaved

/**
 * Round 4, item 5: the hidden reader of a cancelled Listen is cleared before it closed itself, with the voice already
 * turning on (state Loading, engine started): the voice goes with it. A reader that closed on purpose left the voice to the mini-player.
 */
internal fun stopsVoiceWhenCleared(hidden: Boolean, closeRequested: Boolean, isListening: Boolean): Boolean =
    hidden && !closeRequested && isListening
