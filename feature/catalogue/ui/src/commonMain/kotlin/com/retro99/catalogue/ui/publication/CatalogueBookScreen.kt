package com.retro99.catalogue.ui.publication

import com.retro99.base.ui.compose.timeAgoText
import com.retro99.base.timeAgo
import com.retro99.base.formatByteSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.retro99.base.languageDisplayName
import com.retro99.base.ui.compose.siteColumn
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.EmberProgress
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.catalogue.domain.AcquisitionFailureReason
import com.retro99.catalogue.domain.AcquisitionState
import com.retro99.catalogue.domain.CatalogueAcquisitionLimits
import com.retro99.catalogue.domain.CatalogueDescriptionFormat
import com.retro99.catalogue.domain.sanitizeCatalogueDescription
import com.retro99.catalogue.ui.browse.*
import com.retro99.catalogue.ui.cover.CatalogueCover
import com.retro99.catalogue.ui.sources.readingColumn
import com.retro99.catalogue.ui.description.CatalogueDescriptionText
import com.retro99.server.api.CatalogueDescription
import com.retro99.server.api.PublicCatalogueSources
import com.retro99.server.api.CatalogueImageModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.*

class CatalogueBookActions(
    val onBack: () -> Unit = {},
    val onDownload: () -> Unit = {},
    val onFiles: () -> Unit = {},
    val onCloseFiles: () -> Unit = {},
    val onChooseFile: (Int) -> Unit = {},
    val onCancel: () -> Unit = {},
    val onRead: () -> Unit = {},
    val onFailureAction: () -> Unit = {},
    val onProvider: (String) -> Unit = {},
    val onSignIn: (String, String) -> Unit = { _, _ -> },
    val onDismissSignIn: () -> Unit = {},
    val onConfirmPlainHttp: () -> Unit = {},
    val onDeclinePlainHttp: () -> Unit = {},
    val onRetryLoad: () -> Unit = {},
    val onCatalogueSettings: () -> Unit = {},
    val onConfirmLocalNetwork: () -> Unit = {},
    val onDismissLocalNetwork: () -> Unit = {},
)

/** Pure presentation, shared by the live route and the isolated board fixtures. */
@Composable
fun CatalogueBookContentScreen(
    sourceId: String,
    state: CatalogueBookState,
    actions: CatalogueBookActions = CatalogueBookActions(),
    modifier: Modifier = Modifier,
    isIos: Boolean = CatalogueDownloadPlatform.isIos,
    justAdded: Boolean = false,
) {
    state.localNetworkHost?.let { host ->
        CatalogueLocalNetworkDialog(state.catalogueName, host, actions.onConfirmLocalNetwork, actions.onDismissLocalNetwork)
    }
    state.loadContent?.takeUnless { state.action is BookMainAction.Done }?.let { content ->
        CatalogueBrowseContentScreen(
            CatalogueBrowseState(catalogueName = state.catalogueName, title = state.book?.displayTitle(), content = content, signIn = state.signIn, canOpenSettings = state.canOpenSettings),
            CatalogueBrowseActions(onBack = actions.onBack, onRetry = actions.onRetryLoad, onCatalogueSettings = actions.onCatalogueSettings,
                onSignIn = actions.onSignIn, onDismissSignIn = actions.onDismissSignIn), modifier = modifier,
        )
        return
    }
    Column(modifier.fillMaxSize().background(Ember.colors.bg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().siteColumn().height(64.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val backLabel = stringResource(StringRes.general_back)
            EmberTooltip(backLabel) {
                IconButton(onClick = actions.onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, backLabel, tint = Ember.colors.ink)
                }
            }
            Text(state.catalogueName, Modifier.weight(1f).padding(horizontal = 8.dp), style = Ember.type.meta,
                color = Ember.colors.ink2, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        val book = state.book
        if (book == null) {
            Text(stringResource(StringRes.catalogue_opening, state.catalogueName), style = Ember.type.meta, color = Ember.colors.ink2, modifier = Modifier.padding(20.dp))
        } else {
            Column(Modifier.verticalScroll(rememberScrollState()).readingColumn().padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    CatalogueCover(book.images.firstOrNull()?.let { CatalogueImageModel(sourceId, it.href) }, book.displayTitle(), Modifier.size(112.dp, 164.dp))
                    Column(Modifier.weight(1f).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(book.displayTitle(), style = Ember.type.screenTitle.copy(fontSize = 23.sp, lineHeight = 27.sp), color = Ember.colors.ink, modifier = Modifier.semantics { heading() })
                        book.displayAuthor()?.let { Text(it, style = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 21.sp), color = Ember.colors.ink2) }
                        val metadata = listOfNotNull(book.languages.takeIf { it.isNotEmpty() }?.map { languageDisplayName(it) }?.joinToString(", "), book.year?.takeIf(String::isNotBlank)).joinToString(" · ")
                        if (metadata.isNotEmpty()) Text(metadata, style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 19.sp), color = Ember.colors.ink2)
                        val subjects = book.subjects.mapNotNull { it.display() }.joinToString(", ")
                        if (subjects.isNotEmpty()) Text(subjects, style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 19.sp), color = Ember.colors.ink2)
                    }
                }
                BookAction(state, actions, isIos, justAdded, bundled = sourceId == PublicCatalogueSources.BUNDLED_ID)
                val description = book.content
                val body = description?.body.display() ?: book.summary.display()
                if (!body.isNullOrBlank()) {
                    val format = when (description?.format) {
                        CatalogueDescription.Format.Html -> CatalogueDescriptionFormat.Html
                        CatalogueDescription.Format.Xhtml -> CatalogueDescriptionFormat.Xhtml
                        else -> CatalogueDescriptionFormat.Text
                    }
                    CatalogueDescriptionText(remember(body, format) { sanitizeCatalogueDescription(body, format) }, Modifier.padding(top = 16.dp), textStyle = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 23.25.sp))
                }
                EmberRowDivider(Modifier.padding(top = 18.dp, bottom = 10.dp))
                MetaLine(stringResource(StringRes.catalogue_from), state.catalogueName)
                val rightsLink = book.rights.display()?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                rightsInWords(book.rights.display())?.let { rights ->
                    val uriHandler = LocalUriHandler.current
                    MetaLine(stringResource(StringRes.catalogue_rights), rights, if (rightsLink == null) Modifier else Modifier.clickable { runCatching { uriHandler.openUri(rightsLink) } })
                    Text(stringResource(StringRes.catalogue_rights_law_note), style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 20.sp), color = Ember.colors.ink2, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
    }
    state.signIn?.let {
        SignInSheet(state.catalogueName, it, CatalogueBrowseActions(onSignIn = actions.onSignIn, onDismissSignIn = actions.onDismissSignIn, onConfirmPlainHttp = actions.onConfirmPlainHttp, onDeclinePlainHttp = actions.onDeclinePlainHttp), com.retro99.catalogue.ui.add.catalogueDeviceName())
    }
    // Wide web: a menu by its button (BookAction).
    if (state.chooseFile && !LocalWebPointerLayout.current) CatalogueFileSheet(state, actions)
}

@Composable
private fun MetaLine(label: String, value: String, modifier: Modifier = Modifier) {
    Text(androidx.compose.ui.text.buildAnnotatedString {
        pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold, color = Ember.colors.ink)); append(label); pop(); append(" "); append(value)
    }, style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 20.sp), color = Ember.colors.ink2, modifier = modifier.padding(top = 3.dp))
}

@Composable
private fun BookAction(state: CatalogueBookState, actions: CatalogueBookActions, ios: Boolean, justAdded: Boolean, bundled: Boolean) {
    var addFocused by remember { mutableStateOf(false) }
    var followFocus by remember { mutableStateOf(false) }
    val progressFocus = remember { FocusRequester() }
    val readFocus = remember { FocusRequester() }
    val preparing = state.action is BookMainAction.Preparing
    val pending = preparing || state.action is BookMainAction.Waiting || state.action is BookMainAction.Downloading || state.action == BookMainAction.Adding
    LaunchedEffect(pending, preparing) {
        if (pending && followFocus) progressFocus.requestFocus()
    }
    val canAdd by rememberUpdatedState(state.action is BookMainAction.Download)
    val stillPending by rememberUpdatedState(pending)
    val stillPreparing by rememberUpdatedState(preparing)
    var progressFocused by remember(preparing) { mutableStateOf(false) }
    val progressModifier = Modifier.focusRequester(progressFocus).onFocusChanged {
        if (progressFocused && !it.isFocused && stillPending && preparing == stillPreparing) followFocus = false
        progressFocused = it.isFocused
    }.focusable(enabled = followFocus)
    when (val action = state.action) {
        is BookMainAction.FileAction -> {
            val file = action.file
            val size = file.size?.takeIf { it > 0 }?.let(::formatByteSize)
            val format = file.mediaType?.let { catalogueFormat(it) }
            val fileLabel = format ?: stringResource(StringRes.catalogue_file_fallback_untyped, file.ordinal)
            val prepareLabel = stringResource(StringRes.catalogue_preparing_to_add)
            val downloadLabel = stringResource(if (size == null) StringRes.catalogue_a11y_book_download else StringRes.catalogue_a11y_book_download_size, state.book?.displayTitle().orEmpty(), fileLabel, size.orEmpty())
            val buttonModifier = if (preparing) {
                progressModifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = prepareLabel
                }
            } else {
                Modifier.onFocusChanged {
                    if (addFocused && !it.isFocused && canAdd) followFocus = false
                    addFocused = it.isFocused
                }.semantics { contentDescription = downloadLabel }
            }
            EmberButton(
                text = if (preparing) prepareLabel else stringResource(StringRes.catalogue_download),
                onClick = {
                    followFocus = addFocused
                    actions.onDownload()
                },
                modifier = buttonModifier.fillMaxWidth(),
                style = if (preparing) EmberButtonStyle.Soft else EmberButtonStyle.Primary,
                loading = preparing,
            )
            EmberRowDivider(Modifier.padding(top = 16.dp, bottom = 9.dp))
            if (format != null) {
                val fileDetails = if (size == null) format else stringResource(StringRes.catalogue_file_format_size, format, size)
                MetaLine(stringResource(StringRes.books_filter_format), "· $fileDetails")
            } else if (size != null) {
                CardBody(size, Modifier.padding(top = 3.dp))
            }
            CardBody(stringResource(if (bundled) StringRes.starter_books_offline else StringRes.catalogue_offline_after_download), Modifier.padding(top = 3.dp))
            val otherLabel = stringResource(StringRes.catalogue_a11y_other_files, state.files.size)
            if (state.files.size > 1) Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
                // Wide web: the menu hangs from the label, not the full-width row.
                Box {
                    EmberButton(stringResource(StringRes.catalogue_other_files, state.files.size), actions.onFiles, enabled = !preparing, style = EmberButtonStyle.Text, modifier = Modifier.semantics { contentDescription = otherLabel })
                    if (state.chooseFile && LocalWebPointerLayout.current) CatalogueFileMenu(state, actions)
                }
            }
        }
        is BookMainAction.Waiting, is BookMainAction.Downloading, BookMainAction.Adding -> ActionCard(progressModifier) {
            when (action) {
                is BookMainAction.Waiting -> {
                    CardTitle(stringResource(StringRes.catalogue_state_waiting))
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Column(Modifier.weight(1f)) {
                            if (action.otherDownloads > 0) CardBody(stringResource(if (action.otherDownloads >= 2) StringRes.catalogue_waiting_two_others else StringRes.catalogue_waiting_one_other))
                        }
                        CancelButton(actions.onCancel)
                    }
                }
                is BookMainAction.Downloading -> {
                    val progress = action.total?.let { (action.bytes.toFloat() / it).coerceIn(0f, 1f) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { CardTitle(stringResource(StringRes.catalogue_state_adding)) }
                        CardBody(if (action.total == null) stringResource(StringRes.catalogue_so_far, formatByteSize(action.bytes)) else stringResource(StringRes.catalogue_progress_of_size, formatByteSize(action.bytes), formatByteSize(action.total)))
                    }
                    if (progress != null) EmberProgress(progress = progress, modifier = Modifier.fillMaxWidth().padding(top = 12.dp), height = Ember.style.detailProgressHeight)
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Text(stringResource(if (ios) StringRes.catalogue_download_keep_open_ios else StringRes.catalogue_download_keeps_going),
                            style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = if (ios) FontWeight.Bold else FontWeight.Normal),
                            color = if (ios) Ember.colors.ink else Ember.colors.ink2, modifier = Modifier.weight(1f))
                        CancelButton(actions.onCancel)
                    }
                }
                BookMainAction.Adding -> {
                    CardTitle(stringResource(StringRes.catalogue_state_adding))
                    CardBody(stringResource(StringRes.catalogue_adding_detail), Modifier.padding(top = 8.dp))
                }
                else -> Unit
            }
        }
        is BookMainAction.Done -> {
            val title = state.book?.displayTitle().orEmpty()
            Text(if (justAdded) stringResource(StringRes.catalogue_announce_done, title) else stringResource(StringRes.catalogue_saved_status),
                style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold), color = Ember.colors.success, modifier = Modifier.padding(bottom = 8.dp))
            val audiobook = action.audiobook
            val label = stringResource(if (audiobook) StringRes.books_detail_action_listen else StringRes.books_detail_action_read)
            val description = stringResource(if (audiobook) StringRes.catalogue_a11y_listen else StringRes.catalogue_a11y_read, title)
            BookButton(label, actions.onRead, Modifier.focusRequester(readFocus).semantics { contentDescription = description })
            LaunchedEffect(action.libraryBookId) {
                if (followFocus) readFocus.requestFocus()
            }
        }
        is BookMainAction.Failed -> ActionCard {
            val row = action.acquisition
            val unknown = stringResource(StringRes.catalogue_file_size_unknown)
            val reason = row.state.failureReason
            val text = when (reason) {
                AcquisitionFailureReason.Connection -> stringResource(com.retro99.catalogue.ui.downloads.connectionFailureText())
                AcquisitionFailureReason.TooLarge -> stringResource(StringRes.catalogue_failure_too_large, row.expectedSizeBytes?.let(::formatByteSize) ?: unknown, formatByteSize(CatalogueAcquisitionLimits.maxFileBytesFor(row.representationKey)))
                AcquisitionFailureReason.Storage -> stringResource(StringRes.catalogue_failure_storage, com.retro99.catalogue.ui.add.catalogueDeviceName(), row.neededBytes?.let(::formatByteSize) ?: unknown)
                AcquisitionFailureReason.Invalid -> stringResource(StringRes.catalogue_failure_invalid)
                AcquisitionFailureReason.Protected -> stringResource(StringRes.catalogue_failure_protected)
                AcquisitionFailureReason.Refused -> stringResource(StringRes.catalogue_failure_refused, state.catalogueName)
                AcquisitionFailureReason.SignIn -> stringResource(StringRes.catalogue_failure_sign_in, state.catalogueName)
                null -> stringResource(StringRes.catalogue_failure_interrupted)
            }
            Text(text, style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold), color = Ember.colors.error)
            val storeUrl = com.retro99.catalogue.ui.add.catalogueConnectorStoreUrl()
            val uri = androidx.compose.ui.platform.LocalUriHandler.current
            failureButtons(row, com.retro99.catalogue.ui.add.catalogueDownloadBlocked(), storeUrl).forEachIndexed { index, button ->
                val label = stringResource(when (button) {
                    FailureButton.GetConnector -> StringRes.web_server_notice_get_connector_link
                    FailureButton.StartAgain -> StringRes.catalogue_start_again
                    FailureButton.SignIn -> StringRes.catalogue_sign_in
                    FailureButton.Dismiss -> StringRes.catalogue_dismiss
                    FailureButton.Retry -> StringRes.catalogue_retry
                })
                val onClick: () -> Unit = if (button == FailureButton.GetConnector) ({ storeUrl?.let { runCatching { uri.openUri(it) } } }) else actions.onFailureAction
                if (index == 0) BookButton(label, onClick, modifier = Modifier.padding(top = 10.dp))
                else EmberButton(label, onClick, Modifier.fillMaxWidth().padding(top = 8.dp), style = EmberButtonStyle.Outline)
            }
        }
        is BookMainAction.Blocked -> ActionCard(note = true) {
            val blocked = action.blocked
            val provider = blocked.provider ?: state.catalogueName
            CardTitle(stringResource(when (blocked.reason) {
                com.retro99.server.api.CatalogueUnavailableReason.SampleOnly -> StringRes.catalogue_blocked_sample_title
                com.retro99.server.api.CatalogueUnavailableReason.Protected, com.retro99.server.api.CatalogueUnavailableReason.UnsupportedFormat -> StringRes.catalogue_cant_open_in_parrot
                else -> StringRes.catalogue_blocked_title
            }))
            val format = blocked.format?.let { catalogueFormat(it) }
            val body = when (blocked.reason) {
                com.retro99.server.api.CatalogueUnavailableReason.Sold -> stringResource(StringRes.catalogue_blocked_sold, provider)
                com.retro99.server.api.CatalogueUnavailableReason.Subscription -> stringResource(StringRes.catalogue_blocked_subscription, provider)
                com.retro99.server.api.CatalogueUnavailableReason.Borrow -> stringResource(StringRes.catalogue_blocked_borrow, provider)
                com.retro99.server.api.CatalogueUnavailableReason.SampleOnly -> stringResource(StringRes.catalogue_blocked_sample_body)
                com.retro99.server.api.CatalogueUnavailableReason.Protected -> stringResource(StringRes.catalogue_blocked_protected)
                com.retro99.server.api.CatalogueUnavailableReason.UnsupportedFormat -> when {
                    format == null -> stringResource(StringRes.catalogue_blocked_format_unknown)
                    catalogueFormatWord(blocked.format.orEmpty()) == StringRes.catalogue_format_audiobook -> stringResource(StringRes.catalogue_blocked_format_audiobook)
                    else -> stringResource(StringRes.catalogue_blocked_format, format)
                }
            }
            CardBody(body, Modifier.padding(top = 8.dp))
            blocked.providerLink?.let { link ->
                val label = stringResource(StringRes.catalogue_a11y_open_provider_page, provider)
                EmberButton(stringResource(StringRes.catalogue_open_on_provider, provider), { actions.onProvider(link) }, Modifier.fillMaxWidth().padding(top = 14.dp).semantics { contentDescription = label },
                    style = EmberButtonStyle.Outline, icon = Icons.AutoMirrored.Outlined.OpenInNew)
            }
        }
        BookMainAction.CheckingFiles, BookMainAction.NoDownload -> {
            val label = if (action == BookMainAction.CheckingFiles) StringRes.catalogue_checking_available_files else StringRes.catalogue_no_downloadable_edition
            CardBody(stringResource(label), Modifier.fillMaxWidth().padding(vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
        null -> Unit
    }
}

@Composable
private fun ActionCard(modifier: Modifier = Modifier, note: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.fillMaxWidth().background(if (note) Ember.colors.surfaceSelected else Ember.colors.surface, shape)
        .border(if (Ember.style.isEink) 2.dp else 1.dp, if (note && !Ember.style.isEink) Ember.colors.navActive else Ember.colors.line, shape)
        .padding(16.dp), content = content)
}
@Composable private fun CardTitle(text: String) = Text(text, style = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold), color = Ember.colors.ink, modifier = Modifier.semantics { heading() })
@Composable private fun CardBody(text: String, modifier: Modifier = Modifier) = Text(text, style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 20.sp), color = Ember.colors.ink2, modifier = modifier)
@Composable private fun CancelButton(onClick: () -> Unit) {
    val label = stringResource(StringRes.catalogue_a11y_cancel_download)
    EmberButton(stringResource(StringRes.catalogue_cancel), onClick, style = EmberButtonStyle.Outline, compact = true, modifier = Modifier.semantics { contentDescription = label })
}

internal enum class FailureButton { GetConnector, Retry, StartAgain, SignIn, Dismiss }

/** The failure card's buttons, the first one primary. Retry cannot fix a download the browser blocked, so Get Parrot Connector leads. */
internal fun failureButtons(row: com.retro99.catalogue.domain.CatalogueAcquisition, downloadBlocked: Boolean, storeUrl: String?): List<FailureButton> {
    val reason = row.state.failureReason
    val main = when {
        row.state == AcquisitionState.Interrupted -> FailureButton.StartAgain
        reason == AcquisitionFailureReason.SignIn -> FailureButton.SignIn
        reason in listOf(AcquisitionFailureReason.TooLarge, AcquisitionFailureReason.Invalid, AcquisitionFailureReason.Protected) -> FailureButton.Dismiss
        else -> FailureButton.Retry
    }
    return if (reason == AcquisitionFailureReason.Connection && downloadBlocked && storeUrl != null) listOf(FailureButton.GetConnector, main) else listOf(main)
}

@Composable
internal fun BookButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    EmberButton(label, onClick, modifier.fillMaxWidth(), enabled = enabled)
}

expect object CatalogueDownloadPlatform { val isIos: Boolean }
