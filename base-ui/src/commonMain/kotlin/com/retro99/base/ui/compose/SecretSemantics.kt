package com.retro99.base.ui.compose

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString

/**
 * For a secure text field (BasicSecureTextField, OutlinedSecureTextField) whose text is hidden: the field draws
 * dots, but its accessibility node still carries the typed text, which a screen reader or uiautomator then reads.
 * Gives the node dots of the same length instead. Put it in front of the field's own modifiers.
 */
fun Modifier.maskedSecret(state: TextFieldState, hidden: Boolean = true): Modifier =
    if (!hidden) this else semantics { editableText = AnnotatedString("•".repeat(state.text.length)) }
