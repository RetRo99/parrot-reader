package com.retro99.catalogue.ui.access

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.server.ServerAddress
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberFormSheet
import com.retro99.base.ui.compose.EmberGroupCard
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.EmberSectionHeader
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.catalogue.ui.add.headersSheetFilled
import com.retro99.catalogue.ui.add.rememberGuardedDismiss
import com.retro99.catalogue.ui.add.textSheetFilled
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.retro99.server.api.HeaderProblem
import com.retro99.server.api.LocalAddressProblem
import com.retro99.server.api.localAddressProblem
import com.retro99.server.api.ServerHeader
import com.retro99.server.api.ServerHeaders
import com.retro99.server.api.ServerType
import com.retro99.server.api.normalizeLocalAddress
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.*

/**
 * "Advanced" on a server's screen: a local address and custom headers (see ServerAccess). One section
 * for Audiobookshelf, Storyteller, KOReader sync and OPDS. The local address is hidden on the web, where
 * an https page cannot call an http address.
 */
@Composable
fun ServerAccessSection(
    type: ServerType,
    mainAddress: String,
    headers: List<ServerHeader>,
    localAddress: String?,
    enabled: Boolean,
    onSaveHeaders: (List<ServerHeader>) -> Unit,
    onSaveLocalAddress: (String?) -> Unit,
    /** True on a screen that already pads its cards (KOReader sync): plain card, no extra inset. */
    embedded: Boolean = false,
    /** Catalogue screens: the power options sit behind one Advanced row, closed until it is tapped (QA-BUG-2281). */
    collapsible: Boolean = false,
) {
    if (!ServerHeaders.supports(type)) return
    val web = isWebPlatform()
    var open by rememberSaveable { mutableStateOf(!collapsible) }
    val card: @Composable (@Composable ColumnScope.() -> Unit) -> Unit = { content ->
        if (embedded) EmberCard(contentPadding = 0.dp, content = content) else EmberGroupCard(content = content)
    }
    if (collapsible) {
        if (!embedded) Spacer(Modifier.height(22.dp))
        card {
            EmberSettingRow(
                title = stringResource(StringRes.server_access_section),
                subtitle = stringResource(if (web) StringRes.server_access_summary_web else StringRes.server_access_summary),
                onClick = { open = !open },
                enabled = enabled,
                trailing = { EmberChevron() },
            )
        }
        if (!open) return
        Spacer(Modifier.height(10.dp))
    }
    if (embedded && !collapsible) {
        Text(stringResource(StringRes.server_access_section), style = Ember.type.label, color = Ember.colors.ink2, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
    } else if (!collapsible) {
        EmberSectionHeader(stringResource(StringRes.server_access_section))
    }
    card {
        ServerAccessRows(type, mainAddress, headers, localAddress, enabled, onSaveHeaders, onSaveLocalAddress)
    }
}

/**
 * The local-address and custom-header rows with their sheets, for a card that holds more (the catalogue's Connection card,
 * where headers come first and the address is "Home Wi-Fi address", D9). Emits nothing for a type without headers.
 */
@Composable
fun ColumnScope.ServerAccessRows(
    type: ServerType,
    mainAddress: String,
    headers: List<ServerHeader>,
    localAddress: String?,
    enabled: Boolean,
    onSaveHeaders: (List<ServerHeader>) -> Unit,
    onSaveLocalAddress: (String?) -> Unit,
    homeWifi: Boolean = false,
) {
    if (!ServerHeaders.supports(type)) return
    val web = isWebPlatform()
    var dialog by remember { mutableStateOf<AccessDialog?>(null) }
    // Discard returns to the row that opened the sheet (D10).
    val localFocus = remember { FocusRequester() }
    val headersFocus = remember { FocusRequester() }
    var refocus by remember { mutableStateOf<AccessDialog?>(null) }
    LaunchedEffect(refocus, dialog) {
        val target = refocus ?: return@LaunchedEffect
        if (dialog != null) return@LaunchedEffect
        runCatching { (if (target == AccessDialog.Local) localFocus else headersFocus).requestFocus() }
        refocus = null
    }
    val localTitle = stringResource(if (homeWifi) StringRes.server_access_home_wifi_address else StringRes.server_access_local_address)
    val localRow: @Composable () -> Unit = {
        EmberSettingRow(
            title = localTitle,
            subtitle = localAddress ?: stringResource(StringRes.server_access_local_address_none),
            modifier = Modifier.focusRequester(localFocus),
            onClick = { dialog = AccessDialog.Local },
            enabled = enabled,
            trailing = { EmberChevron() },
        )
    }
    if (!web && !homeWifi) {
        localRow()
        EmberRowDivider()
    }
    EmberSettingRow(
        title = stringResource(StringRes.server_access_headers),
        subtitle = if (headers.isEmpty()) stringResource(StringRes.server_access_headers_none) else stringResource(StringRes.server_access_headers_count, headers.size),
        modifier = Modifier.focusRequester(headersFocus),
        onClick = { dialog = AccessDialog.Headers },
        enabled = enabled,
        trailing = { EmberChevron() },
    )
    if (!web && homeWifi) {
        EmberRowDivider()
        localRow()
    }
    when (dialog) {
        AccessDialog.Local -> LocalAddressDialog(localAddress, mainAddress, localTitle, onSaveLocalAddress, onDiscarded = { refocus = AccessDialog.Local }) { dialog = null }
        AccessDialog.Headers -> HeadersDialog(type, headers, web, onSaveHeaders, onDiscarded = { refocus = AccessDialog.Headers }) { dialog = null }
        null -> Unit
    }
}

private enum class AccessDialog { Local, Headers }

@Composable
private fun LocalAddressDialog(current: String?, mainAddress: String, label: String, onSave: (String?) -> Unit, onDiscarded: () -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(current.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    val invalid = stringResource(StringRes.server_access_local_address_error)
    val same = stringResource(StringRes.server_access_local_address_same)
    val notLan = stringResource(StringRes.server_access_local_address_not_lan)
    val guardedDismiss = rememberGuardedDismiss(textSheetFilled(current, value), onDiscarded, onDismiss)
    EmberFormSheet(
        title = label,
        body = stringResource(StringRes.server_access_local_address_body),
        onDismiss = guardedDismiss,
        actionLabel = stringResource(StringRes.server_detail_save),
        cancelLabel = stringResource(StringRes.general_cancel),
        onAction = {
            val typed = value.trim()
            val normalized = if (typed.isEmpty()) null else normalizeLocalAddress(typed)
            val problem = if (typed.isEmpty()) null else localAddressProblem(normalized)
            when {
                problem == LocalAddressProblem.NotAnAddress -> error = invalid
                problem == LocalAddressProblem.NotOnTheLocalNetwork -> error = notLan
                normalized != null && ServerAddress.sameServer(normalized, mainAddress) -> error = same
                else -> { onSave(normalized); onDismiss() }
            }
        },
    ) {
        EmberTextField(value = value, onValueChange = { value = it; error = null }, label = label, isError = error != null, errorText = error)
    }
}

@Composable
private fun HeadersDialog(type: ServerType, current: List<ServerHeader>, web: Boolean, onSave: (List<ServerHeader>) -> Unit, onDiscarded: () -> Unit, onDismiss: () -> Unit) {
    var list by remember { mutableStateOf(current) }
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<HeaderProblem?>(null) }
    val scroll = rememberScrollState()
    val nameInView = remember { BringIntoViewRequester() }
    val valueInView = remember { BringIntoViewRequester() }
    // The error sits under a field that may be below the fold: bring that field, with its error, into view.
    LaunchedEffect(problem) {
        when (problem) {
            null -> Unit
            HeaderProblem.ValueEmpty, HeaderProblem.ValueInvalid, HeaderProblem.ValueTooLong -> valueInView.bringIntoView()
            else -> nameInView.bringIntoView()
        }
    }
    val guardedDismiss = rememberGuardedDismiss(headersSheetFilled(current, list, name, value), onDiscarded, onDismiss)
    EmberFormSheet(
        title = stringResource(StringRes.server_access_headers_title),
        body = stringResource(StringRes.server_access_headers_body),
        onDismiss = guardedDismiss,
        actionLabel = stringResource(StringRes.server_detail_save),
        cancelLabel = stringResource(StringRes.general_cancel),
        scrollState = scroll,
        onAction = {
            // A row typed but not added is kept (or told what is wrong with it), never dropped.
            val typed = ServerHeaders.withTyped(list, name, value, type, web)
            if (typed.problem == null) { onSave(typed.headers); onDismiss() } else problem = typed.problem
        },
    ) {
        run {
                Spacer(Modifier.height(8.dp))
                list.forEach { header ->
                    val removeLabel = stringResource(StringRes.server_access_header_remove, header.name)
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(header.name, style = Ember.type.label.copy(fontSize = 15.sp), color = Ember.colors.ink)
                            Text(stringResource(StringRes.server_access_header_masked), style = Ember.type.meta, color = Ember.colors.ink2)
                        }
                        EmberButton(
                            stringResource(StringRes.server_access_header_remove_button), { list = list - header },
                            Modifier.semantics { contentDescription = removeLabel }, style = EmberButtonStyle.Outline, compact = true,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                val valueProblem = problem == HeaderProblem.ValueEmpty || problem == HeaderProblem.ValueInvalid || problem == HeaderProblem.ValueTooLong
                Column(Modifier.bringIntoViewRequester(nameInView)) {
                    EmberTextField(
                        value = name, onValueChange = { name = it; problem = null }, label = stringResource(StringRes.server_access_header_name),
                        isError = problem != null && !valueProblem, errorText = problem?.takeIf { !valueProblem }?.let { problemText(it) },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Column(Modifier.bringIntoViewRequester(valueInView)) {
                    EmberTextField(
                        value = value, onValueChange = { value = it; problem = null }, label = stringResource(StringRes.server_access_header_value),
                        isError = valueProblem, errorText = problem?.takeIf { valueProblem }?.let { problemText(it) },
                    )
                }
                Spacer(Modifier.height(8.dp))
                EmberButton(
                    stringResource(StringRes.server_access_header_add),
                    {
                        val candidate = ServerHeader(name.trim(), value.trim())
                        val found = ServerHeaders.problemWith(list, candidate, type, web)
                        if (found == null) { list = list + candidate; name = ""; value = "" } else problem = found
                    },
                    style = EmberButtonStyle.Outline, compact = true,
                )
                if (web) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(StringRes.server_access_headers_web_note), style = Ember.type.meta, color = Ember.colors.ink2)
                }
            }
    }
}

@Composable
private fun problemText(problem: HeaderProblem): String = when (problem) {
    HeaderProblem.NameEmpty -> stringResource(StringRes.server_access_problem_name_empty)
    HeaderProblem.NameInvalid -> stringResource(StringRes.server_access_problem_name_invalid)
    HeaderProblem.NameTooLong -> stringResource(StringRes.server_access_problem_name_long)
    is HeaderProblem.Reserved -> stringResource(StringRes.server_access_problem_reserved, problem.name)
    is HeaderProblem.BrowserForbidden -> stringResource(StringRes.server_access_problem_browser, problem.name)
    HeaderProblem.ValueEmpty -> stringResource(StringRes.server_access_problem_value_empty)
    HeaderProblem.ValueInvalid -> stringResource(StringRes.server_access_problem_value_invalid)
    HeaderProblem.ValueTooLong -> stringResource(StringRes.server_access_problem_value_long)
    is HeaderProblem.Duplicate -> stringResource(StringRes.server_access_problem_duplicate, problem.name)
    HeaderProblem.TooMany -> stringResource(StringRes.server_access_problem_too_many)
}
