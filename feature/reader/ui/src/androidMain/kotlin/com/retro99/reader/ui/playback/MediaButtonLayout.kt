package com.retro99.reader.ui.playback

/**
 * Which buttons the media notification and the lock screen offer, decided without
 * touching Media3 or Android so it can be tested on the host.
 * [MediaPlaybackService.createMediaButtonPreferences] turns these into `CommandButton`s.
 *
 * Play and pause are not listed: Media3 adds them itself from the session's player
 * commands, which is exactly what was missing before (TTS-F31).
 */
internal enum class MediaButtonAction { SEEK_BACK_10, SEEK_FORWARD_10, PREVIOUS, NEXT }

/** Media3's button slots. `BACK` and `FORWARD` are the two beside play/pause. */
internal enum class MediaButtonSlot { BACK, FORWARD, OVERFLOW }

internal data class MediaButtonSpec(
    val action: MediaButtonAction,
    val slot: MediaButtonSlot,
    val displayName: String,
)

/**
 * Read-aloud moves by sentence, so previous and next take the slots beside play/pause,
 * where the notification and the lock screen show them; a ten second seek inside one
 * sentence is of no use there and is not offered. Recorded narration keeps the seeks it
 * has always had, with chapter navigation in the overflow.
 */
internal fun mediaButtonSpecs(
    isTts: Boolean,
    /** False while narration plays with no reader to move it (QA-BUG-0253): no chapter buttons then. */
    chapterNavigation: Boolean = true,
): List<MediaButtonSpec> {
    val target = if (isTts) "sentence" else "chapter"
    val previous = MediaButtonSpec(
        action = MediaButtonAction.PREVIOUS,
        slot = if (isTts) MediaButtonSlot.BACK else MediaButtonSlot.OVERFLOW,
        displayName = "Previous $target",
    )
    val next = MediaButtonSpec(
        action = MediaButtonAction.NEXT,
        slot = if (isTts) MediaButtonSlot.FORWARD else MediaButtonSlot.OVERFLOW,
        displayName = "Next $target",
    )
    if (isTts) return listOf(previous, next)
    val chapters = if (chapterNavigation) listOf(previous, next) else emptyList()
    return listOf(
        MediaButtonSpec(
            action = MediaButtonAction.SEEK_FORWARD_10,
            slot = MediaButtonSlot.FORWARD,
            displayName = "Seek forward 10 seconds",
        ),
        MediaButtonSpec(
            action = MediaButtonAction.SEEK_BACK_10,
            slot = MediaButtonSlot.BACK,
            displayName = "Seek back 10 seconds",
        ),
    ) + chapters
}

/** Where Next/Previous go (the notification, a headset or Bluetooth key, Android Auto), once an audiobook's track skip passed. */
internal enum class ChapterKeyRoute { TTS_SENTENCE, HEADLESS_CHAPTER, READER_CHAPTER, SEEK_10 }

/**
 * Narration with no reader to move it (QA-BUG-0253) seeks 10 seconds instead, so no Next/Previous input is
 * silently dead (round 6); read-aloud, Android Auto's own player and a reader's narration keep their own moves.
 */
internal fun chapterKeyRoute(tts: Boolean, headless: Boolean, chapterNavigation: Boolean): ChapterKeyRoute = when {
    tts -> ChapterKeyRoute.TTS_SENTENCE
    headless -> ChapterKeyRoute.HEADLESS_CHAPTER
    chapterNavigation -> ChapterKeyRoute.READER_CHAPTER
    else -> ChapterKeyRoute.SEEK_10
}

/** The chapter session commands a controller may send: none while nothing moves between chapters. */
internal fun chapterSessionCommands(chapterNavigation: Boolean): List<String> =
    if (chapterNavigation) listOf(MediaPlaybackService.COMMAND_PREVIOUS_CHAPTER, MediaPlaybackService.COMMAND_NEXT_CHAPTER) else emptyList()
