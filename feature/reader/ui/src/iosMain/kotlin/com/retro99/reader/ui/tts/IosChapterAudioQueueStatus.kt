package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.ChapterAudioQueueStatus
import org.koin.core.annotation.Single

/** iPhone's view of the chapter-audio queue for Settings: the shared one, in iPhone words (D2). */
@Single(binds = [ChapterAudioQueueStatus::class, IosChapterAudioQueueStatus::class])
class IosChapterAudioQueueStatus(
    queue: TtsChapterAudioQueue,
    pauseState: PreparationPauseState,
) : QueueChapterAudioQueueStatus(queue, pauseState) {
    override val deviceName: String? get() = preparationDeviceName()
}
