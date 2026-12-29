package com.retro99.settings.ui.kosync

import com.retro99.catalogue.ui.access.ServerAccessSection
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.nowMillis
import com.retro99.base.ui.compose.verticalScrollOnPage
import com.retro99.base.ui.compose.CredentialFormArea
import com.retro99.base.ui.compose.CredentialInput
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberDialogBody
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberSwitchRow
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.rememberCredentialForm
import com.retro99.base.ui.compose.relativeTimeText
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.catalogue.ui.add.catalogueConnectorStoreUrl
import com.retro99.catalogue.ui.add.catalogueNeedsConnector
import com.retro99.server.api.KosyncAccount
import com.retro99.server.api.KosyncChecked
import com.retro99.server.api.KosyncProblem
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import resources.translations.general_cancel
import resources.translations.kosync_address_helper
import resources.translations.kosync_address_label
import resources.translations.kosync_auto_off_note
import resources.translations.kosync_auto_subtitle
import resources.translations.kosync_auto_title
import resources.translations.kosync_button_check
import resources.translations.kosync_button_create
import resources.translations.kosync_button_remove
import resources.translations.kosync_button_sign_in
import resources.translations.kosync_button_sign_in_again
import resources.translations.kosync_button_check_sign_in
import resources.translations.kosync_working_check
import resources.translations.kosync_connected_as
import resources.translations.kosync_http_ask_body
import resources.translations.kosync_http_ask_confirm
import resources.translations.kosync_http_ask_title
import resources.translations.kosync_problem_only_http
import resources.translations.kosync_create_body
import resources.translations.kosync_create_confirm
import resources.translations.kosync_create_title
import resources.translations.kosync_used_http_note
import resources.translations.kosync_connection_checking
import resources.translations.kosync_connection_ok
import resources.translations.kosync_connector_note
import resources.translations.kosync_error_address_invalid
import resources.translations.kosync_error_address_required
import resources.translations.kosync_error_password_required
import resources.translations.kosync_error_username_required
import resources.translations.kosync_formats_note
import resources.translations.kosync_http_note
import resources.translations.kosync_intro
import resources.translations.kosync_last_synced
import resources.translations.kosync_new_here
import resources.translations.kosync_nothing_sent
import resources.translations.kosync_password_helper
import resources.translations.kosync_problem_bad_address
import resources.translations.kosync_problem_certificate
import resources.translations.kosync_problem_closed
import resources.translations.kosync_problem_moved
import resources.translations.kosync_problem_moved_unknown
import resources.translations.kosync_problem_not_answering
import resources.translations.kosync_problem_not_answering_status
import resources.translations.kosync_problem_not_kosync
import resources.translations.kosync_problem_other
import resources.translations.kosync_problem_refused
import resources.translations.kosync_problem_saved_login
import resources.translations.kosync_problem_server_error
import resources.translations.kosync_problem_unreachable
import resources.translations.kosync_problem_user_taken
import resources.translations.kosync_problem_wrong_login
import resources.translations.kosync_remove_body
import resources.translations.kosync_remove_confirm
import resources.translations.kosync_remove_title
import resources.translations.kosync_result_answers
import resources.translations.kosync_result_only_http
import resources.translations.kosync_result_signed_in
import resources.translations.kosync_row_subtitle
import resources.translations.kosync_status_attention
import resources.translations.kosync_status_not_connected
import resources.translations.kosync_status_off
import resources.translations.kosync_status_on
import resources.translations.kosync_title
import resources.translations.kosync_working_create
import resources.translations.kosync_working_sign_in
import resources.translations.login_hide_password
import resources.translations.login_password_label
import resources.translations.login_show_password
import resources.translations.login_username_label
import resources.translations.web_server_notice_get_connector_link
import com.retro99.base.ui.compose.clipFill
import com.retro99.server.api.KosyncAccounts

/** The plain words for a problem. One place, so every screen says it the same way. */
@Composable
fun kosyncProblemText(problem: KosyncProblem): String = when (problem) {
    KosyncProblem.WrongLogin -> stringResource(StringRes.kosync_problem_wrong_login)
    KosyncProblem.SavedLoginRefused -> stringResource(StringRes.kosync_problem_saved_login)
    KosyncProblem.UserTaken -> stringResource(StringRes.kosync_problem_user_taken)
    KosyncProblem.RegistrationClosed -> stringResource(StringRes.kosync_problem_closed)
    is KosyncProblem.NotAnswering ->
        problem.status?.let { stringResource(StringRes.kosync_problem_not_answering_status, it) } ?: stringResource(StringRes.kosync_problem_not_answering)
    KosyncProblem.CertificateNotTrusted -> stringResource(StringRes.kosync_problem_certificate)
    KosyncProblem.Unreachable -> stringResource(StringRes.kosync_problem_unreachable)
    KosyncProblem.NotKosync -> stringResource(StringRes.kosync_problem_not_kosync)
    is KosyncProblem.Moved ->
        problem.address?.let { stringResource(StringRes.kosync_problem_moved, it) } ?: stringResource(StringRes.kosync_problem_moved_unknown)
    is KosyncProblem.ServerError -> stringResource(StringRes.kosync_problem_server_error, problem.status)
    KosyncProblem.Refused -> stringResource(StringRes.kosync_problem_refused)
    KosyncProblem.BadAddress -> stringResource(StringRes.kosync_problem_bad_address)
    KosyncProblem.OnlyHttp -> stringResource(StringRes.kosync_problem_only_http)
    is KosyncProblem.Other -> stringResource(StringRes.kosync_problem_other, problem.text)
}

/** The Settings row's status word, from the account. */
@Composable
fun rememberKosyncRowStatus(): KosyncRowStatus {
    val accounts: KosyncAccounts = koinInject()
    val account by remember(accounts) { accounts.observeAccount() }.collectAsState(null)
    return kosyncRowStatus(account)
}

/** Settings → Library & sync: "KOReader sync" with its status in words. */
@Composable
fun KosyncSettingsRow(status: KosyncRowStatus, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    EmberSettingRow(
        title = stringResource(StringRes.kosync_title),
        subtitle = stringResource(StringRes.kosync_row_subtitle),
        icon = Icons.Outlined.Sync,
        onClick = onClick,
        modifier = modifier,
        trailing = {
            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                when (status) {
                    KosyncRowStatus.NeedsAttention -> Text(stringResource(StringRes.kosync_status_attention), color = colors.destructive, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    KosyncRowStatus.On -> Text(stringResource(StringRes.kosync_status_on), color = colors.success, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    KosyncRowStatus.Off -> Text(stringResource(StringRes.kosync_status_off), color = colors.ink2, fontSize = 14.sp)
                    KosyncRowStatus.NotConnected -> Text(stringResource(StringRes.kosync_status_not_connected), color = colors.ink2, fontSize = 14.sp)
                }
                EmberChevron()
            }
        },
    )
}

@Composable
fun KosyncSettingsScreen(onBack: () -> Unit, modifier: Modifier = Modifier, showTitle: Boolean = true) {
    val viewModel: KosyncSettingsViewModel = koinViewModel()
    val state by viewModel.viewState.collectAsState()
    KosyncSettingsContent(
        state = state,
        web = isWebPlatform(),
        nowMillis = nowMillis(),
        onIntent = viewModel::onIntent,
        onBack = onBack,
        connectorUrl = catalogueConnectorStoreUrl(),
        modifier = modifier,
        showTitle = showTitle,
    )
}

/** The screen for a given state. [connectorUrl]: where to get Parrot Connector in this browser, null elsewhere. */
@Composable
fun KosyncSettingsContent(
    state: KosyncSettingsViewState,
    web: Boolean,
    nowMillis: Long,
    onIntent: (KosyncSettingsIntent) -> Unit,
    onBack: () -> Unit,
    connectorUrl: String?,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
) {
    Column(modifier.fillMaxSize().background(Ember.colors.bg)) {
        // The same top bar and 720 column as Settings' other sub-screens (Readwise).
        if (showTitle) EmberTopBar(
            title = stringResource(StringRes.kosync_title),
            onBack = onBack,
            modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 720.dp),
            horizontalPadding = if (Ember.dense) 12.dp else 8.dp,
            titleStartPadding = if (Ember.dense) 4.dp else 0.dp,
        )
        val account = state.account
        if (account == null) {
            FormPage(state, web, connectorUrl, onIntent)
        } else {
            Box(Modifier.weight(1f).fillMaxWidth().verticalScrollOnPage(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) { AccountContent(state, account, web, connectorUrl, nowMillis, onIntent) }
            }
        }
    }
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Ember.colors.ink2,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        modifier = modifier.fillMaxWidth().clipFill(Ember.colors.surfaceSelected, RoundedCornerShape(16.dp)).padding(16.dp),
    )
}

@Composable
private fun Help() {
    Text(
        stringResource(StringRes.kosync_formats_note),
        style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 20.sp),
        color = Ember.colors.ink2,
    )
}

/** A problem, in an error box; on the web a no-connection one also says what Parrot Connector is for. */
@Composable
private fun ProblemBox(problem: KosyncProblem, web: Boolean, connectorUrl: String?) {
    val uri = LocalUriHandler.current
    EmberMessageBox(message = kosyncProblemText(problem), isError = true)
    if (needsConnector(problem, web, connectorInstalled = !catalogueNeedsConnector())) {
        Note(stringResource(StringRes.kosync_connector_note))
        if (connectorUrl != null) {
            EmberButton(
                stringResource(StringRes.web_server_notice_get_connector_link),
                onClick = { runCatching { uri.openUri(connectorUrl) } },
                style = EmberButtonStyle.Outline,
                compact = true,
            )
        }
    }
}

@Composable
private fun FieldErrorText(error: KosyncFieldError?, required: Int): String? = when (error) {
    null -> null
    KosyncFieldError.BadAddress -> stringResource(StringRes.kosync_error_address_invalid)
    KosyncFieldError.Required -> when (required) {
        0 -> stringResource(StringRes.kosync_error_address_required)
        1 -> stringResource(StringRes.kosync_error_username_required)
        else -> stringResource(StringRes.kosync_error_password_required)
    }
}

/** The form with its one button pinned under the scrolling fields, so it is always in view. */
@Composable
private fun ColumnScope.FormPage(state: KosyncSettingsViewState, web: Boolean, connectorUrl: String?, onIntent: (KosyncSettingsIntent) -> Unit) {
    val busy = state.action != null
    val form = rememberCredentialForm(
        username = state.username,
        onUsernameChange = { onIntent(KosyncSettingsIntent.OnUsernameChanged(it)) },
        password = state.password,
        onPasswordChange = { onIntent(KosyncSettingsIntent.OnPasswordChanged(it)) },
        onSubmit = { if (state.canSignIn) onIntent(KosyncSettingsIntent.OnSignInClicked) },
    )
    Box(Modifier.weight(1f).fillMaxWidth().verticalScrollOnPage(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) { FormContent(state, form, web, connectorUrl, onIntent) }
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        // Check and sign in: the check is part of signing in; a failure shows under its field and nothing is saved.
        EmberButton(
            stringResource(if (state.action == KosyncAction.SigningIn) StringRes.kosync_working_check else StringRes.kosync_button_check_sign_in),
            onClick = { form.submit() },
            enabled = state.canSignIn && !busy,
            loading = state.action == KosyncAction.SigningIn,
            modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().heightIn(min = 52.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun FormContent(
    state: KosyncSettingsViewState,
    form: com.retro99.base.ui.compose.CredentialForm,
    web: Boolean,
    connectorUrl: String?,
    onIntent: (KosyncSettingsIntent) -> Unit,
) {
    val busy = state.action != null
    Text(
        stringResource(StringRes.kosync_intro),
        style = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 24.sp),
        color = Ember.colors.ink2,
    )
    val problem = state.problem
    fun reasonFor(field: KosyncFormField) = problem?.takeIf { kosyncProblemField(it) == field && it != KosyncProblem.OnlyHttp }
    EmberTextField(
        value = state.address,
        onValueChange = { onIntent(KosyncSettingsIntent.OnAddressChanged(it)) },
        label = stringResource(StringRes.kosync_address_label),
        enabled = !busy,
        errorText = FieldErrorText(state.addressError, 0) ?: reasonFor(KosyncFormField.Address)?.let { kosyncProblemText(it) },
        isError = state.addressError != null || reasonFor(KosyncFormField.Address) != null,
        // One line under the field: the http warning, or nothing.
        helperText = if (state.usedHttp) stringResource(StringRes.kosync_used_http_note) else if (state.insecure) stringResource(StringRes.kosync_http_note) else null,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
    )
    CredentialFormArea(form, spacing = 16.dp) {
        EmberTextField(
            value = state.username,
            onValueChange = { onIntent(KosyncSettingsIntent.OnUsernameChanged(it)) },
            label = stringResource(StringRes.login_username_label),
            enabled = !busy,
            isError = state.usernameError != null || reasonFor(KosyncFormField.Username) != null,
            errorText = FieldErrorText(state.usernameError, 1) ?: reasonFor(KosyncFormField.Username)?.let { kosyncProblemText(it) },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            webInput = CredentialInput.Username,
        )
        PasswordField(state, busy, onIntent, reason = reasonFor(KosyncFormField.Password)?.let { kosyncProblemText(it) }, webInput = true)
    }
    // A server behind a login proxy can be added: the headers go with the test and the sign-in.
    ServerAccessSection(
        type = com.retro99.server.api.ServerType.Kosync,
        mainAddress = state.address,
        headers = state.headers,
        localAddress = state.localAddress,
        enabled = !busy,
        embedded = true,
        onSaveHeaders = { onIntent(KosyncSettingsIntent.OnFormAccessChanged(it, state.localAddress)) },
        onSaveLocalAddress = { onIntent(KosyncSettingsIntent.OnFormAccessChanged(state.headers, it)) },
    )
    // Only the web's "get Parrot Connector" help is left outside the fields; every reason is under its field.
    if (needsConnector(problem, web, connectorInstalled = !catalogueNeedsConnector())) {
        val uri = LocalUriHandler.current
        Note(stringResource(StringRes.kosync_connector_note))
        if (connectorUrl != null) {
            EmberButton(
                stringResource(StringRes.web_server_notice_get_connector_link),
                onClick = { runCatching { uri.openUri(connectorUrl) } },
                style = EmberButtonStyle.Outline,
                compact = true,
            )
        }
    }
    if (state.canCreateAccount) {
        Text(stringResource(StringRes.kosync_new_here), style = Ember.type.meta, color = Ember.colors.ink2)
        EmberButton(
            stringResource(if (state.action == KosyncAction.CreatingAccount) StringRes.kosync_working_create else StringRes.kosync_button_create),
            onClick = { onIntent(KosyncSettingsIntent.OnCreateAccountClicked) },
            enabled = !busy,
            loading = state.action == KosyncAction.CreatingAccount,
            style = EmberButtonStyle.Outline,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
    }
    Help()
    if (state.askHttp != null) {
        EmberDialog(
            onDismissRequest = { onIntent(KosyncSettingsIntent.OnHttpDeclined) },
            title = stringResource(StringRes.kosync_http_ask_title),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.general_cancel)) { onIntent(KosyncSettingsIntent.OnHttpDeclined) },
                EmberDialogAction(stringResource(StringRes.kosync_http_ask_confirm)) { onIntent(KosyncSettingsIntent.OnHttpAccepted) },
            ),
        ) {
            EmberDialogBody(stringResource(StringRes.kosync_http_ask_body))
        }
    }
    if (state.confirmCreate) {
        EmberDialog(
            onDismissRequest = { onIntent(KosyncSettingsIntent.OnCreateDismissed) },
            title = stringResource(StringRes.kosync_create_title, state.createAddress),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.general_cancel)) { onIntent(KosyncSettingsIntent.OnCreateDismissed) },
                EmberDialogAction(stringResource(StringRes.kosync_create_confirm)) { onIntent(KosyncSettingsIntent.OnCreateConfirmed) },
            ),
        ) {
            EmberDialogBody(stringResource(StringRes.kosync_create_body, state.username))
        }
    }
}

@Composable
private fun PasswordField(state: KosyncSettingsViewState, busy: Boolean, onIntent: (KosyncSettingsIntent) -> Unit, reason: String? = null, webInput: Boolean) {
    var visible by remember { mutableStateOf(false) }
    val toggle = stringResource(if (visible) StringRes.login_hide_password else StringRes.login_show_password)
    EmberTextField(
        value = state.password,
        onValueChange = { onIntent(KosyncSettingsIntent.OnPasswordChanged(it)) },
        label = stringResource(StringRes.login_password_label),
        enabled = !busy,
        isError = state.passwordError != null || reason != null,
        errorText = FieldErrorText(state.passwordError, 2) ?: reason,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        webInput = if (webInput) CredentialInput.Password else null,
        trailing = {
            IconButton(onClick = { visible = !visible }, modifier = Modifier.size(48.dp)) {
                Icon(if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, toggle, tint = Ember.colors.ink2)
            }
        },
    )
}

@Composable
private fun AccountContent(
    state: KosyncSettingsViewState,
    account: KosyncAccount,
    web: Boolean,
    connectorUrl: String?,
    nowMillis: Long,
    onIntent: (KosyncSettingsIntent) -> Unit,
) {
    val colors = Ember.colors
    EmberCard {
        Text(stringResource(StringRes.kosync_connected_as, account.username), color = colors.success, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Text(account.address, style = Ember.type.meta, color = colors.ink2)
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = colors.line)
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            when (val connection = state.connection) {
                KosyncConnection.Unknown -> Unit
                KosyncConnection.Checking -> Text(stringResource(StringRes.kosync_connection_checking), style = Ember.type.meta, color = colors.ink2)
                KosyncConnection.Ok -> Text(stringResource(StringRes.kosync_connection_ok), style = Ember.type.meta, color = colors.ink2)
                is KosyncConnection.Problem -> Text(kosyncProblemText(connection.problem), color = colors.destructive, fontSize = 14.sp, lineHeight = 20.sp)
            }
            Text(
                account.lastExchangeAt?.let { stringResource(StringRes.kosync_last_synced, relativeTimeText(it, nowMillis)) } ?: stringResource(StringRes.kosync_nothing_sent),
                style = Ember.type.meta,
                color = colors.ink2,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
    if (state.usedHttp) Note(stringResource(StringRes.kosync_used_http_note))
    val trouble = state.troubleShown
    if (trouble != null && state.connection !is KosyncConnection.Problem) ProblemBox(trouble, web, connectorUrl)
    else if (state.connection is KosyncConnection.Problem && needsConnector(state.connection.problem, web, connectorInstalled = !catalogueNeedsConnector())) ProblemBox(state.connection.problem, web, connectorUrl)
    if (state.offersSignInAgain) SignInAgain(state, onIntent)
    EmberCard(contentPadding = 0.dp) {
        EmberSwitchRow(
            title = stringResource(StringRes.kosync_auto_title),
            subtitle = stringResource(StringRes.kosync_auto_subtitle),
            checked = account.autoSync,
            onCheckedChange = { onIntent(KosyncSettingsIntent.OnAutoSyncToggled(it)) },
            icon = Icons.Outlined.Sync,
        )
    }
    if (!account.autoSync) Note(stringResource(StringRes.kosync_auto_off_note))
    ServerAccessSection(
        type = com.retro99.server.api.ServerType.Kosync,
        mainAddress = account.address,
        headers = account.headers,
        localAddress = account.localAddress,
        enabled = true,
        embedded = true,
        onSaveHeaders = { onIntent(KosyncSettingsIntent.OnSaveAccess(it, account.localAddress)) },
        onSaveLocalAddress = { onIntent(KosyncSettingsIntent.OnSaveAccess(account.headers, it)) },
    )
    EmberButton(
        stringResource(StringRes.kosync_button_check),
        onClick = { onIntent(KosyncSettingsIntent.OnCheckConnectionClicked) },
        enabled = state.connection != KosyncConnection.Checking,
        style = EmberButtonStyle.Outline,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    )
    Help()
    EmberButton(
        stringResource(StringRes.kosync_button_remove),
        onClick = { onIntent(KosyncSettingsIntent.OnRemoveClicked) },
        style = EmberButtonStyle.Outline,
        destructive = true,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    )
    if (state.confirmRemove) {
        EmberDialog(
            onDismissRequest = { onIntent(KosyncSettingsIntent.OnRemoveDismissed) },
            title = stringResource(StringRes.kosync_remove_title),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.general_cancel)) { onIntent(KosyncSettingsIntent.OnRemoveDismissed) },
                EmberDialogAction(stringResource(StringRes.kosync_remove_confirm), EmberDialogActionStyle.Destructive) { onIntent(KosyncSettingsIntent.OnRemoveConfirmed) },
            ),
        ) {
            EmberDialogBody(stringResource(StringRes.kosync_remove_body))
        }
    }
}

@Composable
private fun SignInAgain(state: KosyncSettingsViewState, onIntent: (KosyncSettingsIntent) -> Unit) {
    val busy = state.action != null
    if (!state.signingInAgain) {
        EmberButton(
            stringResource(StringRes.kosync_button_sign_in_again),
            onClick = { onIntent(KosyncSettingsIntent.OnSignInAgainClicked) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
        return
    }
    PasswordField(state, busy, onIntent, reason = state.problem?.let { kosyncProblemText(it) }, webInput = false)
    EmberButton(
        stringResource(if (state.action == KosyncAction.SigningIn) StringRes.kosync_working_sign_in else StringRes.kosync_button_sign_in),
        onClick = { onIntent(KosyncSettingsIntent.OnSignInClicked) },
        enabled = !busy,
        loading = state.action == KosyncAction.SigningIn,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    )
    EmberButton(
        stringResource(StringRes.general_cancel),
        onClick = { onIntent(KosyncSettingsIntent.OnSignInAgainCancelled) },
        style = EmberButtonStyle.Text,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    )
}
