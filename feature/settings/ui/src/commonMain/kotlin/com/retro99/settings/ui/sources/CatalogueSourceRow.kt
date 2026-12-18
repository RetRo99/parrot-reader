package com.retro99.settings.ui.sources

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.*
import com.retro99.catalogue.ui.settings.CatalogueLibraryAction
import com.retro99.catalogue.ui.settings.catalogueLibraryStatus
import com.retro99.server.api.*
import com.retro99.translations.StringRes
import resources.translations.*

fun catalogueSourceStatusLine(status: CatalogueAccessStatus): StatusLineSpec<CatalogueLibraryAction> {
    val action = catalogueLibraryStatus(status, now = 0L).action
    val state = when (action) {
        CatalogueLibraryAction.TurnOn -> SourceState.Off
        CatalogueLibraryAction.Account -> SourceState.SignedOut
        CatalogueLibraryAction.Details, CatalogueLibraryAction.Retry -> SourceState.Failed
        CatalogueLibraryAction.Browse -> SourceState.Connected
    }
    return sourceStatusLine(state, action).copy(
        headline = StatusText(when (action) {
            CatalogueLibraryAction.TurnOn -> StringRes.catalogue_status_off_title
            CatalogueLibraryAction.Account -> StringRes.catalogue_status_sign_in_needed_title
            CatalogueLibraryAction.Details -> StringRes.catalogue_status_unsupported_title
            CatalogueLibraryAction.Retry -> if (status.lastCheck.lastError == CatalogueErrorKind.ServerError) {
                StringRes.catalogue_add_error_server_trouble
            } else {
                StringRes.sources_failed
            }
            CatalogueLibraryAction.Browse -> if (status.access == ServerAccessState.Public) StringRes.catalogue_status_public else StringRes.sources_connected
        }),
        fix = if (action == CatalogueLibraryAction.Browse) null else StatusButton(StatusText(when (action) {
            CatalogueLibraryAction.TurnOn -> StringRes.catalogue_turn_on
            CatalogueLibraryAction.Account -> StringRes.catalogue_add_account_details
            CatalogueLibraryAction.Details -> StringRes.catalogue_details
            else -> StringRes.catalogue_try_again
        }), action),
    )
}

@Composable
fun CatalogueSourceRow(name: String, status: CatalogueAccessStatus, onDetails: () -> Unit) =
    SyncSourceRow(name, Icons.Outlined.Dns, catalogueSourceStatusLine(status), onDetails)
