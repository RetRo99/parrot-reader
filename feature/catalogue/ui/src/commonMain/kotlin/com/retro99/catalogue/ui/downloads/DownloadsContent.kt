package com.retro99.catalogue.ui.downloads

import com.retro99.base.ui.compose.CentredPage
import androidx.compose.foundation.*
import com.retro99.catalogue.ui.browse.CatalogueMessage
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.*
import com.retro99.catalogue.domain.*
import com.retro99.catalogue.ui.add.catalogueDeviceName
import com.retro99.catalogue.ui.add.catalogueDownloadBlocked
import com.retro99.catalogue.ui.add.catalogueConnectorStoreUrl
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import androidx.compose.ui.platform.LocalUriHandler
import com.retro99.catalogue.ui.cover.CatalogueCover
import com.retro99.catalogue.ui.sources.readingColumn
import com.retro99.base.formatByteSize
import com.retro99.server.api.CatalogueImageModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.*

/** A lost connection, or on the web a download the browser blocked (see [catalogueDownloadBlocked]). */
fun connectionFailureText() =
    if (catalogueDownloadBlocked()) StringRes.catalogue_failure_needs_connector else StringRes.catalogue_failure_connection

/** Where the browser blocked the download: this browser's Parrot Connector listing (connector.mjs STORES). */
@Composable
fun ConnectorStoreLink(row: CatalogueAcquisition, modifier: Modifier = Modifier) {
    if (row.state.failureReason != AcquisitionFailureReason.Connection || !catalogueDownloadBlocked()) return
    val url = catalogueConnectorStoreUrl() ?: return
    val uri = LocalUriHandler.current
    EmberButton(stringResource(StringRes.web_server_notice_get_connector_link), onClick = { runCatching { uri.openUri(url) } },
        modifier, style = EmberButtonStyle.Text, compact = true)
}

/** Failure wording shared by Downloads and the book page. */
@Composable
fun downloadFailureText(
    row: CatalogueAcquisition,
    deviceName: String = catalogueDeviceName(),
    limit: Long? = null,
    catalogueName: String = row.catalogueName,
): String {
    val unknown = stringResource(StringRes.catalogue_file_size_unknown)
    return when (row.state.failureReason) {
        AcquisitionFailureReason.Connection -> stringResource(connectionFailureText())
        AcquisitionFailureReason.TooLarge -> stringResource(StringRes.catalogue_failure_too_large, row.expectedSizeBytes?.let(::formatByteSize) ?: unknown, formatByteSize(limit ?: CatalogueAcquisitionLimits.maxFileBytesFor(row.representationKey)))
        AcquisitionFailureReason.ConversionTooLarge -> stringResource(StringRes.catalogue_failure_conversion_too_large)
        AcquisitionFailureReason.Storage -> stringResource(StringRes.catalogue_failure_storage, deviceName, row.neededBytes?.let(::formatByteSize) ?: unknown)
        AcquisitionFailureReason.Invalid -> stringResource(StringRes.catalogue_failure_invalid)
        AcquisitionFailureReason.Protected -> stringResource(StringRes.catalogue_failure_protected)
        AcquisitionFailureReason.Refused -> stringResource(StringRes.catalogue_failure_refused, catalogueName)
        AcquisitionFailureReason.SignIn -> stringResource(StringRes.catalogue_failure_sign_in, catalogueName)
        null -> stringResource(StringRes.catalogue_failure_interrupted)
    }
}


@Composable
fun CatalogueDownloadsContent(rows: List<DownloadRow>, onBack: () -> Unit = {}, onAction: (String) -> Unit = {}, modifier: Modifier = Modifier, onDismiss: (String) -> Unit = {},
    deviceName: String = catalogueDeviceName(), limit: Long? = null) {
    CentredPage {
        Column(modifier.fillMaxSize().background(Ember.colors.bg)) {
            EmberTopBar(title = stringResource(StringRes.catalogue_downloads_title), onBack = onBack)
            if (rows.isEmpty()) {
                CatalogueMessage(Icons.Outlined.Download, stringResource(StringRes.catalogue_downloads_empty_title), stringResource(StringRes.catalogue_downloads_empty_body), Modifier.padding(top = 44.dp))
            } else {
                val groups = rows.groupBy { downloadGroup(it.acquisition.state) }
                // The section headers carry their own 20 dp edge, so the cards and the footer take it here.
                LazyColumn(Modifier.readingColumn(), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DownloadGroup.entries.forEach { group ->
                        val inGroup = groups[group] ?: return@forEach
                        item(key = "group-$group") { EmberSectionHeader(stringResource(downloadGroupTitle(group)), topPadding = 8.dp) }
                        items(inGroup, key = { it.acquisition.requestId }) { row ->
                            Box(Modifier.padding(horizontal = 20.dp)) { DownloadCard(row, { onAction(row.acquisition.requestId) }, { onDismiss(row.acquisition.requestId) }, deviceName, limit) }
                        }
                    }
                    item { Text(stringResource(StringRes.catalogue_downloads_footer_device, deviceName), style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 20.sp),
                        color = Ember.colors.ink2, modifier = Modifier.padding(horizontal = 24.dp).padding(top = 4.dp)) }
                }
            }
        }
    }
}

private fun downloadGroupTitle(group: DownloadGroup) = when (group) {
    DownloadGroup.NeedsYou -> StringRes.catalogue_downloads_needs_you
    DownloadGroup.InProgress -> StringRes.catalogue_downloads_in_progress
    DownloadGroup.Finished -> StringRes.catalogue_downloads_finished
}

@Composable
private fun DownloadCard(row: DownloadRow, onAction: () -> Unit, onDismiss: () -> Unit, deviceName: String, limit: Long?) {
    val book = row.acquisition
    val failed = book.state is AcquisitionState.Failed || book.state == AcquisitionState.Interrupted
    val total = book.expectedSizeBytes?.takeIf { it > 0 }
    val status = when (book.state) {
        AcquisitionState.Waiting -> stringResource(StringRes.catalogue_state_waiting)
        AcquisitionState.Downloading -> if (total == null) stringResource(StringRes.catalogue_downloading_so_far, formatByteSize(book.bytesSoFar))
            else stringResource(StringRes.catalogue_progress_of_size, formatByteSize(book.bytesSoFar), formatByteSize(total))
        AcquisitionState.Checking, AcquisitionState.Adding -> stringResource(StringRes.catalogue_state_adding)
        AcquisitionState.Done -> stringResource(StringRes.catalogue_in_library)
        else -> downloadFailureText(book, deviceName, limit)
    }
    val shape = RoundedCornerShape(18.dp)
    val large = LocalDensity.current.fontScale > 1.3f
    val card = Modifier.fillMaxWidth().background(Ember.colors.surface, shape).border(Ember.style.border, Ember.colors.line, shape).padding(14.dp)
    val info: @Composable RowScope.() -> Unit = {
        CatalogueCover(book.coverReference?.let { CatalogueImageModel(book.sourceId, it) }, book.title, Modifier.size(40.dp, 58.dp), showTitle = false)
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "${book.title}, $status" }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(book.title, style = Ember.type.meta.copy(fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold), color = Ember.colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(status, style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = if (failed || book.state == AcquisitionState.Done) FontWeight.Bold else FontWeight.Normal),
                color = when { Ember.style.isEink -> Ember.colors.ink; failed -> Ember.colors.error; book.state == AcquisitionState.Done -> Ember.colors.success; else -> Ember.colors.ink2 })
            ConnectorStoreLink(book, Modifier.offset(x = (-12).dp))
            if (row.canDismiss) {
                val dismissLabel = stringResource(StringRes.catalogue_a11y_dismiss, book.title)
                EmberButton(stringResource(StringRes.catalogue_dismiss), onClick = onDismiss, Modifier.offset(x = (-12).dp).semantics { contentDescription = dismissLabel },
                    style = EmberButtonStyle.Text, compact = true)
            }
            if (book.state == AcquisitionState.Downloading && total != null) EmberProgress(progress = (book.bytesSoFar.toFloat() / total).coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth().padding(top = 3.dp), height = Ember.style.detailProgressHeight)
        }
    }
    val actionButton: @Composable () -> Unit = {
    row.action?.let { action ->
        val text = stringResource(when (action) {
            DownloadAction.Cancel -> StringRes.catalogue_cancel
            DownloadAction.Retry -> StringRes.catalogue_retry
            DownloadAction.Dismiss -> StringRes.catalogue_dismiss
            DownloadAction.StartAgain -> StringRes.catalogue_start_again
            DownloadAction.SignIn -> StringRes.catalogue_sign_in
            DownloadAction.Open -> StringRes.catalogue_open
        })
        val label = stringResource(when (action) {
            DownloadAction.Cancel -> StringRes.catalogue_a11y_cancel_download_of
            DownloadAction.Retry -> StringRes.catalogue_a11y_retry
            DownloadAction.Dismiss -> StringRes.catalogue_a11y_dismiss
            DownloadAction.StartAgain -> StringRes.catalogue_a11y_start_again
            DownloadAction.SignIn -> StringRes.catalogue_sign_in_title
            DownloadAction.Open -> StringRes.catalogue_a11y_open
        }, if (action == DownloadAction.SignIn) book.catalogueName else book.title)
        EmberButton(text, onAction, Modifier.semantics { contentDescription = label },
            style = if (row.filled) EmberButtonStyle.Soft else EmberButtonStyle.Outline, compact = true)
    }
    }
    // At large text the button goes under the text, so the title and status keep their width.
    if (large) Column(card, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), content = info)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { actionButton() }
    } else Row(card, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { info(); actionButton() }
}
