package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable
import com.retro99.reader.ui.tts.AndroidChapterAudioQueueStatus
import org.koin.compose.koinInject

@Composable
actual fun ChapterAudioQueueHost() = ChapterAudioQueueHostContent(koinInject<AndroidChapterAudioQueueStatus>())
