package com.retro99.reader.ui.audiobook

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.retro99.base.ui.compose.EmberSheetTitle
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberDialogFrame
import com.retro99.base.ui.platform.hasFinePointer
import com.retro99.base.ui.platform.isWebPlatform

@Composable
internal fun AudiobookSheet(
    onDismiss: () -> Unit,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    if (isWebPlatform() && hasFinePointer() && windowWidth >= 600.dp) {
        EmberDialogFrame(onDismiss = onDismiss, footer = footer, content = content)
    } else {
        EmberBottomSheet(onDismiss = onDismiss, footer = footer, content = content)
    }
}

@Composable
internal fun AudiobookSheetHeading(text: String, modifier: Modifier = Modifier, requestFocus: Boolean = true) {
    if (!requestFocus) {
        EmberSheetTitle(text, modifier)
        return
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    EmberSheetTitle(text, modifier.focusRequester(focus).focusable())
}
