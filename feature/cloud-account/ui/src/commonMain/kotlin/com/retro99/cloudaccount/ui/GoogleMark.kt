package com.retro99.cloudaccount.ui

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** A plain letter G (an open ring and a bar), drawn in the button's own colour; the Google logo itself is not ours to redraw. */
internal val GoogleMark: ImageVector = ImageVector.Builder(
    name = "GoogleMark", defaultWidth = 18.dp, defaultHeight = 18.dp, viewportWidth = 24f, viewportHeight = 24f,
).apply {
    path(stroke = SolidColor(androidx.compose.ui.graphics.Color.Black), strokeLineWidth = 3f, strokeLineCap = StrokeCap.Butt) {
        moveTo(20.5f, 7.5f)
        arcTo(9f, 9f, 0f, true, false, 21f, 12f)
        lineTo(12.5f, 12f)
    }
}.build()
