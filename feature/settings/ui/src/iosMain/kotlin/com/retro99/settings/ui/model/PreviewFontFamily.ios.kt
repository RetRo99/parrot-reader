package com.retro99.settings.ui.model

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit

@Composable
actual fun FontFamilyUiModel.toPreviewFontFamily(): FontFamily = when (cssValue) {
    FontFamilyUiModel.SERIF.cssValue -> FontFamily.Serif
    FontFamilyUiModel.MONOSPACE.cssValue,
    FontFamilyUiModel.IA_WRITER_DUOSPACE.cssValue,
    -> FontFamily.Monospace

    FontFamilyUiModel.CURSIVE.cssValue -> FontFamily.Cursive
    else -> FontFamily.SansSerif
}

@Composable
actual fun FontFamilyUiModel.toWeightedPreviewFontFamily(fontWeight: Double): FontFamily =
    toPreviewFontFamily()

@Composable
actual fun FontFamilyUiModel.browserDrawnLabel(text: String, fontSize: TextUnit, color: Color): ImageBitmap? = null
