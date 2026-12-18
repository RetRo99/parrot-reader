package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.buildAnnotatedString
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_chapter_mobile_data_message
import resources.translations.reader_voices_mobile_data_download_now
import resources.translations.reader_voices_mobile_data_not_now
import resources.translations.reader_voices_mobile_data_title

/** A tapped chapter download on a metered connection asks first, as a voice pack does (QA-BUG-0309). */
@Composable
internal fun ChapterMobileDataDialog(onConfirm: () -> Unit, onDecline: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDecline,
        title = stringResource(StringRes.reader_voices_mobile_data_title),
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.reader_voices_mobile_data_download_now),
                style = EmberDialogActionStyle.Neutral,
                onClick = onConfirm,
            ),
            EmberDialogAction(
                label = stringResource(StringRes.reader_voices_mobile_data_not_now),
                style = EmberDialogActionStyle.Main,
                onClick = onDecline,
            ),
        ),
        body = buildAnnotatedString { append(stringResource(StringRes.reader_chapter_mobile_data_message)) },
    )
}
