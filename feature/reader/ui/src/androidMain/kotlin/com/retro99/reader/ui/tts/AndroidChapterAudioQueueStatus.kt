package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.ChapterAudioQueueStatus
import org.koin.core.annotation.Single

/** Android's view of the chapter-audio queue for Settings and the notification: the shared one. */
@Single(binds = [ChapterAudioQueueStatus::class, AndroidChapterAudioQueueStatus::class])
class AndroidChapterAudioQueueStatus(
    queue: TtsChapterAudioQueue,
    pauseState: PreparationPauseState,
) : QueueChapterAudioQueueStatus(queue, pauseState)
