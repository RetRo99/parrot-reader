package com.retro99.books.ui.edit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.get
import com.retro99.base.ui.BaseIntent
import com.retro99.base.ui.BaseViewModel
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.books.domain.BookOverridesRepository
import com.retro99.books.domain.ServerBookDetailsRepository
import com.retro99.books.domain.ServerSaveFailure
import com.retro99.books.domain.savesDetailsToServer
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.server.api.DetailsEditPermission
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import org.koin.core.parameter.parametersOf
import com.retro99.translations.StringRes
import resources.translations.edit_details_send_edits
import resources.translations.send_edits_not_now
import resources.translations.send_edits_not_sent
import resources.translations.send_edits_offer_body
import resources.translations.send_edits_offer_title
import resources.translations.send_edits_sent_body
import resources.translations.send_edits_sent_title
import resources.translations.book_detail_retry

/** EditAfter "old-edits": a server book's on-device edits, offered once to send to the server (decision 7). */
data class SendEditsOfferState(val server: String? = null, val step: Step = Step.Hidden) {
    enum class Step { Hidden, Offer, Sending, Sent, Failed }
}

sealed interface SendEditsOfferIntent : BaseIntent {
    data object OnSend : SendEditsOfferIntent
    data object OnNotNow : SendEditsOfferIntent
}

@KoinViewModel
class SendEditsOfferViewModel(
    @InjectedParam private val serverId: String,
    @InjectedParam private val bookUuid: String,
    @Provided private val getBook: GetBookByUuidUseCase,
    @Provided private val overrides: BookOverridesRepository,
    @Provided private val serverDetails: ServerBookDetailsRepository,
) : BaseViewModel<SendEditsOfferState, SendEditsOfferIntent>(SendEditsOfferState()) {

    init {
        viewModelScope.launch {
            // Local checks first: reading the book asks the server, which every book page open would pay for.
            if (serverDetails.isSendOfferDeclined(serverId, bookUuid)) return@launch
            if (runCatching { overrides.get(serverId, bookUuid) }.getOrNull() == null) return@launch
            val book = getBook(serverId, bookUuid, original = true).first().get() ?: return@launch
            if (!book.serverType.savesDetailsToServer()) return@launch
            if (serverDetails.permission(serverId) == DetailsEditPermission.Missing) return@launch
            updateState { SendEditsOfferState(book.serverType?.displayName, SendEditsOfferState.Step.Offer) }
        }
    }

    override fun onIntent(intent: SendEditsOfferIntent) {
        when (intent) {
            SendEditsOfferIntent.OnNotNow -> {
                serverDetails.declineSendOffer(serverId, bookUuid)
                updateState { it.copy(step = SendEditsOfferState.Step.Hidden) }
            }
            SendEditsOfferIntent.OnSend -> {
                if (viewState.value.step == SendEditsOfferState.Step.Sending) return
                updateState { it.copy(step = SendEditsOfferState.Step.Sending) }
                viewModelScope.launch {
                    val failure = runCatching { serverDetails.sendDeviceEdits(serverId, bookUuid) }.getOrElse { ServerSaveFailure.Refused }
                    updateState {
                        it.copy(step = if (failure == null) SendEditsOfferState.Step.Sent else SendEditsOfferState.Step.Failed)
                    }
                }
            }
        }
    }
}

/** The note box on book details, under the header; nothing when there is nothing to offer. */
@Composable
fun SendEditsOffer(
    serverId: String,
    bookUuid: String,
    viewModel: SendEditsOfferViewModel = koinViewModel(key = "send-edits:$serverId:$bookUuid") {
        parametersOf(serverId, bookUuid)
    },
) {
    val state by viewModel.viewState.collectAsState()
    SendEditsOfferContent(state) { viewModel.onIntent(it) }
}

@Composable
internal fun SendEditsOfferContent(state: SendEditsOfferState, dispatch: (SendEditsOfferIntent) -> Unit) {
    val server = state.server ?: return
    when (state.step) {
        SendEditsOfferState.Step.Hidden -> Unit
        SendEditsOfferState.Step.Offer, SendEditsOfferState.Step.Sending -> EmberMessageBox(
            title = stringResource(StringRes.send_edits_offer_title),
            message = stringResource(StringRes.send_edits_offer_body, server),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EmberButton(stringResource(StringRes.edit_details_send_edits, server), onClick = { dispatch(SendEditsOfferIntent.OnSend) },
                    style = EmberButtonStyle.Soft, compact = true, loading = state.step == SendEditsOfferState.Step.Sending)
                EmberButton(stringResource(StringRes.send_edits_not_now), onClick = { dispatch(SendEditsOfferIntent.OnNotNow) },
                    style = EmberButtonStyle.Text, compact = true, enabled = state.step != SendEditsOfferState.Step.Sending)
            }
        }
        SendEditsOfferState.Step.Sent -> EmberMessageBox(
            title = stringResource(StringRes.send_edits_sent_title, server),
            message = stringResource(StringRes.send_edits_sent_body),
        )
        SendEditsOfferState.Step.Failed -> EmberMessageBox(stringResource(StringRes.send_edits_not_sent, server), isError = true) {
            EmberButton(stringResource(StringRes.book_detail_retry), onClick = { dispatch(SendEditsOfferIntent.OnSend) },
                style = EmberButtonStyle.Soft, compact = true)
        }
    }
}
