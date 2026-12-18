package com.retro99.settings.ui

import com.retro99.reader.domain.tts.ChapterAudioQueueCounts
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import resources.translations.reader_tts_queue_empty_title
import resources.translations.settings_chapter_audio_queue_counts
import resources.translations.settings_chapter_audio_queue_counts_paused

/**
 * What the Read aloud tab's "Chapter audio queue" row says under its title, decided outside
 * the composable so each case can be asserted: this project has no Compose render-test
 * harness.
 */
internal data class ChapterAudioQueueRowContent(
    val sub: StringResource,
    val subArgs: List<Any> = emptyList(),
    /** Whether the queue holds anything, which is what the counted line is for. */
    val hasWork: Boolean,
)

/**
 * The design's "<n> preparing · <m> waiting", and the sheet's own "Nothing in the queue" for
 * the case the design gives no words for. Counting to zero would be a sentence no one wants
 * to read, and the row still has to be there: the sheet has an empty state of its own, so it
 * is meant to be reachable when it is empty.
 */
internal fun chapterAudioQueueRowContent(counts: ChapterAudioQueueCounts): ChapterAudioQueueRowContent =
    if (counts.isEmpty) {
        ChapterAudioQueueRowContent(sub = StringRes.reader_tts_queue_empty_title, hasWork = false)
    } else if (counts.paused > 0) {
        // D2: iOS paused the running chapter, so it is counted as paused, not preparing.
        ChapterAudioQueueRowContent(
            sub = StringRes.settings_chapter_audio_queue_counts_paused,
            subArgs = listOf(counts.paused, counts.waiting),
            hasWork = true,
        )
    } else {
        ChapterAudioQueueRowContent(
            sub = StringRes.settings_chapter_audio_queue_counts,
            subArgs = listOf(counts.preparing, counts.waiting),
            hasWork = true,
        )
    }
