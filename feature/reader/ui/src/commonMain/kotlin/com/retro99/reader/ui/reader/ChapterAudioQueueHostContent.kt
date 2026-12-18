package com.retro99.reader.ui.reader

import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.reader.ui.tts.PreparationPauseState
import com.retro99.reader.ui.tts.preparationDeviceName
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import com.retro99.base.ui.compose.Ember
import com.retro99.reader.ui.tts.QueueChapterAudioQueueStatus
import com.retro99.reader.ui.tts.TtsChapterPreparationJob
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsChapterAudioQueue
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * The app-wide "Chapter audio" sheet.
 *
 * Its data comes straight from the app-wide queue and the app-wide preparation job rather
 * than through the domain seam: those two already outlive the reader screen, so there is
 * nothing to carry across a module boundary but the ask itself. That ask is what the seam
 * is for, and keeping it to the ask is what keeps the seam small.
 */
@Composable
internal fun ChapterAudioQueueHostContent(status: QueueChapterAudioQueueStatus) {
    val queue = koinInject<TtsChapterAudioQueue>()
    val preparation = koinInject<TtsChapterPreparationJob>()
    val pauseState = koinInject<PreparationPauseState>()
    val scope = rememberCoroutineScope()
    var isVisible by remember { mutableStateOf(false) }

    LaunchedEffect(status) {
        status.openRequests.collect {
            // Taken as soon as it is shown, so coming back to this screen later does not
            // open the sheet again on an ask the user has already been answered.
            status.consumeOpenRequest()
            isVisible = true
        }
    }
    if (!isVisible) return

    // Null until the queue has answered once: an empty initial list flashed "nothing queued".
    val entries = queue.entries.collectAsState(initial = null).value ?: return
    val state by preparation.state.collectAsState()
    val pause by pauseState.pause.collectAsState()
    val running = state as? TtsChapterPreparationState.Running
    ChapterAudioQueueSheet(
        ui = chapterAudioQueueUi(
                bookStorageEnabled = LocalCloudBookStorageEnabled.current,
            entries = entries,
            running = running?.let { active ->
                ChapterAudioQueueProgress(
                    done = active.done,
                    total = active.total,
                    remainingMs = active.remainingMs,
                )
            },
            runningChapterHref = running?.chapterHref,
            runningBookId = running?.bookId,
            pause = pause,
            deviceName = preparationDeviceName(),
        ),
        isEink = Ember.style.isEink,
        actions = ChapterAudioQueueActions(
            onDismiss = { isVisible = false },
            onStop = { jobId -> scope.launch { queue.stop(jobId) } },
            onRemove = { jobId -> scope.launch { queue.remove(jobId) } },
            onClear = { scope.launch { queue.clear() } },
        ),
    )
}
