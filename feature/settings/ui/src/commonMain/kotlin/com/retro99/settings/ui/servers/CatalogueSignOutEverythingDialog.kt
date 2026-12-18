package com.retro99.settings.ui.servers

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberDialogBody
import com.retro99.base.ui.compose.EmberDialogFocus
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.base.ui.compose.emberDialogKeyFact
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.catalogue.ui.add.catalogueDeviceName
import com.retro99.base.server.ServerType
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.*

data class BulkSignOutAccount(val name: String, val type: ServerType, val identity: String? = null)

enum class BulkSignOutProgress { Checking, Syncing, CheckFailed, SyncFailed, Synced }

@Composable
fun CatalogueSignOutEverythingDialog(
    hasCatalogue: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    deviceName: String = catalogueDeviceName(),
    accounts: List<BulkSignOutAccount> = emptyList(),
    keptIntegrations: List<String> = emptyList(),
    pending: BulkCloudPending? = BulkCloudPending(),
    progress: BulkSignOutProgress? = null,
    onSyncFirst: () -> Unit = {},
    onRetryCheck: () -> Unit = {},
) {
    val changes = pending?.changes
    val pendingCount = changes?.signOutLossCount ?: 0
    val conflicts = changes?.conflictCount ?: 0
    val busy = progress == BulkSignOutProgress.Syncing || progress == BulkSignOutProgress.Checking
    val canConfirm = pending != null && !busy && progress != BulkSignOutProgress.CheckFailed
    val requiresExplicitOverride = pendingCount > 0 || conflicts > 0
    val hasCloud = accounts.any { it.type == ServerType.ParrotCloud }
    val isWeb = isWebPlatform()
    val actions = buildList {
        if (progress == BulkSignOutProgress.CheckFailed) {
            add(EmberDialogAction(stringResource(StringRes.app_settings_try_again), EmberDialogActionStyle.Main, onClick = onRetryCheck))
        } else if (progress == BulkSignOutProgress.Checking) {
            add(EmberDialogAction(stringResource(StringRes.settings_sign_out_checking), EmberDialogActionStyle.Main, enabled = false, onClick = {}))
        } else if (requiresExplicitOverride && pending?.accountId != null) {
            val label = when (progress) {
                BulkSignOutProgress.Syncing -> StringRes.parrot_cloud_syncing
                BulkSignOutProgress.SyncFailed -> StringRes.app_settings_try_again
                else -> StringRes.parrot_cloud_sync_first
            }
            add(EmberDialogAction(stringResource(label), EmberDialogActionStyle.Main, enabled = !busy, onClick = onSyncFirst))
        }
        add(EmberDialogAction(stringResource(StringRes.general_cancel), enabled = progress != BulkSignOutProgress.Syncing, onClick = onDismiss))
        add(EmberDialogAction(
            stringResource(if (requiresExplicitOverride && progress != BulkSignOutProgress.CheckFailed) StringRes.parrot_cloud_sign_out_anyway else StringRes.server_detail_sign_out),
            EmberDialogActionStyle.Destructive,
            enabled = canConfirm,
            onClick = onConfirm,
        ))
    }
    EmberDialog(
        onDismissRequest = { if (progress != BulkSignOutProgress.Syncing) onDismiss() },
        title = stringResource(StringRes.catalogue_sign_out_everything_title),
        actions = actions,
        scrollBody = true,
        focus = if (progress == BulkSignOutProgress.CheckFailed || progress == BulkSignOutProgress.SyncFailed) {
            EmberDialogFocus.MainAction
        } else EmberDialogFocus.Title,
        focusKey = progress,
    ) {
        if (accounts.isNotEmpty()) {
            val keyFact = emberDialogKeyFact()
            val joinedAccounts = qualifiedAccountList(accounts.map { account ->
                buildAnnotatedString {
                    withStyle(keyFact) { append(account.name) }
                    if (!account.identity.isNullOrBlank()) append(" (${account.identity})")
                }
            })
            val sentence = withAnnotatedList(stringResource(StringRes.settings_sign_out_accounts, "%s", deviceName), joinedAccounts)
            val cloudOnly = if (hasCloud && LocalCloudBookStorageEnabled.current) {
                " " + stringResource(StringRes.settings_sign_out_cloud_only)
            } else ""
            EmberDialogBody(sentence + AnnotatedString(cloudOnly))
        }
        if (hasCatalogue) EmberDialogBody(stringResource(StringRes.settings_sign_out_catalogue))
        val whatStays = stringResource(if (isWeb) StringRes.settings_sign_out_what_stays_web else StringRes.settings_sign_out_what_stays)
        if (keptIntegrations.isEmpty()) {
            EmberDialogBody(whatStays)
        } else {
            val style = emberDialogKeyFact()
            val services = qualifiedAccountList(keptIntegrations.map { name -> buildAnnotatedString { withStyle(style) { append(name) } } })
            EmberDialogBody(AnnotatedString("$whatStays ") + withAnnotatedList(
                pluralStringResource(PluralRes.settings_sign_out_staying_connected, keptIntegrations.size, "%s"), services,
            ))
        }
        if (pendingCount > 0 && progress != BulkSignOutProgress.SyncFailed && progress != BulkSignOutProgress.Checking) {
            EmberMessageBox(
                stringResource(if (isWeb) StringRes.parrot_cloud_sign_out_pending_tail_web else StringRes.parrot_cloud_sign_out_pending_tail),
                title = pluralStringResource(PluralRes.parrot_cloud_sign_out_pending, pendingCount, pendingCount),
                isError = true,
            )
        }
        if (conflicts > 0) {
            EmberMessageBox(pluralStringResource(PluralRes.parrot_cloud_progress_conflicts, conflicts, conflicts), isError = true)
        }
        when (progress) {
            BulkSignOutProgress.Checking -> EmberMessageBox(stringResource(StringRes.settings_sign_out_checking))
            BulkSignOutProgress.CheckFailed -> EmberMessageBox(
                stringResource(StringRes.settings_sign_out_check_failed_detail),
                title = stringResource(StringRes.settings_sign_out_check_failed),
                isError = true,
            )
            BulkSignOutProgress.SyncFailed -> EmberMessageBox(
                stringResource(if (isWeb) StringRes.parrot_cloud_sign_out_pending_tail_web else StringRes.parrot_cloud_sign_out_pending_tail),
                title = when {
                    changes != null && changes.uploadableCount > 0 -> {
                        val remaining = changes.uploadableCount
                        pluralStringResource(PluralRes.parrot_cloud_sync_remaining_failed, remaining, remaining)
                    }
                    changes != null && changes.parkedCount > 0 -> {
                        val parked = changes.parkedCount
                        pluralStringResource(PluralRes.parrot_cloud_sync_lost_on_sign_out_unsent, parked, parked)
                    }
                    else -> stringResource(StringRes.settings_sign_out_sync_failed_plain)
                },
                isError = true,
            )
            BulkSignOutProgress.Synced -> EmberMessageBox(stringResource(StringRes.parrot_cloud_everything_synced))
            else -> Unit
        }
    }
}

@Composable
internal fun qualifiedAccountList(names: List<AnnotatedString>): AnnotatedString = buildAnnotatedString {
    val conjunction = " " + stringResource(StringRes.settings_accounts_final_separator).trim() + " "
    names.forEachIndexed { index, name ->
        if (index > 0) append(if (index == names.lastIndex) conjunction else ", ")
        append(name)
    }
}

private fun withAnnotatedList(sentence: String, names: AnnotatedString): AnnotatedString = buildAnnotatedString {
    append(sentence.substringBefore("%s"))
    append(names)
    append(sentence.substringAfter("%s"))
}
