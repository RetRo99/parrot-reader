package com.retro99.books.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import com.retro99.base.ui.compose.EmberSheetTitle
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.retro99.base.formatByteSize
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberProgress
import com.retro99.books.domain.audiobook.AudiobookEstimate
import com.retro99.books.domain.audiobook.AudiobookFailure
import com.retro99.books.domain.audiobook.AudiobookMakeProgress
import com.retro99.books.domain.audiobook.AudiobookMakeRequest
import com.retro99.books.domain.audiobook.AudiobookMaker
import com.retro99.books.domain.audiobook.AudiobookOutput
import com.retro99.books.domain.audiobook.AudiobookStep
import com.retro99.books.domain.audiobook.AudiobookUploadFolder
import com.retro99.books.domain.copy.AudiobookshelfCopies
import com.retro99.books.domain.copy.AudiobookshelfCopyTarget
import com.retro99.translations.StringRes
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform
import resources.translations.*

/** The platform's audiobook maker, or null where there is none (web, iPhone for now): the control is then hidden. */
@Composable
internal fun rememberAudiobookMaker(): AudiobookMaker? = remember { KoinPlatform.getKoin().getOrNull<AudiobookMaker>() }

/** Every button in the sheet: full width, 52dp (rules.html). */
private val sheetButton = Modifier.fillMaxWidth().heightIn(min = 52.dp)

/** "Turn this book into an audiobook": estimate, where it goes, progress. */
@Composable
internal fun BookAudiobookSheet(maker: AudiobookMaker, book: com.retro99.books.ui.model.BookUiModel, onDismiss: () -> Unit) {
    val progress by maker.progress.collectAsState()
    val scope = rememberCoroutineScope()
    val absTargets by remember { KoinPlatform.getKoin().getOrNull<AudiobookshelfCopies>()?.observeTargets() ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
        .collectAsState(emptyList<AudiobookshelfCopyTarget>())
    var estimate by remember { mutableStateOf<AudiobookEstimate?>(null) }
    var checked by remember { mutableStateOf(false) }
    var resuming by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<AudiobookshelfCopyTarget?>(null) }
    var folders by remember { mutableStateOf<List<AudiobookUploadFolder>?>(null) }
    var noPermission by remember { mutableStateOf(false) }
    val bookId = book.uuid
    val serverId = book.serverId.ifEmpty { null }
    LaunchedEffect(bookId) {
        resuming = maker.resumePending(bookId)
        estimate = maker.estimate(bookId, serverId); checked = true
    }
    fun start(output: AudiobookOutput) = maker.start(
        AudiobookMakeRequest(bookId, serverId, book.title, book.authors, book.coverUrl, output),
    )
    val mine = when (val p = progress) {
        is AudiobookMakeProgress.Working -> p.takeIf { it.bookId == bookId }
        else -> null
    }
    EmberBottomSheet(onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EmberSheetTitle(stringResource(StringRes.m4b_title))
            Text(stringResource(StringRes.m4b_intro), style = Ember.type.meta, color = Ember.colors.ink2)
            if (!checked) Text(stringResource(StringRes.m4b_checking), style = Ember.type.meta, color = Ember.colors.ink2)
            else if (estimate == null) Text(stringResource(StringRes.m4b_fail_book), color = Ember.colors.ink2)
            estimate?.takeIf { !it.voiceReady }?.let { Text(stringResource(StringRes.m4b_no_voice)) }
            estimate?.takeIf { it.voiceReady && !it.enoughSpace }?.let { Text(stringResource(StringRes.m4b_no_space)) }
            estimate?.let { e ->
                Text(stringResource(StringRes.m4b_estimate, formatByteSize(e.sizeBytes), e.chapters), style = Ember.type.meta)
                Text(
                    e.workMs?.let { stringResource(StringRes.m4b_estimate_time, durationText(it)) }
                        ?: stringResource(StringRes.m4b_estimate_time_unknown),
                    style = Ember.type.meta, color = Ember.colors.ink2,
                )
            }
            when {
                mine != null -> {
                    if (resuming) Text(stringResource(StringRes.m4b_resuming), style = Ember.type.meta, color = Ember.colors.ink2)
                    Text(stepText(mine), style = Ember.type.meta)
                    EmberProgress(if (mine.total > 0) mine.done.toFloat() / mine.total else 0f, height = 6.dp, modifier = Modifier.fillMaxWidth())
                    DetailButton(stringResource(StringRes.m4b_stop), modifier = sheetButton, onClick = { maker.cancel(); onDismiss() })
                }
                progress is AudiobookMakeProgress.Done && (progress as AudiobookMakeProgress.Done).bookId == bookId -> {
                    val done = progress as AudiobookMakeProgress.Done
                    Text(when (done.output) {
                        AudiobookOutput.SaveToDevice -> stringResource(StringRes.m4b_done_saved, done.where)
                        AudiobookOutput.Share -> stringResource(StringRes.m4b_done_shared)
                        is AudiobookOutput.Upload -> stringResource(StringRes.m4b_done_uploaded, done.where)
                    })
                }
                else -> {
                    (progress as? AudiobookMakeProgress.Failed)?.takeIf { it.bookId == bookId }?.let { failed ->
                        Text(stringResource(failureText(failed.reason)), color = Ember.colors.ink2)
                    }
                    if (noPermission) Text(stringResource(StringRes.m4b_no_upload_permission))
                    val choosing = picking
                    if (choosing != null) {
                        Text(stringResource(StringRes.m4b_pick_folder, choosing.name), style = Ember.type.label)
                        folders?.forEach { folder ->
                            DetailButton(
                                modifier = sheetButton,
                                text = listOf(folder.libraryName, folder.folderPath).filter { it.isNotEmpty() }.joinToString(" · "),
                                onClick = { start(AudiobookOutput.Upload(choosing.serverId, folder)) },
                            )
                        }
                    } else {
                        DetailButton(stringResource(if (progress is AudiobookMakeProgress.Failed) StringRes.m4b_retry else StringRes.m4b_save), modifier = sheetButton, primary = true, enabled = estimate?.let { it.voiceReady && it.enoughSpace } == true, onClick = { start(AudiobookOutput.SaveToDevice) })
                        DetailButton(stringResource(StringRes.m4b_share), modifier = sheetButton, enabled = estimate?.let { it.voiceReady && it.enoughSpace } == true, onClick = { start(AudiobookOutput.Share) })
                        absTargets.forEach { target ->
                            DetailButton(stringResource(StringRes.m4b_upload, target.name), modifier = sheetButton, onClick = {
                                scope.launch {
                                    noPermission = false
                                    if (maker.mayUpload(target.serverId) == false) {
                                        noPermission = true
                                    } else {
                                        folders = maker.uploadFolders(target.serverId)
                                        picking = target
                                    }
                                }
                            })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun stepText(p: AudiobookMakeProgress.Working): String = when (p.step) {
    AudiobookStep.Preparing -> stringResource(StringRes.m4b_step_preparing, (p.done + 1).toInt(), p.total.toInt())
    AudiobookStep.Joining -> stringResource(StringRes.m4b_step_joining)
    AudiobookStep.Saving -> stringResource(StringRes.m4b_step_saving)
    AudiobookStep.Uploading -> stringResource(StringRes.m4b_step_uploading) + " " + (if (p.total > 0) (p.done * 100 / p.total).toString() + "%" else "")
}

private fun failureText(reason: AudiobookFailure) = when (reason) {
    AudiobookFailure.BookNotOnDevice -> StringRes.m4b_fail_book
    AudiobookFailure.NoAudio -> StringRes.m4b_fail_audio
    AudiobookFailure.NoUploadPermission -> StringRes.m4b_no_upload_permission
    AudiobookFailure.ServerUnreachable -> StringRes.m4b_fail_server
    AudiobookFailure.Failed -> StringRes.m4b_fail_generic
}

internal fun durationText(ms: Long): String {
    val minutes = (ms / 60_000).coerceAtLeast(1)
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
}

