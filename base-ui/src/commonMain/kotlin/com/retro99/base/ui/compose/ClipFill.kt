package com.retro99.base.ui.compose

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import com.retro99.base.ui.platform.isWebPlatform

/**
 * `clip(shape).background(color)`. On the web's first run a fill drawn inside a clip paints only its
 * rim (docs/web-night-fills-report.txt), so there the fill is drawn by shape before clipping. Android
 * and iPhone keep the clipped fill, pixel for pixel. ClipThenBackgroundSourceTest keeps the old pair out.
 */
fun Modifier.clipFill(color: Color, shape: Shape): Modifier =
    if (isWebPlatform()) background(color, shape).clip(shape) else clip(shape).background(color)

fun Modifier.clipFill(brush: Brush, shape: Shape): Modifier =
    if (isWebPlatform()) background(brush, shape).clip(shape) else clip(shape).background(brush)
