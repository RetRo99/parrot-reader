package com.retro99.reader.ui.reader

import com.retro99.epub.api.NarrationClock
import com.retro99.epub.api.SmilClip
import com.retro99.preferences.api.PreferencesKey

/**
 * The narration time saved with a page, or null when narration's time belongs to another chapter.
 * A position names one chapter: a page in ch2 saved with ch3's time reopened ch2 past its end (QA-BUG-0107).
 * [audioHref] null means no chapter is known for the time, so it is kept as before.
 */
internal fun narrationSaveTime(pageHref: String?, audioHref: String?, audioMs: Long): Long? {
    if (audioMs <= 0) return null
    if (audioHref == null || pageHref == null) return audioMs
    return audioMs.takeIf { pageHref.substringBefore('#') == audioHref.substringBefore('#') }
}

/**
 * The chapter to save instead of the page's when recorded narration has moved on to another chapter file without the page:
 * with the screen off the page stops following narration, so after a picture in its own file the page left behind named
 * the picture, [narrationSaveTime] dropped the time, and reopening started the next chapter from its beginning
 * (QA-BUG-NEW-user-email-1). Narration's chapter when it has a time there and the person did not move the page away from
 * it ([movedAway]); null: save the page as it is.
 */
internal fun narrationAheadHref(pageHref: String, audioHref: String?, audioMs: Long?, movedAway: Boolean): String? =
    audioHref?.takeIf { !movedAway && (audioMs ?: 0L) > 0L && it.substringBefore('#') != pageHref.substringBefore('#') }

/**
 * A saved narration time (chapter-relative ms) read back: a value outside its chapter (QA-BUG-0107, saved before the save fix)
 * becomes 0, the chapter's start. [chapterDurationMs] null means unknown, so the value is kept; 0 is a known length
 * (a chapter with no audio), which holds no position.
 */
internal fun repairedNarrationPosition(savedMs: Long?, chapterDurationMs: Long?): Long? = when {
    savedMs == null -> null
    savedMs < 0 -> 0L
    chapterDurationMs == null -> savedMs // unknown length: only a negative value is certainly wrong
    savedMs < chapterDurationMs -> savedMs
    else -> 0L
}

/** Chapter time to file time: a chapter inside a shared audio file starts [chapterStartInFileMs] into it (QA-BUG-0127). */
internal fun chapterToFileMs(chapterMs: Long, chapterStartInFileMs: Long): Long {
    val start = chapterStartInFileMs.coerceAtLeast(0L)
    val chapter = chapterMs.coerceAtLeast(0L)
    return if (chapter > Long.MAX_VALUE - start) Long.MAX_VALUE else chapter + start
}

/** The chapter Play starts: the page's, else the saved one while no page has been reported yet (QA-BUG-0126). */
internal fun playChapterHref(pageHref: String?, savedHref: String?): String? = pageHref ?: savedHref

/**
 * True once the person moves away from the chapter they were listening in: the page before this report was the saved
 * chapter and this one is not (QA-BUG-0109). A first report in another chapter (the book opened elsewhere) keeps the
 * saved place. Stays true.
 */
internal fun savedChapterLeft(already: Boolean, savedHref: String?, previousPageHref: String?, pageHref: String): Boolean =
    already || (savedHref != null && previousPageHref != null &&
        previousPageHref.substringBefore('#') == savedHref.substringBefore('#') &&
        pageHref.substringBefore('#') != savedHref.substringBefore('#'))

/**
 * The chapter's real end in its file: the next chapter's start there, else the file's end. Null when neither is known:
 * audio after the last clip of a file's final chapter may run on, so its end is unknown, not the last clip's end.
 */
internal fun narrationChapterEndMs(lastClipEndMs: Long, nextChapterStartMs: Long?, fileDurationMs: Long?): Long? = when {
    nextChapterStartMs != null -> maxOf(nextChapterStartMs, lastClipEndMs)
    fileDurationMs != null -> maxOf(fileDurationMs, lastClipEndMs)
    else -> null
}

/** File time to start at for a stored chapter time: repaired against the chapter's [durationMs], then moved into the file. */
internal fun storedStartInFile(savedMs: Long?, durationMs: Long?, chapterStartInFileMs: Long): Long =
    chapterToFileMs(repairedNarrationPosition(savedMs, durationMs) ?: 0L, chapterStartInFileMs)

/** File time to the chapter time the app stores: a place [fileMs] in a chapter that starts [chapterStartInFileMs] into its file. */
internal fun fileToChapterMs(fileMs: Long, chapterStartInFileMs: Long): Long =
    (fileMs - chapterStartInFileMs.coerceAtLeast(0L)).coerceAtLeast(0L)

/**
 * One prepared chapter's place in its audio files, for Android Auto's player (QA-BUG-0261): the app stores chapter
 * time, the player runs on file time. [startsInFilesMs] is the chapter's first clip in each of its files, in playlist order;
 * [lengthInFirstFileMs] its length in the first one, null when unknown.
 */
internal class NarrationChapterFrame(
    private val startsInFilesMs: List<Long>,
    lengthInFirstFileMs: Long?,
    /** Where the next chapter starts in this chapter's last file, when it shares that file; null when the file's end ends it. */
    private val endInLastFileMs: Long? = null,
    /** The chapter's length in each file, in playlist order; null where unknown. A chapter in one file needs only the first. */
    val lengthsInFilesMs: List<Long?> = listOf(lengthInFirstFileMs),
) {
    /**
     * File time in playlist track [track] to start a stored chapter time at; none, or one outside the chapter's part in that
     * file, starts that part. The app stores the time in the file playing, so the track is the file the time was saved in.
     */
    fun startInFile(savedChapterMs: Long?, track: Int = 0): Long =
        storedStartInFile(savedChapterMs, lengthsInFilesMs.getOrNull(track), startsInFilesMs.getOrElse(track) { 0L })

    /** The chapter time to store for [fileMs] in playlist track [track]. */
    fun chapterMs(track: Int, fileMs: Long): Long = fileToChapterMs(fileMs, startsInFilesMs.getOrElse(track) { 0L })

    /** Whether the chapter has an end of its own inside its last file (the next chapter starts there). */
    val hasOwnEnd: Boolean get() = endInLastFileMs != null

    /** True once the player at [positionMs] in playlist track [track] has passed the chapter's own end (QA-BUG-0259). */
    fun ended(track: Int, positionMs: Long): Boolean =
        endInLastFileMs != null && track == startsInFilesMs.lastIndex && positionMs >= endInLastFileMs
}

/**
 * File time preparing a chapter puts the player at: narration's own place, else the page's sentence, else the stored chapter
 * time moved into the file, which with no stored time is the chapter's own start, not file 0.
 */
internal fun chapterPrepareSeek(playingNowMs: Long?, sentenceStartMs: Long?, savedMs: Long?, lengthMs: Long?, chapterStartInFileMs: Long): Long =
    playingNowMs ?: sentenceStartMs ?: storedStartInFile(savedMs, lengthMs, chapterStartInFileMs)

/**
 * The seek a chapter change makes when its playlist is already loaded: none for narration's own move, else [positionMs],
 * 0 included (a file's first chapter starts at 0; skipping that seek left the player in the chapter it came from).
 */
internal fun samePlaylistSeek(positionMs: Long, keepPosition: Boolean): Long? = positionMs.takeUnless { keepPosition }


/**
 * Where to start instead of [startMs] once the file's real length [fileDurationMs] is known: a start at or past the file's end
 * (a stored time past a chapter's end, in a book with one file per chapter, item b) starts the chapter at its own start.
 * Null: [startMs] is inside the file, or the length is still unknown.
 */
internal fun startPastFileEnd(startMs: Long, fileDurationMs: Long?, chapterStartInFileMs: Long): Long? =
    chapterStartInFileMs.takeIf { fileDurationMs != null && startMs >= fileDurationMs }

/**
 * Narration time for iPhone's MediaOverlayPlayer.swift, whose player runs on file time while the app stores chapter time,
 * as Android and the web do (QA-BUG-0108). A chapter starts at its first clip in the audio file playing now.
 */
object NarrationChapterTime {
    /** The chapter time to report and store for the player's [fileMs]. */
    fun toChapterMs(fileMs: Long, chapterStartInFileMs: Long): Long = fileToChapterMs(fileMs, chapterStartInFileMs)

    /**
     * The file time to seek to for a chapter time: the seek bar, and every stored narration time, which is chapter time on every
     * platform. iPhone never shipped storing file time, so none is migrated (QA-BUG-0108 round 2).
     */
    fun toFileMs(chapterMs: Long, chapterStartInFileMs: Long): Long = chapterToFileMs(chapterMs, chapterStartInFileMs)
}

/**
 * Which of a chapter's audio files (playlist track) a stored narration time belongs to (QA-BUG-0257). The app stores the time
 * in the file playing and not the file, so the file comes from what else is known: the one this device saved it in
 * ([savedFile], see [NarrationFilePlace]), else the sentence at the saved text [progression], by the same estimate the
 * in-app player uses (`NarrationClock.clipIndexForProgression`) and over the same clip list; else the first file.
 * The estimate can land in the neighbouring file near a boundary, so it is checked against the time: a file that holds only
 * [fileSpansMs] (the chapter's length in each file, null where unknown) cannot hold a [savedMs] at or past its end, and the
 * nearest file that can is taken instead.
 *
 * @param files the chapter's audio files in playlist order
 * @param clipFiles the audio file of each of the chapter's clips, in reading order
 * @param clipSentences each clip's sentence key, same order; a sentence across two files has two clips (QA-BUG-0481)
 */
internal fun narrationTrackFor(
    files: List<String>,
    clipFiles: List<String>,
    savedFile: String?,
    progression: Double?,
    savedMs: Long? = null,
    fileSpansMs: List<Long?> = emptyList(),
    clipSentences: List<String?>? = null,
): Int {
    savedFile?.let { file -> files.indexOf(file).takeIf { it >= 0 }?.let { return it } }
    val clip = (clipSentences?.takeIf { it.size == clipFiles.size }?.let { NarrationClock.clipIndexForProgression(progression, it) }
        ?: NarrationClock.clipIndexForProgression(progression, clipFiles.size)) ?: return 0
    val estimate = files.indexOf(clipFiles[clip]).coerceAtLeast(0)
    if (savedMs == null) return estimate
    fun holds(track: Int) = fileSpansMs.getOrNull(track).let { span -> span == null || savedMs < span }
    if (holds(estimate)) return estimate
    // After the estimate first: a time past the estimated file's end is more likely a later file than an earlier one.
    return (1 until files.size).firstNotNullOfOrNull { gap ->
        listOf(estimate + gap, estimate - gap).firstOrNull { it in files.indices && holds(it) }
    } ?: estimate
}

/**
 * The chapter's place in its audio files from its SMIL clips (and those of the next chapter, which ends this one where they
 * start in a file the two share, QA-BUG-0259). [files] are the chapter's audio files in playlist order.
 */
internal fun narrationChapterFrame(files: List<String>, clips: List<SmilClip>, nextChapterClips: List<SmilClip>): NarrationChapterFrame {
    val byFile = clips.groupBy { it.audioSrc }
    fun ms(seconds: Double) = (seconds * 1000.0).toLong()
    val starts = files.map { file -> byFile.getValue(file).minOf { ms(it.clipBegin) } }
    fun nextStartIn(file: String) = nextChapterClips.filter { it.audioSrc == file }.minOfOrNull { ms(it.clipBegin) }
    val lengths = files.mapIndexed { index, file ->
        narrationChapterEndMs(byFile.getValue(file).maxOf { ms(it.clipEnd) }, nextStartIn(file), null)?.minus(starts[index])
    }
    return NarrationChapterFrame(starts, lengths.first(), nextStartIn(files.last()), lengths)
}

/**
 * The audio file a position was saved in, kept on this device beside the position (the position has no field for it): the
 * chapter, the chapter time and the file's href. It counts only for a position with that chapter and that time.
 */
internal object NarrationFilePlace {
    fun key(profileId: String, serverId: String, bookUuid: String) =
        PreferencesKey.UserScoped(profileId, PreferencesKey.NarrationAudioFile(serverId, bookUuid).name)

    fun fileForLocalSave(
        stored: String?,
        chapterHref: String?,
        audioMs: Long?,
        observedAt: String?,
        sourceDeviceId: String?,
        localDeviceId: String,
    ): String? {
        if (observedAt == null || sourceDeviceId != localDeviceId) return null
        return fileFor(stored, chapterHref, audioMs, observedAt)
    }

    fun encode(chapterHref: String, audioMs: Long, audioFile: String, observedAt: String? = null): String =
        listOfNotNull(chapterHref, audioMs.toString(), audioFile, observedAt).joinToString("\n")

    /** Match the exact stored place. Android Auto's older records have no observation identity. */
    fun fileFor(stored: String?, chapterHref: String?, audioMs: Long?, observedAt: String? = null): String? {
        val parts = stored?.split('\n') ?: return null
        if (chapterHref == null || audioMs == null || parts.size !in 3..4) return null
        return parts[2].takeIf {
            it.isNotBlank() && parts[0] == chapterHref && parts[1] == audioMs.toString() && parts.getOrNull(3) == observedAt
        }
    }
}
