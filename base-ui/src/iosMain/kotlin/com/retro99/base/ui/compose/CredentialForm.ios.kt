package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.unit.Dp

// No HTML here: the fields draw as they always have (CredentialForm.kt).
@Composable
actual fun rememberCredentialForm(
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    newPassword: Boolean,
    emailUsername: Boolean,
    repeatPassword: String,
    onRepeatPasswordChange: (String) -> Unit,
): CredentialForm {
    val submit = rememberUpdatedState(onSubmit)
    return remember { object : CredentialForm { override fun submit() = submit.value() } }
}

@Composable
actual fun CredentialFormArea(form: CredentialForm, spacing: Dp, inPopup: Boolean, content: @Composable () -> Unit) = content()
