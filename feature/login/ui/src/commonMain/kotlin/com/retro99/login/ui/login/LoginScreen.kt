package com.retro99.login.ui.login

import com.retro99.base.ui.replay.noSessionReplay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenuItem
import com.retro99.base.ui.compose.EmberDropdownMenu
import resources.translations.login_server_type_label
import resources.translations.login_sign_in_needs_address
import resources.translations.login_sign_in_needs_username
import resources.translations.login_sign_in_needs_password
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.retro99.base.server.ServerAddress
import com.retro99.base.server.ServerType
import com.retro99.catalogue.ui.access.ServerAccessSection
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.IntentDispatcher
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.retro99.base.ui.compose.CredentialFormArea
import com.retro99.base.ui.compose.CredentialInput
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.LocalCredentialInputs
import com.retro99.base.ui.compose.rememberCredentialForm
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberPopover
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.login.ui.welcome.loginColumnWhenWide
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import resources.translations.dropbox_type_description
import resources.translations.login_address_checking
import resources.translations.login_address_found
import resources.translations.login_address_found_switched
import resources.translations.login_address_help_link
import resources.translations.login_address_helper
import resources.translations.login_address_label
import resources.translations.login_address_not_encrypted
import resources.translations.login_address_not_supported
import resources.translations.login_address_placeholder
import resources.translations.login_address_unreachable
import resources.translations.login_browser_sign_in_button
import resources.translations.login_browser_sign_in_caption
import resources.translations.login_browser_sign_in_apps_only
import resources.translations.login_storyteller_connector_note
import resources.translations.web_server_notice_get_connector_link
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.catalogue.ui.add.catalogueConnectorStoreUrl
import com.retro99.catalogue.ui.add.catalogueNeedsConnector
import resources.translations.login_connect_subtitle
import resources.translations.login_connect_title
import resources.translations.login_error_invalid_credentials
import resources.translations.login_error_invalid_url
import resources.translations.login_error_required_password
import resources.translations.login_error_required_url
import resources.translations.login_error_required_username
import resources.translations.login_help_got_it
import resources.translations.login_help_note
import resources.translations.login_help_step_copy
import resources.translations.login_help_step_open
import resources.translations.login_help_step_paste
import resources.translations.login_help_title
import resources.translations.login_help_your_server
import resources.translations.login_hide_password
import resources.translations.login_oauth_waiting_message
import resources.translations.login_or_divider
import resources.translations.login_password_label
import resources.translations.login_server_unavailable
import resources.translations.login_show_password
import resources.translations.login_sign_in_button
import resources.translations.login_signing_in
import resources.translations.catalogue_type_name_with_protocol
import resources.translations.login_type_audiobookshelf_description
import resources.translations.login_type_storyteller_description
import resources.translations.webdav_type_description
import resources.translations.webdav_type_name
import resources.translations.login_username_label
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.maskedSecret

private val ScreenPadding = 22.dp
private val FieldHeight = 54.dp
private val FieldShape = RoundedCornerShape(14.dp)
private val CardShape = RoundedCornerShape(16.dp)
private const val EXAMPLE_DOMAIN = "books.example.com"
private const val EXAMPLE_LOCAL = "192.168.1.20:8001"
private const val HTTPS_PREFIX = "https://"

@Composable
fun LoginScreen(
    onSignInSuccess: () -> Unit,
    onSignInAttemptStarted: (String, String, String) -> Unit = { _, _, _ -> },
    onSignInFailure: (String, String, String) -> Unit = { _, _, _ -> },
    onCatalogueAddSelected: () -> Unit = {},
    /** Null hides the Dropbox card (no app key, or Dropbox is already connected). */
    onDropboxSelected: (() -> Unit)? = null,
    /** Null hides the WebDAV card (the web cannot reach a WebDAV server). */
    onWebdavSelected: (() -> Unit)? = null,
    onBackClick: () -> Unit,
    /** The server signed in to is already in Parrot as this entry; show that one instead. */
    onAlreadyAdded: (String) -> Unit = {},
    existingServerId: String? = null,
    isRetryOrigin: Boolean = false,
    draft: LoginDraft = remember { LoginDraft() },
    modifier: Modifier = Modifier,
    viewModel: LoginViewModel = koinViewModel {
        parametersOf(
            onSignInSuccess,
            onSignInAttemptStarted,
            onSignInFailure,
            onBackClick,
            existingServerId,
            isRetryOrigin,
            draft,
        )
    },
) {
    BaseScreen(
        modifier = modifier.imePadding(),
        viewModel = viewModel,
    ) { viewState, intentDispatcher ->
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { intentDispatcher(LoginIntent.OnScreenResumed) }
        LaunchedEffect(viewState.alreadyAddedServerId) { viewState.alreadyAddedServerId?.let(onAlreadyAdded) }
        LoginScreenContent(
            urlState = viewModel.urlState,
            usernameState = viewModel.usernameState,
            passwordState = viewModel.passwordState,
            viewState = viewState,
            isExistingServerLogin = existingServerId != null,
            intentDispatcher = intentDispatcher,
            onBackClick = onBackClick,
            onCatalogueAddSelected = onCatalogueAddSelected,
            onDropboxSelected = onDropboxSelected,
            onWebdavSelected = onWebdavSelected,
            modifier = modifier,
        )
    }
}

@Composable
internal fun LoginScreenContent(
    urlState: TextFieldState,
    usernameState: TextFieldState,
    passwordState: TextFieldState,
    viewState: LoginViewState,
    isExistingServerLogin: Boolean,
    intentDispatcher: IntentDispatcher<LoginIntent>,
    onBackClick: () -> Unit,
    onCatalogueAddSelected: () -> Unit,
    onDropboxSelected: (() -> Unit)? = null,
    onWebdavSelected: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val focusManager = LocalFocusManager.current
    var passwordVisible by remember { mutableStateOf(false) }
    var showAddressHelp by remember { mutableStateOf(false) }
    val addressFocus = remember { FocusRequester() }
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }

    LaunchedEffect(viewState.focusRequest?.id) {
        when (viewState.focusRequest?.field) {
            LoginField.Address -> addressFocus.requestFocus()
            LoginField.Username -> usernameFocus.requestFocus()
            LoginField.Password -> passwordFocus.requestFocus()
            null -> Unit
        }
    }

    val addressStatus = addressStatus(viewState)
    val usernameError = viewState.usernameError?.let {
        stringResource(StringRes.login_error_required_username)
    }
    val passwordError = when {
        viewState.credentialsRejected -> stringResource(StringRes.login_error_invalid_credentials)
        viewState.passwordError != null -> stringResource(StringRes.login_error_required_password)
        else -> null
    }
    // The web gives these two fields to the browser's password manager as a real form.
    val credentialForm = rememberCredentialForm(
        username = usernameState.text.toString(),
        onUsernameChange = { usernameState.setTextAndPlaceCursorAtEnd(it) },
        password = passwordState.text.toString(),
        onPasswordChange = { passwordState.setTextAndPlaceCursorAtEnd(it) },
        onSubmit = { if (!viewState.isLoading) intentDispatcher(LoginIntent.OnSignInClicked) },
    )
    val formError = when {
        viewState.serverConfigurationUnavailable -> stringResource(StringRes.login_server_unavailable)
        else -> viewState.loginError
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bg)
            .semantics { isTraversalGroup = true },
    ) {
        EmberTopBar(
            title = stringResource(StringRes.login_connect_title),
            modifier = Modifier.loginColumnWhenWide(),
            onBack = onBackClick,
            titleMaxLines = 2,
            backButtonModifier = Modifier.semantics { traversalIndex = -1f },
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                // The scroll area stays full width; the form is centred on wide windows.
                .loginColumnWhenWide()
                .navigationBarsPadding()
                .padding(horizontal = ScreenPadding),
        ) {
            Text(
                text = stringResource(StringRes.login_connect_subtitle),
                style = Ember.type.meta.copy(fontSize = 15.sp),
                color = colors.ink2,
            )

            Spacer(modifier = Modifier.height(20.dp))

            ServerTypeDropdown(
                selected = viewState.selectedServerType,
                choices = serverTypeChoices(webdav = onWebdavSelected != null, dropbox = onDropboxSelected != null)
                    .let { if (isExistingServerLogin) listOf(viewState.selectedServerType) else it },
                enabled = !isExistingServerLogin && !viewState.isLoading,
                onSelect = { serverType ->
                    intentDispatcher(LoginIntent.OnServerTypePickerOpened)
                    when (serverType) {
                        ServerType.Opds -> onCatalogueAddSelected()
                        ServerType.Webdav -> onWebdavSelected?.invoke()
                        ServerType.Dropbox -> onDropboxSelected?.invoke()
                        else -> intentDispatcher(LoginIntent.OnServerTypeSelected(serverType))
                    }
                },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                EmberSectionLabel(text = stringResource(StringRes.login_address_label))
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) {
                            intentDispatcher(LoginIntent.OnUrlHelpOpenRequested)
                            showAddressHelp = true
                        }
                        .padding(start = 12.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    if (showAddressHelp && LocalWebPointerLayout.current) {
                        AddressHelpSheet(
                            serverName = helpServerName(viewState),
                            onDismiss = {
                                intentDispatcher(LoginIntent.OnUrlHelpDismissed(UrlHelpDismissalReason.DismissRequest))
                                showAddressHelp = false
                            },
                            onGotIt = {
                                intentDispatcher(LoginIntent.OnUrlHelpDismissed(UrlHelpDismissalReason.GotIt))
                                showAddressHelp = false
                            },
                            popover = true,
                        )
                    }
                    Text(
                        text = stringResource(StringRes.login_address_help_link),
                        style = Ember.type.label.copy(
                            fontSize = if (Ember.style.isEink) 14.sp else 13.sp,
                        ),
                        color = colors.accentText,
                    )
                }
            }
            LoginTextField(
                state = urlState,
                label = stringResource(StringRes.login_address_label),
                placeholder = stringResource(StringRes.login_address_placeholder),
                isError = addressStatus.isError,
                errorMessage = addressStatus.message.takeIf { addressStatus.isError },
                enabled = !isExistingServerLogin,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                ),
                onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
                focusRequester = addressFocus,
                onFocusLost = { intentDispatcher(LoginIntent.OnUrlFocusLost) },
            )
            FieldMessage(
                text = addressStatus.message,
                tone = addressStatus.tone,
            )
            FieldMessage(text = addressStatus.transportWarning, tone = MessageTone.Warning)
            if (viewState.showsStorytellerConnectorNote(needsConnector = catalogueNeedsConnector())) {
                StorytellerConnectorNote()
            }

            val fields = loginFieldsFor(viewState.selectedServerType)
            if (fields.username) CredentialFormArea(credentialForm) {
            Spacer(modifier = Modifier.height(14.dp))
            EmberSectionLabel(text = stringResource(StringRes.login_username_label))
            Spacer(modifier = Modifier.height(8.dp))
            LoginTextField(
                state = usernameState,
                label = stringResource(StringRes.login_username_label),
                isError = usernameError != null,
                errorMessage = usernameError,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                ),
                onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
                focusRequester = usernameFocus,
                contentType = ContentType.Username,
                webInput = CredentialInput.Username,
            )
            FieldMessage(text = usernameError, tone = MessageTone.Error)

            Spacer(modifier = Modifier.height(14.dp))
            EmberSectionLabel(text = stringResource(StringRes.login_password_label))
            Spacer(modifier = Modifier.height(8.dp))
            LoginTextField(
                state = passwordState,
                label = stringResource(StringRes.login_password_label),
                isError = passwordError != null,
                errorMessage = passwordError,
                isSecure = true,
                passwordVisible = passwordVisible,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                onKeyboardAction = {
                    focusManager.clearFocus()
                    if (!viewState.isLoading) {
                        intentDispatcher(LoginIntent.OnSignInClicked)
                    }
                },
                focusRequester = passwordFocus,
                contentType = ContentType.Password,
                webInput = CredentialInput.Password,
                trailing = {
                    PasswordVisibilityToggle(
                        isVisible = passwordVisible,
                        onToggle = {
                            val newVisibility = !passwordVisible
                            passwordVisible = newVisibility
                            intentDispatcher(LoginIntent.OnPasswordVisibilityChanged(newVisibility))
                        },
                    )
                },
            )
            FieldMessage(text = passwordError, tone = MessageTone.Error)
            }
            // A server behind a login proxy can be added: the headers go with the address check and the sign-in.
            if (!isExistingServerLogin) {
                Spacer(modifier = Modifier.height(14.dp))
                ServerAccessSection(
                    type = viewState.selectedServerType,
                    mainAddress = ServerAddress.normalize(urlState.text.toString()),
                    headers = viewState.headers,
                    localAddress = viewState.localAddress,
                    enabled = !viewState.isLoading,
                    embedded = true,
                    onSaveHeaders = { intentDispatcher(LoginIntent.OnAccessChanged(it, viewState.localAddress)) },
                    onSaveLocalAddress = { intentDispatcher(LoginIntent.OnAccessChanged(viewState.headers, it)) },
                )
            }
            FieldMessage(text = formError, tone = MessageTone.Error)

            Spacer(modifier = Modifier.height(24.dp))

            EmberButton(
                text = stringResource(
                    if (viewState.isLoading && !viewState.isOAuthInProgress) {
                        StringRes.login_signing_in
                    } else {
                        StringRes.login_sign_in_button
                    },
                ),
                onClick = { credentialForm.submit() },
                // "Sign in" turns into "Signing in…" in place: announce it.
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                enabled = viewState.isSignInEnabled,
                loading = viewState.isLoading && !viewState.isOAuthInProgress,
            )
            val missing = signInMissing(loginFieldsFor(viewState.selectedServerType), urlState.text.toString(), usernameState.text.toString(), passwordState.text.toString())
            if (!viewState.isSignInEnabled && !viewState.isLoading && missing != null) {
                FieldMessage(
                    text = stringResource(
                        when (missing) {
                            SignInMissing.Address -> StringRes.login_sign_in_needs_address
                            SignInMissing.Username -> StringRes.login_sign_in_needs_username
                            SignInMissing.Password -> StringRes.login_sign_in_needs_password
                        },
                    ),
                    tone = MessageTone.Neutral,
                )
            }

            when (viewState.browserSignInRow(onWeb = isWebPlatform())) {
                BrowserSignInRow.Button -> BrowserSignIn(
                    isEnabled = viewState.isOAuthSignInEnabled,
                    isInProgress = viewState.isOAuthInProgress,
                    onClick = { intentDispatcher(LoginIntent.OnOAuthSignInClicked) },
                )
                BrowserSignInRow.AppsOnlyNote -> {
                    Spacer(modifier = Modifier.height(16.dp))
                    LoginNote(stringResource(StringRes.login_browser_sign_in_apps_only))
                }
                BrowserSignInRow.None -> Unit
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    val wideWeb = LocalWebPointerLayout.current
    // Wide web: a popover drawn by the help link above.
    if (showAddressHelp && !wideWeb) {
        AddressHelpSheet(
            serverName = helpServerName(viewState),
            onDismiss = {
                intentDispatcher(
                    LoginIntent.OnUrlHelpDismissed(UrlHelpDismissalReason.DismissRequest),
                )
                showAddressHelp = false
            },
            onGotIt = {
                intentDispatcher(LoginIntent.OnUrlHelpDismissed(UrlHelpDismissalReason.GotIt))
                showAddressHelp = false
            },
        )
    }
    if (showAddressHelp) LaunchedEffect(Unit) { intentDispatcher(LoginIntent.OnUrlHelpOpened) }
}

@Composable
private fun helpServerName(viewState: LoginViewState): String =
    if (viewState.isServerTypeChosen) viewState.selectedServerType.displayName else stringResource(StringRes.login_help_your_server)

private enum class MessageTone { Neutral, Success, Warning, Error }

private data class AddressStatus(
    val message: String?,
    val tone: MessageTone,
    val isError: Boolean,
    val transportWarning: String? = null,
)

@Composable
private fun addressStatus(viewState: LoginViewState): AddressStatus {
    val invalidUrl = stringResource(StringRes.login_error_invalid_url)
    val requiredUrl = stringResource(StringRes.login_error_required_url)
    val check = viewState.addressCheck
    val helper = stringResource(StringRes.login_address_helper)
    val checking = stringResource(StringRes.login_address_checking)
    val notSupported = stringResource(StringRes.login_address_not_supported)
    return when {
        viewState.urlError == LoginFieldError.InvalidUrl ->
            AddressStatus(invalidUrl, MessageTone.Error, isError = true)
        viewState.urlError == LoginFieldError.Required ->
            AddressStatus(requiredUrl, MessageTone.Error, isError = true)
        viewState.unreachableOnSignIn != null -> AddressStatus(
            stringResource(StringRes.login_address_unreachable, viewState.unreachableOnSignIn),
            MessageTone.Error,
            isError = true,
        )
        check is AddressCheck.Unreachable -> AddressStatus(
            stringResource(StringRes.login_address_unreachable, check.host),
            MessageTone.Warning,
            isError = false,
        )
        check == AddressCheck.NotSupported ->
            AddressStatus(notSupported, MessageTone.Warning, isError = false)
        check is AddressCheck.Found -> {
            val found = if (check.switched) {
                stringResource(StringRes.login_address_found_switched, check.serverType.displayName)
            } else {
                stringResource(
                    StringRes.login_address_found,
                    check.serverType.displayName,
                    check.host,
                )
            }
            AddressStatus(
                found,
                MessageTone.Success,
                isError = false,
                transportWarning = if (check.isInsecure) stringResource(StringRes.login_address_not_encrypted) else null,
            )
        }
        check == AddressCheck.Checking -> AddressStatus(checking, MessageTone.Neutral, isError = false)
        else -> AddressStatus(helper, MessageTone.Neutral, isError = false)
    }
}

@Composable
private fun FieldMessage(
    text: String?,
    tone: MessageTone,
) {
    if (text == null) return
    val colors = Ember.colors
    val isEink = Ember.style.isEink
    val color = when {
        isEink -> colors.ink
        tone == MessageTone.Error -> colors.error
        tone == MessageTone.Success -> colors.success
        tone == MessageTone.Warning -> colors.accentText
        else -> colors.ink2
    }
    val weight = if (tone == MessageTone.Neutral && !isEink) FontWeight.Normal else FontWeight.Bold
    Text(
        text = text,
        style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = weight),
        color = color,
        // Errors and the address check change without a screen change: announce them.
        modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun serverTypeName(type: ServerType): String = when (type) {
    ServerType.Opds -> stringResource(StringRes.catalogue_type_name_with_protocol)
    ServerType.Webdav -> stringResource(StringRes.webdav_type_name)
    else -> type.displayName
}

/** One "Server type" dropdown instead of a card per type (QA-BUG-2368). */
@Composable
private fun ServerTypeDropdown(
    selected: ServerType,
    choices: List<ServerType>,
    enabled: Boolean,
    onSelect: (ServerType) -> Unit,
) {
    val colors = Ember.colors
    var expanded by remember { mutableStateOf(false) }
    val label = stringResource(StringRes.login_server_type_label)
    val selectedName = serverTypeName(selected)
    EmberSectionLabel(text = label)
    Spacer(modifier = Modifier.height(8.dp))
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clipFill(colors.surface, CardShape)
                .border(1.5.dp, colors.chipBorder, CardShape)
                .clickable(enabled = enabled, role = Role.DropdownList) { expanded = true }
                // The visible label is the control's name; the chosen type is its value.
                .semantics(mergeDescendants = true) {
                    contentDescription = label
                    stateDescription = selectedName
                }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = selectedName,
                style = Ember.type.label.copy(fontSize = 16.sp),
                color = colors.ink,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = colors.ink2)
        }
        EmberDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { type ->
                DropdownMenuItem(
                    text = { Text(serverTypeName(type), color = colors.ink) },
                    onClick = {
                        expanded = false
                        if (type != selected) onSelect(type)
                    },
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(6.dp))
}

@Composable
private fun LoginTextField(
    state: TextFieldState,
    label: String,
    isError: Boolean,
    errorMessage: String?,
    keyboardOptions: KeyboardOptions,
    onKeyboardAction: () -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    enabled: Boolean = true,
    isSecure: Boolean = false,
    passwordVisible: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onFocusLost: (() -> Unit)? = null,
    contentType: ContentType? = null,
    /** On the web, inside a [CredentialFormArea]: drawn as that form's HTML input. */
    webInput: CredentialInput? = null,
) {
    val colors = Ember.colors
    val isEink = Ember.style.isEink
    var focused by remember { mutableStateOf(false) }
    val borderWidth: Dp = when {
        isEink -> if (isError || focused) 3.dp else 2.dp
        isError || focused -> 2.dp
        else -> 1.5.dp
    }
    val borderColor = when {
        isEink -> colors.line
        isError -> colors.error
        focused -> colors.accent
        else -> colors.chipBorder
    }
    val textStyle = Ember.type.meta.copy(
        fontSize = 16.sp,
        color = if (enabled) colors.ink else colors.ink2,
    )
    val decorator = TextFieldDecorator { innerTextField ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = FieldHeight)
                .clipFill(colors.surface, FieldShape)
                .border(borderWidth, borderColor, FieldShape)
                .padding(start = 18.dp, end = if (trailing != null) 4.dp else 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (placeholder != null && state.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = textStyle,
                        // 0.8: 4.5:1 against the field in Day and Night (0.6 was 2.9:1 and 3.4:1).
                        color = colors.ink2.copy(alpha = if (isEink) 1f else 0.8f),
                    )
                }
                innerTextField()
            }
            // Room for [trailing], drawn beside the field below.
            if (trailing != null) Spacer(Modifier.size(48.dp))
        }
    }
    val fieldModifier = modifier.noSessionReplay()
        .maskedSecret(state, hidden = isSecure && !passwordVisible)
        .fillMaxWidth()
        .focusRequester(focusRequester)
        .onFocusChanged { focusState ->
            if (focused && !focusState.isFocused) onFocusLost?.invoke()
            focused = focusState.isFocused
        }
        .semantics {
            contentDescription = label
            if (contentType != null) this.contentType = contentType
            if (isError && errorMessage != null) error(errorMessage)
        }

    val credentialInputs = LocalCredentialInputs.current
    // [trailing] sits beside the field, not inside it: on the web a control inside a text field
    // leaves the browser's focus in the field's input, so Tab went back to the field (09-cloud.md).
    Box(contentAlignment = Alignment.CenterEnd) {
        if (webInput != null && credentialInputs != null) {
            Box(modifier.fillMaxWidth()) {
                decorator.Decoration {
                    credentialInputs.Slot(
                        input = webInput,
                        label = label,
                        style = textStyle,
                        background = colors.surface,
                        enabled = enabled,
                        isError = isError,
                        passwordVisible = passwordVisible,
                        placeholder = placeholder,
                        placeholderColor = colors.ink2.copy(alpha = if (isEink) 1f else 0.8f),
                        focusRequester = focusRequester,
                        onFocusChanged = { isFocused ->
                            if (focused && !isFocused) onFocusLost?.invoke()
                            focused = isFocused
                        },
                        modifier = Modifier.fillMaxWidth().height(FieldHeight - 6.dp),
                    )
                }
            }
        } else if (isSecure) {
            BasicSecureTextField(
                state = state,
                modifier = fieldModifier,
                enabled = enabled,
                textStyle = textStyle,
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = keyboardOptions,
                onKeyboardAction = { onKeyboardAction() },
                textObfuscationMode = if (passwordVisible) {
                    TextObfuscationMode.Visible
                } else {
                    TextObfuscationMode.Hidden
                },
                decorator = decorator,
            )
        } else {
            BasicTextField(
                state = state,
                modifier = fieldModifier,
                enabled = enabled,
                textStyle = textStyle,
                cursorBrush = SolidColor(colors.accent),
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = keyboardOptions,
                onKeyboardAction = { onKeyboardAction() },
                decorator = decorator,
            )
        }
        if (trailing != null) Box(Modifier.padding(end = 4.dp)) { trailing() }
    }
}

@Composable
private fun PasswordVisibilityToggle(
    isVisible: Boolean,
    onToggle: () -> Unit,
) {
    val passwordLabel = if (isVisible) stringResource(StringRes.login_hide_password) else stringResource(StringRes.login_show_password)
    EmberTooltip(passwordLabel) {
        IconButton(onClick = onToggle, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = if (isVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                contentDescription = passwordLabel,
                tint = Ember.colors.ink2,
            )
        }
    }
}

@Composable
private fun LoginNote(text: String) {
    Text(
        text = text,
        style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 22.sp),
        color = Ember.colors.ink,
    )
}

// The catalogue's Parrot Connector note and button, worded for Storyteller.
@Composable
private fun StorytellerConnectorNote() {
    Spacer(modifier = Modifier.height(10.dp))
    LoginNote(stringResource(StringRes.login_storyteller_connector_note))
    val url = catalogueConnectorStoreUrl() ?: return
    val uri = LocalUriHandler.current
    EmberButton(
        text = stringResource(StringRes.web_server_notice_get_connector_link),
        onClick = { runCatching { uri.openUri(url) } },
        modifier = Modifier.padding(top = 8.dp),
        style = EmberButtonStyle.Outline,
        compact = true,
    )
}

@Composable
private fun BrowserSignIn(
    isEnabled: Boolean,
    isInProgress: Boolean,
    onClick: () -> Unit,
) {
    val colors = Ember.colors
    Spacer(modifier = Modifier.height(16.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.weight(1f).height(1.dp).background(colors.line))
        Text(
            text = stringResource(StringRes.login_or_divider),
            style = Ember.type.meta.copy(fontSize = 14.sp),
            color = colors.ink2,
            modifier = Modifier.padding(horizontal = 14.dp),
        )
        Box(modifier = Modifier.weight(1f).height(1.dp).background(colors.line))
    }
    Spacer(modifier = Modifier.height(16.dp))
    EmberButton(
        text = stringResource(StringRes.login_browser_sign_in_button),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        style = EmberButtonStyle.Outline,
        enabled = isEnabled,
        loading = isInProgress,
        icon = Icons.AutoMirrored.Filled.OpenInNew,
    )
    Spacer(modifier = Modifier.height(12.dp))
    Text(
        text = stringResource(
            if (isInProgress) StringRes.login_oauth_waiting_message else StringRes.login_browser_sign_in_caption,
        ),
        style = Ember.type.meta.copy(fontSize = if (Ember.style.isEink) 14.sp else 13.sp),
        color = colors.ink2,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun AddressHelpSheet(
    serverName: String,
    onDismiss: () -> Unit,
    onGotIt: () -> Unit,
    popover: Boolean = false,
) {
    val colors = Ember.colors
    val steps = listOf(
        AnnotatedString(stringResource(StringRes.login_help_step_open, serverName)),
        boldExamples(
            text = stringResource(StringRes.login_help_step_copy, EXAMPLE_DOMAIN, EXAMPLE_LOCAL),
            bold = listOf(EXAMPLE_DOMAIN, EXAMPLE_LOCAL),
        ),
        boldExamples(
            text = stringResource(StringRes.login_help_step_paste, HTTPS_PREFIX),
            bold = listOf(HTTPS_PREFIX),
        ),
    )
    val body: @Composable () -> Unit = {
        Column(
            // "Got it" is the popover's one control: Tab and Shift+Tab stay on it, as in a dialog.
            modifier = if (popover) Modifier.fillMaxWidth().onPreviewKeyEvent { it.key == Key.Tab } else Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(top = 8.dp, bottom = 20.dp),
        ) {
            Text(
                text = stringResource(StringRes.login_help_title),
                style = Ember.type.cardTitle.copy(fontSize = 24.sp, lineHeight = 30.sp),
                color = colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(modifier = Modifier.height(16.dp))
            steps.forEachIndexed { index, step ->
                Row(modifier = Modifier.padding(bottom = 12.dp).semantics(mergeDescendants = true) {}) {
                    Text(
                        text = "${index + 1}.",
                        style = Ember.type.meta.copy(fontSize = 17.sp),
                        color = colors.ink,
                        modifier = Modifier.width(26.dp),
                    )
                    Text(
                        text = step,
                        style = Ember.type.meta.copy(fontSize = 17.sp, lineHeight = 25.sp),
                        color = colors.ink,
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(StringRes.login_help_note),
                style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = colors.ink2,
                modifier = Modifier
                    .fillMaxWidth()
                    .clipFill(colors.bg, RoundedCornerShape(14.dp))
                    .then(
                        if (Ember.style.isEink) {
                            Modifier.border(1.5.dp, colors.line, RoundedCornerShape(14.dp))
                        } else {
                            Modifier
                        },
                    )
                    .padding(14.dp),
            )
            Spacer(modifier = Modifier.height(20.dp))
            EmberButton(
                text = stringResource(StringRes.login_help_got_it),
                onClick = onGotIt,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (popover) EmberPopover(onDismiss = onDismiss) { body() } else EmberBottomSheet(onDismiss = onDismiss) { body() }
}

private fun boldExamples(text: String, bold: List<String>): AnnotatedString {
    return buildAnnotatedString {
        append(text)
        bold.forEach { example ->
            val start = text.indexOf(example)
            if (start >= 0) {
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, start + example.length)
            }
        }
    }
}
