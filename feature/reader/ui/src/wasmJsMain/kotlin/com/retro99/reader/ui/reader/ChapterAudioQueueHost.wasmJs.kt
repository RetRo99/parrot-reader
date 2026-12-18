package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable

/**
 * Nothing. The web prepares no chapter audio, so there is no queue and no Settings row to ask
 * for the sheet (`ChapterAudioQueueStatus.None` emits no asks).
 */
@Composable
actual fun ChapterAudioQueueHost() = Unit
