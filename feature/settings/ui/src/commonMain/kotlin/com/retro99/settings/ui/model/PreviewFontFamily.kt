package com.retro99.settings.ui.model

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit

@Composable
expect fun FontFamilyUiModel.toPreviewFontFamily(): FontFamily

@Composable
expect fun FontFamilyUiModel.toWeightedPreviewFontFamily(fontWeight: Double): FontFamily

/**
 * Web: [text] as the browser draws it in a generic family (serif, cursive, ...), whose face it
 * keeps to itself, so Compose has no bytes to draw it from. Null where Compose draws the chip.
 */
@Composable
expect fun FontFamilyUiModel.browserDrawnLabel(text: String, fontSize: TextUnit, color: Color): ImageBitmap?
