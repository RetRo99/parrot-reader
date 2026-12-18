package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/** The inputs of a sign-in form. [RepeatPassword]: a new password typed again (a new-password form). */
enum class CredentialInput { Username, Password, RepeatPassword }

/**
 * A sign-in form's username and password, so the web can give a browser's password manager a
 * real HTML form (docs/web-password-manager-plan.md). On Android and iPhone it does nothing: the
 * fields draw as they always have, and [submit] is the screen's sign-in.
 */
@Stable
interface CredentialForm {
    /** What the screen's sign-in or save button does. On the web it goes through the form's submit. */
    fun submit()
}

/** The web form inside a [CredentialFormArea], for the fields to put their inputs in; null elsewhere. */
val LocalCredentialInputs = staticCompositionLocalOf<CredentialInputs?> { null }

/** Where a field's HTML input goes (web only). */
@Stable
interface CredentialInputs {
    /**
     * Drawn in place of a text field's text: the HTML [input] shows through here, in [style] on
     * [background]. [onFocusChanged] reports the input's focus, for the field's outline.
     * [placeholderFontSize]: the placeholder's size when it is not [style]'s.
     */
    @Composable
    fun Slot(
        input: CredentialInput,
        label: String,
        style: TextStyle,
        background: Color,
        enabled: Boolean,
        isError: Boolean,
        passwordVisible: Boolean,
        placeholder: String?,
        placeholderColor: Color,
        focusRequester: FocusRequester?,
        onFocusChanged: (Boolean) -> Unit,
        modifier: Modifier,
        placeholderFontSize: TextUnit = TextUnit.Unspecified,
    )
}

/**
 * [newPassword]: the password is a new one (create an account, set a new password), so a password
 * manager offers to make and save one; it can change while the form shows, the values stay.
 * [emailUsername]: the username is an email address. [repeatPassword]: the
 * [CredentialInput.RepeatPassword] input's value, for a form that asks for the new password twice.
 */
@Composable
expect fun rememberCredentialForm(
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    newPassword: Boolean = false,
    emailUsername: Boolean = false,
    repeatPassword: String = "",
    onRepeatPasswordChange: (String) -> Unit = {},
): CredentialForm

/**
 * The part of the screen holding both fields of [form]: [content] is the screen's own rows, as they
 * are. Elsewhere they go into the layout around it unchanged. On the web they go into one column
 * ([spacing] apart, as the layout around them spaces its rows) with the HTML form under it, and
 * the fields inside put their inputs in that form ([LocalCredentialInputs]). [inPopup]: the area is
 * in a dialog or sheet, so the web's Tab order keeps its inputs while the popup holds the focus.
 */
@Composable
expect fun CredentialFormArea(form: CredentialForm, spacing: Dp = 0.dp, inPopup: Boolean = false, content: @Composable () -> Unit)
