package com.retro99.cloudaccount.ui

import androidx.compose.material3.ScaffoldDefaults
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.base.formatByteSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.progressSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.verticalScrollOnPage
import com.retro99.base.ui.compose.maskedSecret
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberColors
import androidx.compose.ui.graphics.Color
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.base.ui.compose.CredentialFormArea
import com.retro99.base.ui.compose.CredentialInput
import com.retro99.base.ui.compose.CredentialInputs
import com.retro99.base.ui.compose.LocalCredentialInputs
import com.retro99.base.ui.compose.rememberCredentialForm
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.CloudPendingChangeKind
import com.retro99.cloudaccount.domain.CloudPendingChanges
import com.retro99.cloudaccount.domain.SignOutLibraryPreview
import com.retro99.sync.domain.SyncStatus
import com.retro99.sync.domain.SyncPhase
import com.retro99.translations.PluralRes
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.translations.StringRes
import androidx.compose.ui.platform.LocalUriHandler
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import resources.translations.*
import kotlin.time.Clock
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.CalendarDateLabel
import com.retro99.base.calendarDateLabel
import com.retro99.base.formatRecentDate
import com.retro99.base.formatTimeOfDay
import kotlin.time.Instant

@Composable
fun CloudAccountScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialCreateAccount: Boolean = false,
    onAuthenticated: (() -> Unit)? = null,
    /** Opens the auto-backup confirmation, the upload consent, once the account has loaded. */
    initialAutoBackupConsent: Boolean = false,
    onInitialAutoBackupConsentShown: () -> Unit = {},
    /** Opens the sign-out confirmation, with its Sync first for waiting changes, once signed in (server detail's Sign out). */
    initialSignOut: Boolean = false,
    onInitialSignOutShown: () -> Unit = {},
    /** False in wide web Settings' pane, which draws the heading and the way back itself. */
    showTitle: Boolean = true,
    /** Opens the prepared-audio list from the storage card; null keeps that row plain text. */
    onOpenPreparedAudio: (() -> Unit)? = null,
    viewModel: CloudAccountViewModel = koinViewModel { parametersOf(onBack) },
) {
    BaseScreen(modifier = modifier, viewModel = viewModel) { state, dispatch ->
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onScreenResumed() }
        LaunchedEffect(initialCreateAccount) {
            if (initialCreateAccount) dispatch(CloudAccountIntent.OnSwitchToCreateAccountClicked)
        }
        LaunchedEffect(initialAutoBackupConsent, state.profileLink != null, state.isLoading) {
            if (initialAutoBackupConsent && state.profileLink != null && !state.isLoading) {
                // Asks for the switch to go on, which is what shows the consent; it does
                // nothing if auto-backup is already on.
                dispatch(CloudAccountIntent.OnAutoBackupToggled(true))
                onInitialAutoBackupConsentShown()
            }
        }
        val syncRunning = state.syncStatus is SyncStatus.Running
        LaunchedEffect(initialSignOut, state.authState is CloudAuthState.SignedIn, state.isLoading, syncRunning) {
            // The view model ignores the request while a sync runs, so keep it until it can be acted on.
            if (initialSignOut && state.authState is CloudAuthState.SignedIn && !state.isLoading && !syncRunning) {
                dispatch(CloudAccountIntent.OnSignOutClicked)
                onInitialSignOutShown()
            }
        }
        LaunchedEffect(state.authState, state.profileLink, state.isLoading) {
            val signedIn = state.authState as? CloudAuthState.SignedIn
            if (signedIn != null && !state.isLoading && state.profileLink?.cloudUserId == signedIn.account.id) {
                onAuthenticated?.invoke()
            }
        }
        CloudAccountScreenContent(state, viewModel.emailState, viewModel.passwordState, dispatch, showTitle, viewModel.resetEmailState, onOpenPreparedAudio)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CloudAccountScreenContent(
    state: CloudAccountViewState,
    emailState: TextFieldState,
    passwordState: TextFieldState,
    dispatch: IntentDispatcher<CloudAccountIntent>,
    showTitle: Boolean = true,
    resetEmailState: TextFieldState = remember { TextFieldState() },
    onOpenPreparedAudio: (() -> Unit)? = null,
) {
    val colors = Ember.colors
    CloudAccountConfirmations(state, dispatch)
    state.passwordReset?.let { dialog ->
        PasswordResetDialog(
            dialog = dialog,
            emailState = resetEmailState,
            onSend = { dispatch(CloudAccountIntent.OnPasswordResetSendClicked) },
            onDismiss = { dispatch(CloudAccountIntent.OnPasswordResetDismissed) },
        )
    }
    // Wide: the scrolling area stays full width, its content (and the header) centred at the reading-column width.
    val row = if (LocalWindowWidthClass.current != WindowWidthClass.Compact) Modifier.centredMaxWidth(contentMaxWidth) else Modifier
    Scaffold(
        containerColor = colors.bg,
        contentColor = colors.ink,
        // Without the bar, Scaffold's own top inset applies, as it did when the bar slot was empty.
        contentWindowInsets = if (showTitle) ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
            else ScaffoldDefaults.contentWindowInsets,
    ) { padding ->
        // The top bar is drawn in the content, first, not as Scaffold's topBar slot: Scaffold composes that slot after the content, so Tab reached the body before Back (QA-BUG-1066).
        // Scaffold's content padding no longer holds the bar's height; the body takes the other insets as before.
        Column(Modifier.fillMaxSize()) {
        // The settings heading follows the content column and uses the shared title inset.
        if (showTitle) EmberTopBar(
            title = stringResource(StringRes.cloud_account_title),
            onBack = { dispatch(CloudAccountIntent.OnBackClicked) },
            modifier = Modifier.then(row),
        )
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(padding).imePadding().verticalScrollOnPage()
                .then(row)
                // 20, as Settings' other cards (EmberGroupCard), so the edges line up with theirs.
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val auth = state.authState) {
                CloudAuthState.RestoringSession -> CloudText(stringResource(StringRes.parrot_cloud_restoring))
                is CloudAuthState.SignedIn -> ParrotCloudConnectedContent(auth.account, state, dispatch, onOpenPreparedAudio)
                else -> ParrotCloudSignedOutContent(state, emailState, passwordState, dispatch)
            }
        }
        }
    }
}

@Composable
private fun ParrotCloudSignedOutContent(
    state: CloudAccountViewState,
    emailState: TextFieldState,
    passwordState: TextFieldState,
    dispatch: IntentDispatcher<CloudAccountIntent>,
) {
    val create = state.mode == CloudAccountMode.CreateAccount
    val emailLabel = stringResource(StringRes.cloud_account_email_label)
    val passwordLabel = stringResource(StringRes.cloud_account_password_label)
    val emailError = when {
        state.showEmailValidationError -> stringResource(StringRes.cloud_account_email_invalid)
        state.error == CloudAccountError.EmailAlreadyRegistered -> stringResource(StringRes.parrot_cloud_email_registered)
        else -> null
    }
    val passwordError = when (state.error) {
        CloudAccountError.InvalidCredentials -> stringResource(StringRes.parrot_cloud_credentials_error)
        CloudAccountError.WeakPassword -> stringResource(StringRes.parrot_cloud_weak_password)
        else -> null
    }
    // The web gives these two fields to the browser's password manager as a real form.
    val credentialForm = rememberCredentialForm(
        username = emailState.text.toString(),
        onUsernameChange = { emailState.setTextAndPlaceCursorAtEnd(it) },
        password = passwordState.text.toString(),
        onPasswordChange = { passwordState.setTextAndPlaceCursorAtEnd(it) },
        onSubmit = { dispatch(CloudAccountIntent.OnSubmitClicked) },
        newPassword = create,
        emailUsername = true,
    )
    val screenCopy = cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform())
    EmberCard(contentPadding = 16.dp) {
        screenCopy.booksBenefit?.let { booksBenefit ->
            Benefit(stringResource(booksBenefit))
            Spacer(Modifier.height(10.dp))
        }
        Benefit(stringResource(StringRes.parrot_cloud_benefit_progress))
        screenCopy.storageBenefit?.let { storageBenefit ->
            Spacer(Modifier.height(10.dp))
            Benefit(stringResource(storageBenefit))
        }
    }
    CloudText(stringResource(StringRes.parrot_cloud_free), secondary = true)
    Spacer(Modifier.height(2.dp))
    when (val auth = state.authState) {
        is CloudAuthState.AwaitingEmailVerification -> EmberMessageBox(stringResource(StringRes.cloud_account_verification_message, auth.email))
        is CloudAuthState.ReauthenticationRequired -> EmberMessageBox(stringResource(StringRes.cloud_account_reauthentication_required))
        is CloudAuthState.RefreshUnavailable -> EmberMessageBox(stringResource(StringRes.cloud_account_refresh_unavailable))
        else -> Unit
    }
    CredentialFormArea(credentialForm, spacing = 12.dp) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        EmberSectionLabel(emailLabel)
        val credentialInputs = LocalCredentialInputs.current
        if (credentialInputs != null) WebCloudField(
            inputs = credentialInputs,
            state = emailState,
            input = CredentialInput.Username,
            label = emailLabel,
            enabled = !state.isLoading,
            isError = emailError != null,
            modifier = Modifier.fillMaxWidth().cloudFieldHeight().cloudFieldOutline(emailError != null),
            placeholder = stringResource(StringRes.parrot_cloud_email_placeholder),
            onFocusChanged = { dispatch(CloudAccountIntent.OnEmailFocusChanged(it)) },
        ) else OutlinedTextField(
            state = emailState,
            enabled = !state.isLoading,
            isError = emailError != null,
            shape = RoundedCornerShape(16.dp),
            colors = cloudFieldColors(),
            textStyle = Ember.type.meta.copy(fontSize = 15.sp),
            placeholder = { CloudText(stringResource(StringRes.parrot_cloud_email_placeholder), secondary = true) },
            modifier = Modifier.noSessionReplay().fillMaxWidth().cloudFieldHeight().cloudFieldOutline(emailError != null)
                .onFocusChanged { dispatch(CloudAccountIntent.OnEmailFocusChanged(it.isFocused)) }
                .semantics {
                    contentDescription = emailLabel
                    emailError?.let { error(it) }
                },
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next, autoCorrectEnabled = false),
        )
        emailError?.let { CloudText(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, error = true) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            EmberSectionLabel(passwordLabel, Modifier.weight(1f))
            if (!create) EmberButton(stringResource(StringRes.parrot_cloud_forgot_password), { dispatch(CloudAccountIntent.OnForgotPasswordClicked) },
                style = EmberButtonStyle.Text, enabled = !state.isLoading)
        }
        var visible by remember { mutableStateOf(false) }
        // The eye sits beside the field, not inside it: on the web a control inside a text field
        // leaves the browser's focus in the field's input, so Tab went back to the field (09-cloud.md).
        Box(contentAlignment = Alignment.CenterEnd) {
            val credentialInputs = LocalCredentialInputs.current
            if (credentialInputs != null) WebCloudField(
                inputs = credentialInputs,
                state = passwordState,
                input = CredentialInput.Password,
                label = passwordLabel,
                enabled = !state.isLoading,
                isError = passwordError != null,
                modifier = Modifier.fillMaxWidth().cloudFieldHeight().cloudFieldOutline(passwordError != null),
                passwordVisible = visible,
                trailingIcon = { Spacer(Modifier.size(48.dp)) },
            ) else OutlinedSecureTextField(
                state = passwordState,
                enabled = !state.isLoading,
                isError = passwordError != null,
                shape = RoundedCornerShape(16.dp),
                colors = cloudFieldColors(),
                textStyle = Ember.type.meta.copy(fontSize = 15.sp),
                modifier = Modifier.fillMaxWidth().cloudFieldHeight().cloudFieldOutline(passwordError != null).maskedSecret(passwordState, hidden = !visible).semantics {
                    contentDescription = passwordLabel
                    passwordError?.let { error(it) }
                },
                textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                // Enter submits; the ViewModel ignores it while the form is not valid.
                onKeyboardAction = { dispatch(CloudAccountIntent.OnSubmitClicked) },
                // Keeps the text clear of the eye.
                trailingIcon = { Spacer(Modifier.size(48.dp)) },
            )
            IconButton(
                onClick = {
                    visible = !visible
                    dispatch(CloudAccountIntent.OnPasswordVisibilityChanged(visible))
                },
                modifier = Modifier.padding(end = 4.dp),
            ) {
                Icon(
                    if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    stringResource(if (visible) StringRes.login_hide_password else StringRes.login_show_password),
                    tint = Ember.colors.ink2,
                )
            }
        }
        passwordError?.let { CloudText(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, error = true) }
        if (create) CloudText(stringResource(StringRes.parrot_cloud_password_helper), secondary = true)
    }
    }
    if (create) {
        ConsentRow(
            cloudTermsAcceptanceText(stringResource(cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform()).termsCheckbox)),
            state.tosAccepted,
            !state.isLoading,
        ) {
            dispatch(CloudAccountIntent.OnTosAcceptedChanged(it))
        }
    }
    if (state.error != null && emailError == null && passwordError == null) {
        // Trying again at once does not help while sign-up is closed.
        if (state.error == CloudAccountError.SignUpClosed) EmberMessageBox(accountErrorMessage(state.error), isError = true)
        else EmberMessageBox(accountErrorMessage(state.error), isError = true) {
            EmberButton(stringResource(StringRes.parrot_cloud_try_again), { credentialForm.submit() },
                style = EmberButtonStyle.Text, enabled = state.isSubmitEnabled)
        }
    }
    EmberButton(
        text = stringResource(if (state.isLoading) {
            if (create) StringRes.parrot_cloud_creating else StringRes.parrot_cloud_signing_in
        } else if (create) StringRes.cloud_account_create_account else StringRes.cloud_account_sign_in),
        // Through the form, so a password manager sees the submit (elsewhere it is OnSubmitClicked).
        onClick = { credentialForm.submit() },
        // The label turns into "Signing in…" / "Creating…" in place: announce it.
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        enabled = state.isSubmitEnabled,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CloudDivider(Modifier.weight(1f))
        CloudText(stringResource(StringRes.parrot_cloud_or), secondary = true)
        CloudDivider(Modifier.weight(1f))
    }
    EmberButton(stringResource(StringRes.parrot_cloud_google), { dispatch(CloudAccountIntent.OnGoogleSignInClicked) }, Modifier.fillMaxWidth(),
        style = EmberButtonStyle.Outline, enabled = !state.isLoading, icon = GoogleMark)
    val modeHint = stringResource(if (create) StringRes.parrot_cloud_existing_account else StringRes.parrot_cloud_new_account)
    val modeAction = stringResource(if (create) StringRes.cloud_account_sign_in else StringRes.parrot_cloud_create_link)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text(modeHint, Modifier.weight(1f, fill = false), color = Ember.colors.ink2, style = Ember.type.meta.copy(fontSize = 15.sp), textAlign = TextAlign.Center)
        EmberButton(
            modeAction,
            { dispatch(if (create) CloudAccountIntent.OnSwitchToSignInClicked else CloudAccountIntent.OnSwitchToCreateAccountClicked) },
            style = EmberButtonStyle.Text,
            enabled = !state.isLoading,
        )
    }
}

@Composable
private fun Benefit(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("✓", Modifier.noSessionReplay().clearAndSetSemantics {}, color = Ember.colors.accentText, style = Ember.type.meta.copy(fontSize = 18.sp))
        CloudText(text)
    }
}

@Composable
private fun ParrotCloudConnectedContent(
    account: CloudAccount,
    state: CloudAccountViewState,
    dispatch: IntentDispatcher<CloudAccountIntent>,
    onOpenPreparedAudio: (() -> Unit)?,
) {
    ParrotCloudAccountCard(account, state)
    ParrotCloudSyncCard(state, dispatch)
    if (state.pendingChanges.failedUploadCount > 0) {
        EmberMessageBox(pluralStringResource(PluralRes.parrot_cloud_uploads_failed, state.pendingChanges.failedUploadCount, state.pendingChanges.failedUploadCount), isError = true)
    }
    if (state.pendingChanges.refusedForGoodCount > 0) {
        EmberMessageBox(stringResource(StringRes.parrot_cloud_changes_refused), isError = true)
    }
    if (state.pendingChanges.localOnlyInkCount > 0) {
        EmberMessageBox(pluralStringResource(PluralRes.parrot_cloud_pen_ink_local_only, state.pendingChanges.localOnlyInkCount, state.pendingChanges.localOnlyInkCount), isError = true)
    }
    if (state.pendingChanges.conflictCount > 0) {
        EmberMessageBox(pluralStringResource(PluralRes.parrot_cloud_progress_conflicts, state.pendingChanges.conflictCount, state.pendingChanges.conflictCount), isError = true) {
            ConflictBookTitles(state.pendingChanges.conflictBookTitles)
        }
    }
    if (cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform()).showStorage) {
        ParrotCloudStorageCard(state, onOpenPreparedAudio)
    }
    ParrotCloudSettingsCard(state, dispatch)
    state.error?.let { EmberMessageBox(accountErrorMessage(it), isError = true) }
    EmberButton(
        stringResource(StringRes.parrot_cloud_delete_link),
        { dispatch(CloudAccountIntent.OnDeleteAccountClicked) },
        Modifier.fillMaxWidth().padding(top = 12.dp),
        style = EmberButtonStyle.Text,
        enabled = !state.isLoading,
        destructive = true,
    )
}

@Composable
private fun ParrotCloudAccountCard(account: CloudAccount, state: CloudAccountViewState) {
    val email = account.email ?: stringResource(StringRes.parrot_cloud_connected_account)
    EmberCard(contentPadding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(48.dp).noSessionReplay().clearAndSetSemantics {}.clipFill(if (Ember.style.isEink) Ember.colors.surface else Ember.colors.navActive, CircleShape)
                    .then(if (Ember.style.isEink) Modifier.border(2.dp, Ember.colors.line, CircleShape) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(email.take(1).uppercase(), style = Ember.type.cardTitle, color = Ember.colors.accentText)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(email, style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), color = Ember.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform()).showStorage) {
                    state.storageUsage?.let {
                        CloudText(stringResource(StringRes.parrot_cloud_account_storage, formatByteSize(it.quotaBytes)), secondary = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun ParrotCloudSyncCard(state: CloudAccountViewState, dispatch: IntentDispatcher<CloudAccountIntent>) {
    val status = state.syncStatus
    val failed = status is SyncStatus.Offline || status is SyncStatus.Failed
    // Retrying cannot lift a suspension, so the button stays "Sync now" (for after it is lifted), not "Try again".
    val suspended = status is SyncStatus.Failed && syncFailureKind(status.error) == SyncFailureKind.AccountSuspended
    val synced = isCloudAccountSynced(state.profileLink?.syncEnabled == true, state.lastSuccessfulSyncAt, status, state.pendingChanges)
    val bookStorage = LocalCloudBookStorageEnabled.current
    val copy = cloudScreenCopy(bookStorage, isWebPlatform())
    val waiting = state.pendingChanges.uploadableCount
    val title = if (showsWaitingTitle(status, waiting)) pluralStringResource(PluralRes.parrot_cloud_changes_waiting, waiting, waiting) else stringResource(when {
        status is SyncStatus.Running -> StringRes.parrot_cloud_syncing
        failed -> StringRes.parrot_cloud_cant_sync
        synced -> StringRes.parrot_cloud_all_synced
        state.profileLink == null -> StringRes.cloud_account_link_pending
        state.profileLink.syncEnabled.not() -> copy.syncNotEnabled
        else -> StringRes.parrot_cloud_ready_to_sync
    })
    val time = lastSyncLabel(state.lastSuccessfulSyncAt)
    EmberCard(contentPadding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CloudText(title, bold = true, error = failed, success = synced)
                if (status is SyncStatus.Running) {
                    val totalItems = status.totalItems
                    if (totalItems != null) {
                        val progressLabel = syncProgressPlural(status.phase, bookStorage)
                        CloudText(pluralStringResource(progressLabel, totalItems, status.completedItems, totalItems), secondary = true)
                    } else if (status.completedItems > 0 && (status.phase == SyncPhase.PULLING || status.phase == SyncPhase.APPLYING)) {
                        // The pull has no total; the count received so far shows it is moving.
                        CloudText(pluralStringResource(PluralRes.parrot_cloud_changes_received, status.completedItems, status.completedItems), secondary = true)
                    } else CloudText(stringResource(StringRes.parrot_cloud_changes_syncing), secondary = true)
                } else CloudText(time, secondary = true)
            }
            if (status !is SyncStatus.Running && state.profileLink != null) {
                EmberButton(
                    stringResource(if (failed && !suspended) StringRes.parrot_cloud_try_again else StringRes.cloud_account_sync_now),
                    { dispatch(CloudAccountIntent.OnSyncClicked) },
                    style = EmberButtonStyle.Outline,
                    enabled = !state.isLoading && (status !is SyncStatus.Failed || status.canRetry),
                )
            }
        }
        if (status is SyncStatus.Running) {
            val fraction = syncProgress(status)
            if (fraction != null) {
                Spacer(Modifier.height(12.dp))
                CloudProgress(fraction)
            }
        }
        if (failed) {
            Spacer(Modifier.height(12.dp))
            EmberMessageBox(if (status is SyncStatus.Offline) stringResource(if (isWebPlatform()) StringRes.parrot_cloud_offline_sync_web else StringRes.parrot_cloud_offline_sync) else stringResource(syncErrorMessage((status as SyncStatus.Failed).error, bookStorageEnabled = bookStorage)), isError = true)
        }
        Spacer(Modifier.height(12.dp))
        CloudDivider()
        Spacer(Modifier.height(10.dp))
        CloudText(stringResource(cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform()).syncs), secondary = true)
    }
}

@Composable
private fun ParrotCloudStorageCard(state: CloudAccountViewState, onOpenPreparedAudio: (() -> Unit)?) {
    val usage = state.storageUsage
    if (usage == null || usage.quotaBytes <= 0) {
        if (state.storageUsageError != null) EmberMessageBox(stringResource(StringRes.parrot_cloud_storage_unavailable), isError = true)
        return
    }
    val overLimit = isStorageOverLimit(usage.usedBytes, usage.quotaBytes)
    val almostFull = overLimit || isStorageAlmostFull(usage.usedBytes, usage.quotaBytes)
    val description = stringResource(StringRes.parrot_cloud_storage_accessibility, spokenStorageLabel(usage.usedBytes), spokenStorageLabel(usage.quotaBytes))
    EmberCard(contentPadding = 16.dp) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            CloudText(stringResource(StringRes.cloud_storage_usage_title), bold = true)
            CloudText(stringResource(StringRes.parrot_cloud_storage_used, formatByteSize(usage.usedBytes), formatByteSize(usage.quotaBytes)), secondary = true)
        }
        Spacer(Modifier.height(10.dp))
        CloudProgress((usage.usedBytes.toDouble() / usage.quotaBytes).toFloat().coerceAtMost(1f), error = almostFull, modifier = Modifier.semantics { contentDescription = description })
        cloudStorageBreakdown(usage).forEach { row ->
            Spacer(Modifier.height(6.dp))
            if (onOpenPreparedAudio != null && row.label == StringRes.parrot_cloud_storage_prepared_audio) {
                PreparedAudioButton(row, onOpenPreparedAudio)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    CloudText(stringResource(row.label), secondary = true)
                    CloudText(row.size, secondary = true)
                }
            }
        }
        if (almostFull) {
            Spacer(Modifier.height(8.dp))
            CloudText(stringResource(if (overLimit) StringRes.parrot_cloud_storage_over_limit else StringRes.parrot_cloud_storage_almost_full), error = true)
        }
        GetMoreStorageSlot()
    }
}

/** The way in to the prepared-audio list: label, size and chevron on a soft fill, at least 48dp. */
@Composable
private fun PreparedAudioButton(row: CloudStorageBreakdownRow, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clip(shape)
            .then(preparedAudioButtonFill(Ember.colors, Ember.style.isEink)?.let { Modifier.background(it) } ?: Modifier.border(2.dp, Ember.colors.line, shape))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // softInk: Ember's text on a soft fill.
        Text(stringResource(row.label), Modifier.weight(1f), style = Ember.type.meta, color = Ember.colors.softInk)
        CloudText(row.size, secondary = true)
        EmberChevron()
    }
}

/** The prepared-audio button's fill on the storage card; null on e-ink, which outlines it instead. */
internal fun preparedAudioButtonFill(colors: EmberColors, isEink: Boolean): Color? = if (isEink) null else colors.navActive

/**
 * **The one place a "get more storage" action will be attached.**
 *
 * Paid storage is its own project and nothing is built for it here, so this
 * deliberately renders nothing: the brief forbids showing a button that does
 * nothing. It sits at the bottom of the storage card, under the allowance and
 * its breakdown, because that is where a user looks after finding out they are
 * full -- and it is where "Manage storage" on the prepared-chapter row lands.
 *
 * When that project starts, this is the whole change on this screen.
 */
@Composable
private fun GetMoreStorageSlot() = Unit

@Composable
private fun ParrotCloudSettingsCard(state: CloudAccountViewState, dispatch: IntentDispatcher<CloudAccountIntent>) {
    EmberCard(contentPadding = 0.dp) {
        val showAutoBackup = cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform()).showAutoBackup
        state.profileLink?.takeIf { showAutoBackup }?.let { link ->
            Row(
                Modifier.fillMaxWidth().toggleable(link.autoBackupEnabled, enabled = !state.isLoading && !state.isUpdatingAutoBackup, role = Role.Switch) {
                    dispatch(CloudAccountIntent.OnAutoBackupToggled(it))
                }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    CloudText(stringResource(StringRes.parrot_cloud_automatic_books), bold = true)
                    CloudText(stringResource(StringRes.parrot_cloud_automatic_books_helper), secondary = true)
                }
                CloudSwitch(link.autoBackupEnabled)
            }
            CloudDivider()
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .clickable(enabled = !state.isLoading && state.syncStatus !is SyncStatus.Running, role = Role.Button) { dispatch(CloudAccountIntent.OnSignOutClicked) }
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CloudText(stringResource(StringRes.cloud_account_sign_out), bold = true, modifier = Modifier.weight(1f))
            if (cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform()).showBooksStay) {
                CloudText(stringResource(if (isWebPlatform()) StringRes.parrot_cloud_books_stay_web else StringRes.parrot_cloud_books_stay), secondary = true, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CloudAccountConfirmations(state: CloudAccountViewState, dispatch: IntentDispatcher<CloudAccountIntent>) {
    if (state.showLinkConfirmation) {
        CloudConfirmation(
            stringResource(StringRes.cloud_account_link_profile_title),
            stringResource(StringRes.cloud_account_link_profile),
            onConfirm = { dispatch(CloudAccountIntent.OnLinkConfirmed) },
            onDismiss = { dispatch(CloudAccountIntent.OnLinkDismissed("dismiss_request")) },
        ) { CloudText(stringResource(cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform()).linkProfileDescription)) }
    }
    if (state.showAutoBackupConfirmation && cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform()).showAutoBackup) {
        CloudConfirmation(
            stringResource(StringRes.parrot_cloud_automatic_books),
            stringResource(StringRes.cloud_backup_autobackup_enable),
            confirmEnabled = state.autoBackupRightsAttested && !state.isUpdatingAutoBackup,
            dismissEnabled = !state.isUpdatingAutoBackup,
            onConfirm = { dispatch(CloudAccountIntent.OnAutoBackupConfirmed) },
            onDismiss = { dispatch(CloudAccountIntent.OnAutoBackupDismissed("dismiss_request")) },
        ) {
            CloudText(stringResource(StringRes.parrot_cloud_upload_consent))
            ConsentRow(stringResource(StringRes.cloud_backup_attestation_checkbox), state.autoBackupRightsAttested, !state.isUpdatingAutoBackup) {
                dispatch(CloudAccountIntent.OnAutoBackupAttestationChanged(it))
            }
        }
    }
    if (state.showSignOutConfirmation) {
        SignOutConfirmationDialog(
            pendingChanges = state.pendingChanges,
            isSigningOut = state.isSigningOut,
            syncFeedback = state.signOutSyncFeedback,
            library = state.signOutLibrary,
            removeCopies = state.signOutRemoveCopies,
            onRemoveCopiesChange = { dispatch(CloudAccountIntent.OnSignOutRemoveCopiesChanged(it)) },
            onSyncFirst = { dispatch(CloudAccountIntent.OnSignOutSyncFirstClicked) },
            onConfirm = { dispatch(CloudAccountIntent.OnSignOutConfirmed) },
            onDismiss = { dispatch(CloudAccountIntent.OnSignOutDismissed) },
        )
    }
    if (state.showDeleteAccountConfirmation) {
        var confirmation by remember { mutableStateOf("") }
        CloudConfirmation(
            stringResource(StringRes.parrot_cloud_delete_title),
            stringResource(StringRes.cloud_account_delete_confirm),
            destructive = true,
            confirmEnabled = canConfirmDeletion(confirmation) && !state.isLoading,
            onConfirm = { dispatch(CloudAccountIntent.OnDeleteAccountConfirmed) },
            onDismiss = { dispatch(CloudAccountIntent.OnDeleteAccountDismissed("dismiss_request")) },
        ) {
            CloudText(stringResource(cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform()).deleteMessage))
            EmberSectionLabel(stringResource(StringRes.parrot_cloud_delete_field))
            val fieldLabel = stringResource(StringRes.parrot_cloud_delete_field)
            OutlinedTextField(
                value = confirmation,
                onValueChange = { confirmation = it },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = cloudFieldColors(),
                textStyle = Ember.type.meta,
                modifier = Modifier.noSessionReplay().fillMaxWidth().cloudFieldOutline(false).semantics { contentDescription = fieldLabel },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            )
        }
    }
}

@Composable
internal fun PasswordResetDialog(
    dialog: PasswordResetDialog,
    emailState: TextFieldState,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sent = dialog.outcome == PasswordResetOutcome.Sent
    CloudConfirmation(
        stringResource(StringRes.parrot_cloud_reset_title),
        stringResource(when {
            sent -> StringRes.general_close
            dialog.isSending -> StringRes.parrot_cloud_reset_sending
            else -> StringRes.parrot_cloud_reset_send
        }),
        confirmEnabled = sent || (!dialog.isSending && emailState.text.toString().isValidCloudAccountEmail()),
        dismissEnabled = !dialog.isSending,
        showCancel = !sent,
        onConfirm = if (sent) onDismiss else onSend,
        onDismiss = onDismiss,
    ) {
        if (sent) {
            EmberMessageBox(stringResource(StringRes.parrot_cloud_reset_sent), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            return@CloudConfirmation
        }
        CloudText(stringResource(StringRes.parrot_cloud_reset_body))
        val emailLabel = stringResource(StringRes.cloud_account_email_label)
        EmberSectionLabel(emailLabel)
        OutlinedTextField(
            state = emailState,
            enabled = !dialog.isSending,
            shape = RoundedCornerShape(16.dp),
            colors = cloudFieldColors(),
            textStyle = Ember.type.meta.copy(fontSize = 15.sp),
            modifier = Modifier.noSessionReplay().fillMaxWidth().cloudFieldHeight().cloudFieldOutline(false).semantics { contentDescription = emailLabel },
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send, autoCorrectEnabled = false),
            onKeyboardAction = { onSend() },
        )
        if (dialog.outcome == PasswordResetOutcome.Offline) {
            EmberMessageBox(stringResource(StringRes.parrot_cloud_offline_sign_in), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, isError = true)
        }
    }
}

@Composable
private fun CloudConfirmation(
    title: String,
    confirmLabel: String,
    confirmEnabled: Boolean = true,
    dismissEnabled: Boolean = true,
    destructive: Boolean = false,
    showCancel: Boolean = true,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    // The one confirm dialog: Cancel left, the action right; destructive in err (QA-BUG-2289, 2362).
    EmberDialog(
        onDismissRequest = { if (dismissEnabled) onDismiss() },
        title = title,
        actions = buildList {
            if (showCancel) add(EmberDialogAction(stringResource(StringRes.general_cancel), enabled = dismissEnabled, onClick = onDismiss))
            add(EmberDialogAction(confirmLabel, if (destructive) EmberDialogActionStyle.Destructive else EmberDialogActionStyle.Main, enabled = confirmEnabled, onClick = onConfirm))
        },
        content = content,
    )
}

/**
 * Sign-out confirmation — always shown. Without unsynced changes it is a simple
 * Cancel / Sign out row; with unsynced changes it adds an error box and stacks
 * Sync first / Sign out anyway / Cancel. Sign out is not destructive (not red).
 */
@Composable
private fun SignOutConfirmationDialog(
    pendingChanges: CloudPendingChanges,
    isSigningOut: Boolean,
    syncFeedback: SignOutSyncFeedback?,
    library: SignOutLibraryPreview,
    removeCopies: Boolean,
    onRemoveCopiesChange: (Boolean) -> Unit,
    onSyncFirst: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val pendingCount = pendingChanges.signOutLossCount
    // The one confirm dialog (QA-BUG-2362): Sync first leads when changes are unsynced, Cancel, then the red Sign out last.
    val signOut = stringResource(if (pendingCount > 0) StringRes.parrot_cloud_sign_out_anyway else StringRes.cloud_account_sign_out)
    val actions = buildList {
        if (pendingCount > 0) {
            add(EmberDialogAction(stringResource(if (isSigningOut) StringRes.parrot_cloud_syncing else StringRes.parrot_cloud_sync_first), EmberDialogActionStyle.Main, enabled = !isSigningOut, showProgress = false, onClick = onSyncFirst))
        }
        add(EmberDialogAction(stringResource(StringRes.general_cancel), EmberDialogActionStyle.Neutral, enabled = !isSigningOut, onClick = onDismiss))
        add(EmberDialogAction(signOut, EmberDialogActionStyle.Destructive, enabled = !isSigningOut, onClick = onConfirm))
    }
    EmberDialog(
        onDismissRequest = { if (!isSigningOut) onDismiss() },
        title = stringResource(StringRes.parrot_cloud_sign_out_title),
        actions = actions,
    ) {
            CloudText(stringResource(cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform()).signOutBody))
            if (pendingCount > 0) {
                Spacer(Modifier.height(16.dp))
                EmberMessageBox(
                    stringResource(if (isWebPlatform()) StringRes.parrot_cloud_sign_out_pending_tail_web else StringRes.parrot_cloud_sign_out_pending_tail),
                    title = pluralStringResource(PluralRes.parrot_cloud_sign_out_pending, pendingCount, pendingCount),
                    isError = true,
                )
                PendingChangeBreakdown(pendingChanges.signOutLossByKind)
            }
            if (pendingChanges.conflictCount > 0) {
                Spacer(Modifier.height(12.dp))
                EmberMessageBox(pluralStringResource(PluralRes.parrot_cloud_progress_conflicts, pendingChanges.conflictCount, pendingChanges.conflictCount), isError = true) {
                    ConflictBookTitles(pendingChanges.conflictBookTitles)
                }
            }
            syncFeedback?.let { shown ->
                Spacer(Modifier.height(12.dp))
                val feedback = shown.shownFor(pendingChanges)
                val count = signOutFeedbackCount(feedback, pendingChanges)
                val message = when (feedback) {
                    SignOutSyncFeedback.Synced -> stringResource(StringRes.parrot_cloud_everything_synced)
                    SignOutSyncFeedback.Offline -> pluralStringResource(PluralRes.parrot_cloud_sync_remaining_offline, count, count)
                    SignOutSyncFeedback.Failed -> pluralStringResource(PluralRes.parrot_cloud_sync_remaining_failed, count, count)
                    SignOutSyncFeedback.Remaining -> pluralStringResource(PluralRes.parrot_cloud_sync_remaining, count, count)
                    SignOutSyncFeedback.WillBeLost -> pluralStringResource(PluralRes.parrot_cloud_sync_lost_on_sign_out, count, count)
                    SignOutSyncFeedback.WillBeLostUnsent -> pluralStringResource(PluralRes.parrot_cloud_sync_lost_on_sign_out_unsent, count, count)
                    SignOutSyncFeedback.Conflicts -> pluralStringResource(PluralRes.parrot_cloud_progress_conflicts, count, count)
                }
                EmberMessageBox(message, isError = feedback != SignOutSyncFeedback.Synced)
            }
            if (library.removableCopies > 0 && cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform()).showStorage) {
                Spacer(Modifier.height(12.dp))
                ConsentRow(
                    pluralStringResource(PluralRes.parrot_cloud_sign_out_remove, library.removableCopies, library.removableCopies),
                    removeCopies,
                    !isSigningOut,
                    onRemoveCopiesChange,
                )
                CloudText(stringResource(StringRes.parrot_cloud_sign_out_remove_hint), secondary = true)
            }
            if (library.keptCopies > 0 && cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform()).showKeptCopies) {
                Spacer(Modifier.height(8.dp))
                CloudText(pluralStringResource(PluralRes.parrot_cloud_sign_out_kept, library.keptCopies, library.keptCopies), secondary = true)
            }
    }
}

@Composable
private fun PendingChangeBreakdown(counts: Map<CloudPendingChangeKind, Int>) {
    val copy = cloudScreenCopy(LocalCloudBookStorageEnabled.current, isWebPlatform())
    counts.filterValues { it > 0 }.filterKeys { kind ->
        (copy.showAudioPendingKind || kind != CloudPendingChangeKind.PREPARED_AUDIO) &&
            (copy.showBookPendingKind || kind != CloudPendingChangeKind.BOOKS)
    }.forEach { (kind, count) ->
        val label = stringResource(when (kind) {
            CloudPendingChangeKind.BOOKS -> StringRes.parrot_cloud_kind_books
            CloudPendingChangeKind.PREPARED_AUDIO -> StringRes.parrot_cloud_kind_prepared_audio
            CloudPendingChangeKind.READING_HISTORY -> StringRes.parrot_cloud_kind_reading_history
            CloudPendingChangeKind.READING_POSITIONS -> StringRes.parrot_cloud_kind_reading_positions
            CloudPendingChangeKind.SAVED_ITEMS -> StringRes.parrot_cloud_kind_saved_items
            CloudPendingChangeKind.SETTINGS -> StringRes.parrot_cloud_kind_settings
        })
        CloudText("$label: $count", secondary = true)
    }
}

@Composable
private fun ConsentRow(text: String, checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) =
    ConsentRow(androidx.compose.ui.text.AnnotatedString(text), checked, enabled, onCheckedChange)

@Composable
private fun ConsentRow(text: androidx.compose.ui.text.AnnotatedString, checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(24.dp).border(if (Ember.style.isEink) 2.dp else 1.5.dp, Ember.colors.ink2, RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
            if (checked) CloudText("✓", Modifier.noSessionReplay().clearAndSetSemantics {})
        }
        Text(text, style = Ember.type.meta.copy(fontSize = 15.sp), color = Ember.colors.ink2)
    }
}

@Composable
private fun CloudSwitch(checked: Boolean) {
    val colors = Ember.colors
    Box(
        Modifier.size(52.dp, 32.dp).clipFill(if (checked) colors.accent else colors.track, CircleShape)
            .then(if (Ember.style.isEink) Modifier.border(2.dp, colors.line, CircleShape) else Modifier),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.padding(4.dp).size(24.dp).clipFill(if (checked) colors.onAccent else colors.ink2, CircleShape))
    }
}

@Composable
private fun CloudProgress(progress: Float, error: Boolean = false, modifier: Modifier = Modifier) {
    Box(
        modifier.progressSemantics(progress.coerceIn(0f, 1f)).fillMaxWidth().height(6.dp).clipFill(Ember.colors.track, CircleShape)
            .then(if (Ember.style.isEink) Modifier.border(2.dp, Ember.colors.line, CircleShape) else Modifier),
    ) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(if (error) Ember.colors.destructive else Ember.colors.accent))
    }
}

@Composable
private fun CloudDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier, thickness = if (Ember.style.isEink) 2.dp else 1.dp, color = Ember.colors.line)
}

@Composable
private fun CloudText(text: String, modifier: Modifier = Modifier, secondary: Boolean = false, bold: Boolean = false, error: Boolean = false, success: Boolean = false) {
    Text(text, modifier, style = Ember.type.meta.copy(fontSize = if (secondary) 13.sp else if (bold) 16.sp else 15.sp, fontWeight = if (bold || error && Ember.style.isEink) FontWeight.Bold else FontWeight.Normal),
        color = when { error -> Ember.colors.destructive; success -> Ember.colors.success; secondary -> Ember.colors.ink2; else -> Ember.colors.ink })
}

@Composable
private fun ConflictBookTitles(titles: List<String>) {
    val (shown, remaining) = conflictBookTitlePreview(titles)
    shown.forEach { CloudText(it, secondary = true) }
    if (remaining > 0) {
        CloudText(stringResource(StringRes.parrot_cloud_progress_conflict_titles_more, remaining), secondary = true)
    }
}

internal fun conflictBookTitlePreview(titles: List<String>): Pair<List<String>, Int> =
    titles.take(5) to (titles.size - 5).coerceAtLeast(0)

@Composable
internal fun cloudFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Ember.colors.ink, unfocusedTextColor = Ember.colors.ink,
    disabledTextColor = Ember.colors.ink2, errorTextColor = Ember.colors.ink,
    cursorColor = Ember.colors.accent,
    focusedContainerColor = Ember.colors.surface, unfocusedContainerColor = Ember.colors.surface,
    disabledContainerColor = Ember.colors.surface, errorContainerColor = Ember.colors.surface,
    focusedBorderColor = Ember.colors.accent, unfocusedBorderColor = Ember.colors.line,
    disabledBorderColor = Ember.colors.line, errorBorderColor = Ember.colors.destructive,
)

/**
 * On the web inside a CredentialFormArea: today's outlined field (Material3's own decoration, colours,
 * shape and border) drawn around the form's HTML input in place of Compose's text, its focus outline
 * following the input's focus (docs/cloud-password-manager-plan.md). [modifier] sizes it.
 */
@Composable
internal fun WebCloudField(
    inputs: CredentialInputs,
    state: TextFieldState,
    input: CredentialInput,
    label: String,
    enabled: Boolean,
    isError: Boolean,
    modifier: Modifier,
    passwordVisible: Boolean = false,
    placeholder: String? = null,
    onFocusChanged: (Boolean) -> Unit = {},
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    var focus by remember { mutableStateOf<FocusInteraction.Focus?>(null) }
    val colors = cloudFieldColors()
    val shape = RoundedCornerShape(16.dp)
    val decorator = OutlinedTextFieldDefaults.decorator(
        state = state,
        enabled = enabled,
        lineLimits = TextFieldLineLimits.SingleLine,
        outputTransformation = null,
        interactionSource = interactionSource,
        trailingIcon = trailingIcon,
        isError = isError,
        colors = colors,
        // The input is taller than a line (an easier press), its text centred as Compose's is.
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        container = { OutlinedTextFieldDefaults.Container(enabled = enabled, isError = isError, interactionSource = interactionSource, colors = colors, shape = shape) },
    )
    // The decoration takes the field's full height, or its outline sits short of [modifier]'s (a double edge).
    Box(modifier.defaultMinSize(minWidth = OutlinedTextFieldDefaults.MinWidth, minHeight = OutlinedTextFieldDefaults.MinHeight), propagateMinConstraints = true) {
        decorator.Decoration {
            inputs.Slot(
                input = input,
                label = label,
                style = Ember.type.meta.copy(fontSize = 15.sp, color = if (enabled) Ember.colors.ink else Ember.colors.ink2),
                background = Ember.colors.surface,
                enabled = enabled,
                isError = isError,
                passwordVisible = passwordVisible,
                placeholder = placeholder,
                placeholderColor = Ember.colors.ink2,
                focusRequester = null,
                onFocusChanged = { focused ->
                    onFocusChanged(focused)
                    if (focused) {
                        val start = FocusInteraction.Focus()
                        focus = start
                        interactionSource.tryEmit(start)
                    } else focus?.let {
                        interactionSource.tryEmit(FocusInteraction.Unfocus(it))
                        focus = null
                    }
                },
                modifier = Modifier.fillMaxWidth().height(40.dp),
                // The placeholder is CloudText's secondary size, as before.
                placeholderFontSize = 13.sp,
            )
        }
    }
}

/** 52dp as designed; with enlarged text the field grows so the text is not cut off. */
@Composable
private fun Modifier.cloudFieldHeight(): Modifier =
    if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1f) heightIn(min = 52.dp) else height(52.dp)

@Composable
private fun Modifier.cloudFieldOutline(isError: Boolean): Modifier = if (isError || Ember.style.isEink) {
    border(2.dp, if (isError) Ember.colors.destructive else Ember.colors.line, RoundedCornerShape(16.dp))
} else this

@Composable
private fun spokenStorageLabel(bytes: Long): String {
    val label = formatByteSize(bytes)
    val unit = stringResource(when (label.substringAfterLast(' ')) {
        "GB" -> StringRes.parrot_cloud_gigabytes
        "MB" -> StringRes.parrot_cloud_megabytes
        "KB" -> StringRes.parrot_cloud_kilobytes
        else -> StringRes.parrot_cloud_bytes
    })
    return "${label.substringBefore(' ')} $unit"
}

@Composable
private fun accountErrorMessage(error: CloudAccountError): String = stringResource(when (error) {
    CloudAccountError.InvalidCredentials -> StringRes.parrot_cloud_credentials_error
    CloudAccountError.NetworkUnavailable -> StringRes.parrot_cloud_offline_sign_in
    CloudAccountError.WeakPassword -> StringRes.parrot_cloud_weak_password
    CloudAccountError.EmailAlreadyRegistered -> StringRes.parrot_cloud_email_registered
    CloudAccountError.SignUpClosed -> StringRes.parrot_cloud_signup_closed
    CloudAccountError.ProfileAlreadyLinked -> StringRes.cloud_account_profile_already_linked
    CloudAccountError.NotConfigured -> StringRes.cloud_account_not_configured
    CloudAccountError.DeleteReauthenticationRequired -> StringRes.cloud_account_delete_reauthentication_required
    CloudAccountError.Generic -> StringRes.cloud_account_generic_error
})

/** A failed sync's words, on this screen and in the web app's screen-reader announcements. */
fun syncErrorMessage(
    raw: String,
    web: Boolean = isWebPlatform(),
    bookStorageEnabled: Boolean,
): StringResource = when (syncFailureKind(raw)) {
    SyncFailureKind.Network -> (if (web) StringRes.parrot_cloud_offline_sync_web else StringRes.parrot_cloud_offline_sync)
    SyncFailureKind.Timeout -> (if (web) StringRes.parrot_cloud_sync_timeout_web else StringRes.parrot_cloud_sync_timeout)
    SyncFailureKind.Quota -> if (bookStorageEnabled) StringRes.parrot_cloud_storage_almost_full else storageLimitSyncOnly(web)
    SyncFailureKind.Authentication -> (if (web) StringRes.parrot_cloud_sync_authentication_web else StringRes.parrot_cloud_sync_authentication)
    SyncFailureKind.AccountSuspended -> if (bookStorageEnabled) StringRes.parrot_cloud_account_suspended else StringRes.parrot_cloud_account_suspended_sync_only
    SyncFailureKind.DailyLimit -> (if (web) StringRes.parrot_cloud_sync_daily_limit_web else StringRes.parrot_cloud_sync_daily_limit)
    SyncFailureKind.StorageLimit -> if (!bookStorageEnabled) storageLimitSyncOnly(web) else if (web) StringRes.parrot_cloud_sync_storage_limit_web else StringRes.parrot_cloud_sync_storage_limit
    SyncFailureKind.Other -> (if (web) StringRes.parrot_cloud_sync_error_web else StringRes.parrot_cloud_sync_error)
}

private fun storageLimitSyncOnly(web: Boolean): StringResource =
    if (web) StringRes.parrot_cloud_sync_storage_limit_sync_only_web else StringRes.parrot_cloud_sync_storage_limit_sync_only

@Composable
private fun lastSyncLabel(timestamp: String?): String {
    val elapsed = elapsedSyncMinutes(timestamp, Clock.System.now())
    return when {
        elapsed == null -> stringResource(StringRes.parrot_cloud_not_synced)
        elapsed < 1 -> stringResource(StringRes.parrot_cloud_synced_now)
        elapsed == 1L -> stringResource(StringRes.parrot_cloud_synced_minute)
        elapsed < 60 -> stringResource(StringRes.parrot_cloud_synced_minutes, elapsed)
        elapsed < 120 -> stringResource(StringRes.parrot_cloud_synced_hour)
        elapsed < 1440 -> stringResource(StringRes.parrot_cloud_synced_hours, elapsed / 60)
        else -> {
            val at = Instant.parse(timestamp!!).toEpochMilliseconds()
            if (calendarDateLabel(at) == CalendarDateLabel.Yesterday) stringResource(StringRes.parrot_cloud_synced_yesterday, formatTimeOfDay(at))
            else stringResource(StringRes.parrot_cloud_synced_date, "${formatRecentDate(at)}, ${formatTimeOfDay(at)}")
        }
    }
}
