package com.retro99.reader.ui.reader

/** The six states the Listen dock tells in words (design/specs/reader-redesign.md section 3). The Play button never changes with them. */
internal enum class ListenState { IDLE, LOADING, PLAYING, PAUSED, ERROR, OFFLINE }

/** The fixed phrases of the state line, in the app's language; [LISTEN_GAP] gaps are filled by [fill]. */
internal class ListenWords(
    val listenFromHere: String,
    val naturalVoice: String,
    val phoneVoice: String,
    val readyOffline: String,
    val narration: String,
    /** "Starting $LISTEN_GAP…" */
    val starting: String,
    val playing: String,
    val playingOffline: String,
    val paused: String,
    /** "Can't start $LISTEN_GAP" */
    val cantStart: String,
)

/** The voice the dock speaks of; [name] is null for a narrated book. */
internal data class ListenVoice(val name: String?, val natural: Boolean, val readyOffline: Boolean)

/** What the dock's two text lines say: the [title] (the chapter once listening) and the one [text] line under it. */
internal data class ListenLine(val state: ListenState, val title: String, val text: String)

internal fun listenState(
    isListening: Boolean,
    isReadingOn: Boolean,
    isAwaitingAudio: Boolean,
    hasFailed: Boolean,
    isOffline: Boolean,
): ListenState = when {
    // A failure on screen stays until the next attempt; a start or playing audio hides it.
    hasFailed && !isReadingOn -> ListenState.ERROR
    !isListening -> ListenState.IDLE
    !isReadingOn -> ListenState.PAUSED
    isAwaitingAudio -> ListenState.LOADING
    isOffline -> ListenState.OFFLINE
    else -> ListenState.PLAYING
}

/** Where a template says the voice or chapter goes. */
internal const val LISTEN_GAP = "\u0001"

internal fun String.fill(value: String): String = replace(LISTEN_GAP, value)

/**
 * The dock's words for [state]. [speed] and [remaining] ("12 min left in chapter") and [position]
 * ("sentence 18 of 49") are formatted by the caller and left out when null; [reason] is the error's cause.
 */
internal fun listenStateLine(
    state: ListenState,
    words: ListenWords,
    voice: ListenVoice,
    chapter: String,
    speed: String? = null,
    remaining: String? = null,
    position: String? = null,
    reason: String? = null,
): ListenLine {
    val name = voice.name ?: words.narration
    val speedText = speed?.let { "$it\u00D7" }
    val (title, parts) = when (state) {
        ListenState.IDLE -> words.listenFromHere to if (voice.name == null) listOf(words.narration) else listOf(
            voice.name,
            if (voice.natural) words.naturalVoice else words.phoneVoice,
            words.readyOffline.takeIf { voice.readyOffline },
        )
        ListenState.LOADING -> chapter to listOf(words.starting.fill(name))
        ListenState.PLAYING -> chapter to listOf(words.playing, speedText, remaining)
        ListenState.OFFLINE -> chapter to listOf(words.playingOffline, speedText, remaining)
        ListenState.PAUSED -> chapter to listOf(words.paused, position)
        ListenState.ERROR -> words.cantStart.fill(name) to listOf(reason)
    }
    return ListenLine(state, title, parts.filter { !it.isNullOrBlank() }.joinToString(" · "))
}

/**
 * The voice the error's "Use phone voice" switches to: the phone's own, offline voice that speaks the
 * book's language (the first such voice), else the first phone voice at all; null when the phone has none.
 */
internal fun phoneVoiceFor(voices: List<com.retro99.reader.ui.tts.TtsVoice>, bookLanguage: String?): com.retro99.reader.ui.tts.TtsVoice? {
    val phone = voices.filter { !it.isNeural && !it.requiresNetwork }
    val language = bookLanguage?.substringBefore('-')?.substringBefore('_')?.lowercase()
    return phone.firstOrNull { language != null && it.locale.substringBefore('-').substringBefore('_').lowercase() == language }
        ?: phone.firstOrNull()
}

/** The progress strip's audio text: nothing when there is none, so the strip falls back to the chapter time (QA-BUG-2320). */
internal fun stripAudioStatus(label: String): String? = label.ifBlank { null }

/**
 * The strip's own audio text: the narration position, or "Sentence n of m". With no sentence position it is empty,
 * because the mini player under it already names the voice (QA-BUG-2320).
 */
internal fun listenStripLabel(isNarration: Boolean, narrationText: String, sentenceLabel: String?): String =
    when {
        isNarration -> narrationText
        sentenceLabel == null -> ""
        else -> sentenceLabel
    }
