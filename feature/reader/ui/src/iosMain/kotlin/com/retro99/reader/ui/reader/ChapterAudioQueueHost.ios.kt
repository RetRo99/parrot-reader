package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable
import com.retro99.reader.ui.tts.IosChapterAudioQueueStatus
import org.koin.compose.koinInject

/** The Settings row's "Chapter audio queue" opens the shared sheet here (iPhone has no notification). */
@Composable
actual fun ChapterAudioQueueHost() = ChapterAudioQueueHostContent(koinInject<IosChapterAudioQueueStatus>())
