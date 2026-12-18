package com.retro99.books.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.retro99.base.formatByteSize
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberProgress
import com.retro99.base.ui.compose.EmberSwitchRow
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.pairing.NarrationPairer
import com.retro99.books.domain.pairing.PairBook
import com.retro99.books.domain.pairing.PairFailure
import com.retro99.books.domain.pairing.PairPlan
import com.retro99.books.domain.pairing.PairRequest
import com.retro99.books.domain.pairing.PairStage
import com.retro99.books.domain.pairing.PairState
import com.retro99.books.domain.usecase.GetBooksUseCase
import com.retro99.books.ui.components.BookItemCard
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.toUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.mp.KoinPlatform
import resources.translations.*

/** The platform's narration pairer, or null where there is none (web, iPhone for now). */
@Composable
internal fun rememberNarrationPairer(): NarrationPairer? = remember { KoinPlatform.getKoin().getOrNull<NarrationPairer>() }

/** Where the pairing flow of one book page is: nothing open, the picker, the pair sheet for [other], or the unpair question. */
internal sealed interface PairStep {
    data object None : PairStep
    data object Picker : PairStep
    data class Sheet(val other: PairBook) : PairStep
    data object Unpair : PairStep
}

/** The id of the book on the other side of a job. */
internal fun PairState.Working.otherId(bookId: String): String = if (ebookId == bookId) audioId else ebookId

@Composable
internal fun PairSheets(
    pairer: NarrationPairer,
    book: BookUiModel,
    step: PairStep,
    onStep: (PairStep) -> Unit,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
    /** The picker's empty state: Add books. Null hides the button. */
    onAddBooks: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val close = { onStep(PairStep.None) }
    when (step) {
        PairStep.None -> {}
        PairStep.Picker -> PairPickerSheet(book, onPick = { onStep(PairStep.Sheet(PairBook(it.id, it.title, it.authors))) }, onDismiss = close, onAddBooks = onAddBooks)
        is PairStep.Sheet -> PairSheet(pairer, book, step.other, onOpenBook, close)
        PairStep.Unpair -> EmberDialog(
            onDismissRequest = close,
            title = stringResource(StringRes.pair_unpair_confirm_title),
            body = AnnotatedString(stringResource(StringRes.pair_unpair_confirm_body)),
            actions = listOf(
                EmberDialogAction(label = stringResource(StringRes.general_cancel), style = EmberDialogActionStyle.Neutral, onClick = close),
                EmberDialogAction(label = stringResource(StringRes.pair_unpair_confirm), style = EmberDialogActionStyle.Destructive, onClick = {
                    close()
                    scope.launch { pairer.unpair(book.uuid) }
                }),
            ),
        )
    }
}

@Composable
private fun PairPickerSheet(book: BookUiModel, onPick: (PairBook) -> Unit, onDismiss: () -> Unit, onAddBooks: (() -> Unit)? = null) {
    val getBooks = koinInject<GetBooksUseCase>()
    val catalogue by produceState<List<BookDomainModel>?>(null) { getBooks.observeCatalogue().collect { value = it.books } }
    val all = catalogue
    val wantAudio = book.hasEbook
    EmberBottomSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(if (wantAudio) StringRes.pair_picker_title_audiobook else StringRes.pair_picker_title_ebook),
                style = Ember.type.screenTitle, modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(StringRes.pair_picker_intro), style = Ember.type.meta, color = Ember.colors.ink2)
            if (all == null) {
                Text(stringResource(StringRes.pair_picker_loading), style = Ember.type.meta, color = Ember.colors.ink2)
            } else {
                val matches = remember(all, book.uuid) { pairCandidates(book, all) }
                val byId = remember(all) { all.associateBy { it.uuid } }
                if (matches.isEmpty()) {
                    Text(
                        stringResource(if (wantAudio) StringRes.pair_picker_empty_audiobook else StringRes.pair_picker_empty_ebook),
                        color = Ember.colors.ink2,
                    )
                    if (wantAudio && onAddBooks != null) {
                        // A way forward, not directions (QA-BUG-2274): the main button, then a plain Cancel.
                        EmberButton(
                            stringResource(StringRes.pair_picker_add_books),
                            onClick = { onDismiss(); onAddBooks() },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        )
                        EmberButton(
                            stringResource(StringRes.general_cancel),
                            onClick = onDismiss,
                            style = EmberButtonStyle.Text,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        )
                    }
                } else {
                    val likely = matches.filter { it.likely }
                    val others = matches.filter { !it.likely }
                    LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (likely.isNotEmpty()) item { Text(stringResource(StringRes.pair_picker_likely), style = Ember.type.label, modifier = Modifier.semantics { heading() }) }
                        items(likely, key = { it.book.id }) { PairCandidateRow(it.book, byId[it.book.id], onPick) }
                        if (others.isNotEmpty()) item { Text(stringResource(StringRes.pair_picker_others), style = Ember.type.label, modifier = Modifier.padding(top = 8.dp).semantics { heading() }) }
                        items(others, key = { it.book.id }) { PairCandidateRow(it.book, byId[it.book.id], onPick) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PairCandidateRow(pb: PairBook, model: BookDomainModel?, onPick: (PairBook) -> Unit) {
    val label = listOf(pb.title, pb.authors.joinToString(", ")).filter { it.isNotEmpty() }.joinToString(", ")
    if (model == null) return
    BookItemCard(
        book = model.toUiModel(), isFavorite = false, onClick = { onPick(pb) }, onFavoriteClick = {},
        showFavorite = false, showServerBadge = false,
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = label },
    )
}

@Composable
internal fun PairSheet(
    pairer: NarrationPairer,
    book: BookUiModel,
    other: PairBook,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val state by pairer.state.collectAsState()
    val notificationsOff by pairer.notificationsOff.collectAsState()
    val mine = pairStateFor(state, book.uuid)
    val ebookId = if (book.hasEbook) book.uuid else other.id
    val audioId = if (book.hasEbook) other.id else book.uuid
    val ebookTitle = if (book.hasEbook) book.title else other.title
    val audioTitle = if (book.hasEbook) other.title else book.title
    var plan by remember { mutableStateOf<PairPlan?>(null) }
    var keepOn by remember { mutableStateOf(false) }
    val idle = mine == null
    // A pairing that Android cut short (Parrot was killed) still has its speech checkpoint: offer to continue it.
    var restarts by remember { mutableStateOf(0) }
    val interrupted by produceState<PairRequest?>(null, ebookId, audioId, idle, restarts) {
        value = if (idle) pairer.interrupted(book.uuid)?.takeIf { it.ebookId == ebookId && it.audioId == audioId } else null
    }
    val scope = rememberCoroutineScope()
    var confirmOver by remember { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf(false) }
    if (confirmStop) PairStopDialog({ confirmStop = false }) {
        confirmStop = false
        pairer.cancel()
    }
    if (confirmOver) PairRestartDialog({ confirmOver = false }) {
        confirmOver = false
        scope.launch { pairer.discardInterrupted(book.uuid); restarts++ }
    }
    LaunchedEffect(ebookId, audioId, idle) { if (idle) { plan = null; plan = pairer.plan(ebookId, audioId) } }
    KeepScreenOnWhile(keepOn && mine is PairState.Working)
    val finish = { if (mine != null && mine !is PairState.Working) pairer.dismiss(); onDismiss() }
    val start = { pairer.start(interrupted?.copy(keepScreenOn = keepOn) ?: PairRequest(ebookId, audioId, ebookTitle, keepOn)) }
    EmberBottomSheet(onDismiss = finish) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(StringRes.pair_sheet_title), style = Ember.type.screenTitle, modifier = Modifier.semantics { heading() })
            if (ebookTitle.isNotEmpty() && audioTitle.isNotEmpty()) Text(stringResource(StringRes.pair_sheet_books, ebookTitle, audioTitle), style = Ember.type.label)
            when (mine) {
                is PairState.Working -> {
                    val progressDescription = stringResource(StringRes.pair_a11y_progress, pairPercent(mine))
                    Text(pairStepText(mine))
                    EmberProgress(
                        mine.fraction, height = 6.dp,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = progressDescription },
                    )
                    Text(stringResource(StringRes.pair_keep_open), style = Ember.type.meta, color = Ember.colors.ink2)
                    KeepOnRow(keepOn) { keepOn = it }
                    if (notificationsOff) Text(stringResource(StringRes.pair_notifications_off), style = Ember.type.meta, color = Ember.colors.ink2)
                    EmberButton(
                        stringResource(StringRes.pair_stop_button), onClick = { confirmStop = true },
                        style = EmberButtonStyle.Outline, destructive = true, modifier = Modifier.fillMaxWidth(),
                    )
                }
                is PairState.Cancelled -> {
                    Text(stringResource(StringRes.pair_cancelled))
                    DetailButton(stringResource(StringRes.pair_close), onClick = finish)
                }
                is PairState.Failed -> {
                    Text(stringResource(pairFailureText(mine.reason)))
                    DetailButton(stringResource(StringRes.pair_retry), primary = true, onClick = start)
                    DetailButton(stringResource(StringRes.pair_close), onClick = finish)
                }
                is PairState.Done -> {
                    Text(stringResource(StringRes.pair_done, mine.narratedTitle.ifEmpty { ebookTitle.ifEmpty { audioTitle } }))
                    DetailButton(stringResource(StringRes.pair_done_open), primary = true, onClick = {
                        pairer.dismiss(); onDismiss(); onOpenBook(book.serverId, mine.narratedBookId)
                    })
                    DetailButton(stringResource(StringRes.pair_close), onClick = finish)
                }
                else -> when (val p = plan) {
                    null -> Text(stringResource(StringRes.pair_picker_loading), style = Ember.type.meta, color = Ember.colors.ink2)
                    is PairPlan.Blocked -> Text(
                        when (p.reason) {
                            PairPlan.Reason.EbookNotOnPhone -> stringResource(StringRes.pair_blocked_ebook)
                            PairPlan.Reason.AudioNotOnPhone -> stringResource(StringRes.pair_blocked_audio)
                            PairPlan.Reason.AlreadyPaired -> stringResource(StringRes.pair_blocked_paired)
                            PairPlan.Reason.AnotherJobRunning -> stringResource(StringRes.pair_blocked_busy)
                        },
                        color = Ember.colors.ink2,
                    )
                    is PairPlan.Ready -> {
                        val e = p.estimate
                        if (interrupted != null) Text(stringResource(StringRes.pair_interrupted))
                        Text(stringResource(StringRes.pair_time_open, e.minutesOpen))
                        Text(stringResource(StringRes.pair_time_locked, e.minutesLocked), style = Ember.type.meta, color = Ember.colors.ink2)
                        Text(stringResource(StringRes.pair_disk, formatByteSize(e.neededBytes), formatByteSize(e.keptBytes)), style = Ember.type.meta)
                        if (p.modelDownloadNeeded) Text(stringResource(StringRes.pair_disk_model, formatByteSize(e.modelBytes)), style = Ember.type.meta, color = Ember.colors.ink2)
                        if (!p.english) Text(stringResource(StringRes.pair_english_only), color = Ember.colors.ink2)
                        if (!e.enoughSpace) Text(stringResource(StringRes.pair_no_space, formatByteSize(e.neededBytes - e.freeBytes)))
                        Text(stringResource(StringRes.pair_charging), style = Ember.type.meta, color = Ember.colors.ink2)
                        KeepOnRow(keepOn) { keepOn = it }
                        Text(stringResource(StringRes.pair_privacy), style = Ember.type.meta, color = Ember.colors.ink2)
                        DetailButton(stringResource(if (interrupted != null) StringRes.pair_resume else StringRes.pair_start), primary = true, enabled = e.enoughSpace, onClick = start)
                        if (interrupted != null) DetailButton(stringResource(StringRes.pair_start_over), onClick = { confirmOver = true })
                    }
                }
            }
        }
    }
}

@Composable
private fun KeepOnRow(checked: Boolean, onChange: (Boolean) -> Unit) =
    EmberSwitchRow(stringResource(StringRes.pair_keep_screen_on), stringResource(StringRes.pair_keep_screen_on_hint), checked, onChange)

@Composable
private fun pairStepText(w: PairState.Working): String = when (w.stage) {
    PairStage.Model -> stringResource(StringRes.pair_step_model)
    PairStage.Audio -> stringResource(StringRes.pair_step_audio)
    PairStage.Speech -> stringResource(StringRes.pair_step_speech, "${pairPercent(w)}%")
    PairStage.Build -> stringResource(StringRes.pair_step_build)
    PairStage.Import -> stringResource(StringRes.pair_step_import)
}

private fun pairFailureText(reason: PairFailure): StringResource = when (reason) {
    PairFailure.ModelDownload -> StringRes.pair_fail_model
    PairFailure.NoSpace -> StringRes.pair_fail_space
    PairFailure.NotSameBook -> StringRes.pair_fail_same_book
    PairFailure.AudioUnreadable -> StringRes.pair_fail_audio
    PairFailure.EbookMissing -> StringRes.pair_fail_ebook
    PairFailure.Failed -> StringRes.pair_fail_generic
}

/** A compact row on the book page while a pairing of this book runs; tap reopens the pair sheet. */
@Composable
internal fun PairProgressRow(working: PairState.Working, onClick: () -> Unit) {
    val percent = pairPercent(working)
    val text = pairStepText(working)
    val description = stringResource(StringRes.pair_a11y_progress, percent)
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "$text. $description" },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text, style = Ember.type.meta)
        EmberProgress(working.fraction, height = 4.dp, modifier = Modifier.fillMaxWidth())
    }
}

/** A compact row on the book page when a pairing of this book was cut short; tap opens the pair sheet, where it can be resumed. */
@Composable
internal fun PairInterruptedRow(onClick: () -> Unit) {
    val text = stringResource(StringRes.pair_interrupted)
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = text },
        verticalArrangement = Arrangement.Center,
    ) { Text(text, style = Ember.type.meta) }
}

@Composable
internal fun PairStopDialog(onDismiss: () -> Unit, onStop: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.pair_stop_confirm_title),
        body = AnnotatedString(stringResource(StringRes.pair_stop_confirm_body)),
        actions = listOf(
            EmberDialogAction(label = stringResource(StringRes.pair_stop_keep), style = EmberDialogActionStyle.Neutral, onClick = onDismiss),
            EmberDialogAction(label = stringResource(StringRes.pair_stop_confirm), style = EmberDialogActionStyle.Destructive, onClick = onStop),
        ),
    )
}

@Composable
internal fun PairRestartDialog(onDismiss: () -> Unit, onRestart: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.pair_start_over_confirm_title),
        body = AnnotatedString(stringResource(StringRes.pair_start_over_confirm_body)),
        actions = listOf(
            EmberDialogAction(label = stringResource(StringRes.general_cancel), style = EmberDialogActionStyle.Neutral, onClick = onDismiss),
            EmberDialogAction(label = stringResource(StringRes.pair_start_over), style = EmberDialogActionStyle.Destructive, onClick = onRestart),
        ),
    )
}
