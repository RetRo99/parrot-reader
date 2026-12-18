package com.retro99.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.luminance
import com.retro99.base.ui.compose.Ember
import com.retro99.reader.ui.model.previewPage
import com.retro99.reader.ui.model.toUiModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.settings_reader_preview_sample

/** iOS shows a plain text sample; a Readium-rendered preview is Android-only for now. */
@Composable
internal actual fun ReaderSettingsPreviewPage(
    settings: ReaderSettingsDomainModel,
    showReadAloudHighlight: Boolean,
    modifier: Modifier,
) {
    val page = settings.toUiModel().theme.previewPage(
        appDark = Ember.colors.bg.luminance() < 0.5f,
        eink = Ember.style.isEink,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(page.background)
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Text(
            text = stringResource(StringRes.settings_reader_preview_sample),
            modifier = Modifier.fillMaxWidth(),
            style = TextStyle(
                fontSize = (16 * settings.fontSize).sp,
                textAlign = sampleTextAlign(settings.textAlign, settings.publisherStyles),
            ),
            color = page.text,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
