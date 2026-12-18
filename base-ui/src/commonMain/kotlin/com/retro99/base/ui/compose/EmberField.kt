package com.retro99.base.ui.compose

import com.retro99.base.ui.replay.noSessionReplay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Ember text field: label above, 52dp high, 16dp radius. Focus draws a 2dp `accent`
 * border; an error draws a 2dp `err` border with one sentence under the field; E-ink
 * keeps a 2dp `line` border.
 */
@Composable
fun EmberTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    helperText: String? = null,
    isError: Boolean = false,
    errorText: String? = null,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    focusRequester: FocusRequester? = null,
    labelStyle: TextStyle = Ember.type.meta.copy(fontSize = 13.sp),
    /** Several lines: [minLines] tall, growing to [maxLines], then it scrolls. */
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    /** A short note right of the label, such as a character count; [labelNoteIsError] colours it. */
    labelNote: String? = null,
    labelNoteIsError: Boolean = false,
    /** What a screen reader says after the label, such as "312 of 4,000 characters". */
    stateText: String? = null,
    /** False when the screen shows [errorText] elsewhere (under a row of fields); TalkBack still reads it here. */
    showsErrorText: Boolean = true,
    /** Dots for a secret, such as an access token. */
    visualTransformation: VisualTransformation = VisualTransformation.None,
    /** A 48dp button inside the field's end, such as Show / Hide. */
    trailing: (@Composable () -> Unit)? = null,
    /** On the web, inside a [CredentialFormArea]: drawn as that form's HTML input. */
    webInput: CredentialInput? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    val borderWidth = when {
        isError || focused || Ember.style.isEink -> 2.dp
        else -> 1.dp
    }
    val borderColor = when {
        isError -> Ember.colors.destructive
        focused -> Ember.colors.accent
        // `line` is 1.2-1.4:1 on surface and bg; a field's edge needs 3:1 (WCAG 1.4.11).
        else -> if (Ember.style.isEink) Ember.colors.line else Ember.colors.ink2
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = label,
                style = labelStyle,
                color = Ember.colors.ink2,
                // The field itself carries the label, so TalkBack names the edit box and reads it once.
                modifier = Modifier.weight(1f).noSessionReplay().clearAndSetSemantics {},
            )
            if (labelNote != null) {
                Text(
                    text = labelNote,
                    style = Ember.type.meta.copy(fontSize = 13.sp),
                    color = if (labelNoteIsError) Ember.colors.destructive else Ember.colors.ink2,
                    modifier = Modifier.noSessionReplay().clearAndSetSemantics {},
                )
            }
        }
        val textStyle = Ember.type.meta.copy(
            fontSize = 15.sp,
            fontWeight = FontWeight.Normal,
            color = Ember.colors.ink,
        )
        val decoration: @Composable (@Composable () -> Unit) -> Unit = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clipFill(Ember.colors.surface, shape)
                    .border(borderWidth, borderColor, shape)
                    .padding(start = 16.dp, end = if (trailing != null) 4.dp else 16.dp, top = if (singleLine) 0.dp else 14.dp, bottom = if (singleLine) 0.dp else 14.dp),
                contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
            ) {
                if (trailing == null) {
                    innerTextField()
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { innerTextField() }
                        trailing()
                    }
                }
            }
        }
        val credentialInputs = LocalCredentialInputs.current
        if (webInput != null && credentialInputs != null) decoration {
            credentialInputs.Slot(
                input = webInput,
                label = label,
                style = textStyle,
                background = Ember.colors.surface,
                enabled = enabled,
                isError = isError,
                passwordVisible = visualTransformation == VisualTransformation.None,
                placeholder = null,
                placeholderColor = Ember.colors.ink2,
                focusRequester = focusRequester,
                onFocusChanged = { focused = it },
                modifier = Modifier.fillMaxWidth().height(46.dp),
            )
        } else BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            textStyle = textStyle,
            cursorBrush = SolidColor(Ember.colors.accent),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = visualTransformation,
            modifier = Modifier
                .fillMaxWidth()
                // What the reader types stays out of a session recording (a Compose field has no mask of its own).
                .noSessionReplay()
                // At least 52dp: grows with large text instead of clipping it.
                .heightIn(min = 52.dp)
                .semantics {
                    contentDescription = label
                    if (stateText != null) stateDescription = stateText
                    if (isError && errorText != null) error(errorText)
                }
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .onFocusChanged { focused = it.isFocused },
            decorationBox = decoration,
        )
        val supporting = when {
            isError && errorText != null && showsErrorText -> errorText to Ember.colors.destructive
            helperText != null -> helperText to Ember.colors.ink2
            else -> null
        }
        if (supporting != null) {
            Text(
                text = supporting.first,
                style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 18.sp),
                color = supporting.second,
                // An error under the field appears while typing or on submit: TalkBack reads it.
                modifier = if (isError) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
            )
        }
    }
}
