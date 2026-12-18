package com.retro99.cloudaccount.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.maskedSecret
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.base.ui.compose.CredentialFormArea
import com.retro99.base.ui.compose.CredentialInput
import com.retro99.base.ui.compose.LocalCredentialInputs
import com.retro99.base.ui.compose.rememberCredentialForm
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.cloudaccount.domain.CloudAccountException
import com.retro99.translations.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.*

enum class PasswordResetOutcome { Sent, Offline }

/** Any answer says the same, so the dialog never tells whether the address has an account; only being offline is shown. */
internal suspend fun requestCloudPasswordReset(email: String, send: suspend (String) -> Unit): PasswordResetOutcome = try {
    send(email.trim())
    PasswordResetOutcome.Sent
} catch (error: CancellationException) {
    throw error
} catch (_: CloudAccountException.NetworkUnavailable) {
    PasswordResetOutcome.Offline
} catch (_: Exception) {
    PasswordResetOutcome.Sent
}

enum class NewPasswordProblem { TooShort, Mismatch }

// The auth server's minimum_password_length (6 by default; Create account has no rule of its own).
private const val MIN_PASSWORD_LENGTH = 6

internal fun newPasswordProblem(password: String, repeated: String): NewPasswordProblem? = when {
    password.length < MIN_PASSWORD_LENGTH -> NewPasswordProblem.TooShort
    password != repeated -> NewPasswordProblem.Mismatch
    else -> null
}

internal fun newPasswordFailure(error: Exception): StringResource = when (error) {
    is CloudAccountException.RecoveryLinkExpired -> StringRes.parrot_cloud_new_password_expired
    is CloudAccountException.NetworkUnavailable -> StringRes.parrot_cloud_offline_sign_in
    is CloudAccountException.WeakPassword -> StringRes.parrot_cloud_weak_password
    is CloudAccountException.SamePassword -> StringRes.parrot_cloud_new_password_same
    else -> StringRes.cloud_account_generic_error
}

/**
 * Where a password reset link lands (the web app). [expired]: the link came back refused.
 * [onSave] sets the password with the link's token. Expired links use [onRequestReset].
 * [onOpenParrot] leaves an expired link. [onDone] leads on to sign in after a successful change.
 */
@Composable
fun SetNewPasswordScreen(
    expired: Boolean,
    email: String,
    onSave: suspend (String) -> Unit,
    onRequestReset: suspend (String) -> Unit,
    onOpenParrot: () -> Unit,
    onDone: () -> Unit,
) {
    val password = remember { TextFieldState() }
    val repeated = remember { TextFieldState() }
    var saving by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<StringResource?>(null) }
    var resetDialog by remember { mutableStateOf<PasswordResetDialog?>(null) }
    val resetEmail = remember { TextFieldState(email) }
    val linkExpired = expired || failure == StringRes.parrot_cloud_new_password_expired
    var showProblem by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val problem = newPasswordProblem(password.text.toString(), repeated.text.toString())
    val save = {
        showProblem = true
        if (problem == null && !saving && !linkExpired) {
            saving = true
            failure = null
            scope.launch {
                failure = try {
                    onSave(password.text.toString())
                    saved = true
                    null
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    newPasswordFailure(error)
                }
                saving = false
            }
        }
    }
    // The web gives both fields to the browser's password manager as a new-password form.
    val credentialForm = rememberCredentialForm(
        username = email, // not shown: gives the password manager the login this new password replaces
        onUsernameChange = {},
        password = password.text.toString(),
        onPasswordChange = { password.setTextAndPlaceCursorAtEnd(it) },
        onSubmit = { save() },
        newPassword = true,
        repeatPassword = repeated.text.toString(),
        onRepeatPasswordChange = { repeated.setTextAndPlaceCursorAtEnd(it) },
    )
    Column(
        Modifier.fillMaxSize().background(Ember.colors.bg).verticalScroll(rememberScrollState())
            .centredMaxWidth(contentMaxWidth).padding(horizontal = 20.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(StringRes.parrot_cloud_new_password_title), Modifier.semantics { heading() },
            style = Ember.type.screenTitle, color = Ember.colors.ink)
        val message = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        when {
            saved -> {
                EmberMessageBox(stringResource(StringRes.parrot_cloud_new_password_saved), message)
                EmberButton(stringResource(StringRes.cloud_account_sign_in), onDone, Modifier.fillMaxWidth())
            }
            linkExpired -> {
                EmberMessageBox(stringResource(StringRes.parrot_cloud_new_password_expired), message, isError = true)
                EmberButton(
                    stringResource(StringRes.parrot_cloud_reset_request_again),
                    { resetDialog = PasswordResetDialog() },
                    Modifier.fillMaxWidth(),
                )
                EmberButton(
                    stringResource(StringRes.web_landing_open_short),
                    onOpenParrot,
                    Modifier.fillMaxWidth(),
                    style = EmberButtonStyle.Outline,
                )
            }
            else -> {
                CredentialFormArea(credentialForm, spacing = 12.dp) {
                    NewPasswordField(stringResource(StringRes.parrot_cloud_new_password_label), password, !saving, ImeAction.Next, CredentialInput.Password) {}
                    NewPasswordField(stringResource(StringRes.parrot_cloud_new_password_repeat), repeated, !saving, ImeAction.Done, CredentialInput.RepeatPassword) { save() }
                }
                problem?.takeIf { showProblem }?.let {
                    Text(stringResource(if (it == NewPasswordProblem.TooShort) StringRes.parrot_cloud_new_password_short else StringRes.parrot_cloud_new_password_mismatch),
                        message, color = Ember.colors.destructive, style = Ember.type.meta.copy(fontSize = 15.sp))
                }
                failure?.let { EmberMessageBox(stringResource(it), message, isError = true) }
                EmberButton(stringResource(if (saving) StringRes.parrot_cloud_new_password_saving else StringRes.parrot_cloud_new_password_save),
                    { credentialForm.submit() }, Modifier.fillMaxWidth(), enabled = !saving)
            }
        }
    }
    resetDialog?.let { dialog ->
        PasswordResetDialog(
            dialog = dialog,
            emailState = resetEmail,
            onSend = {
                val address = resetEmail.text.toString()
                if (address.isValidCloudAccountEmail() && resetDialog?.isSending == false) {
                    resetDialog = PasswordResetDialog(isSending = true)
                    scope.launch {
                        val outcome = requestCloudPasswordReset(address, onRequestReset)
                        resetDialog = PasswordResetDialog(outcome = outcome)
                    }
                }
            },
            onDismiss = { resetDialog = null },
        )
    }
}

@Composable
private fun NewPasswordField(label: String, state: TextFieldState, enabled: Boolean, imeAction: ImeAction, webInput: CredentialInput, onAction: () -> Unit) {
    EmberSectionLabel(label)
    val credentialInputs = LocalCredentialInputs.current
    if (credentialInputs != null) WebCloudField(credentialInputs, state, webInput, label, enabled, isError = false, modifier = Modifier.fillMaxWidth())
    else OutlinedSecureTextField(
        state = state,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        colors = cloudFieldColors(),
        textStyle = Ember.type.meta.copy(fontSize = 15.sp),
        modifier = Modifier.fillMaxWidth().maskedSecret(state).semantics { contentDescription = label },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction, autoCorrectEnabled = false),
        onKeyboardAction = { onAction() },
    )
}
