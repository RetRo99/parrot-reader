package com.retro99.base.ui.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/** A stored ARGB colour as CSS, keeping its own alpha. */
fun Int.argbToCss(): String =
    "rgba(${(this shr 16) and 0xFF}, ${(this shr 8) and 0xFF}, ${this and 0xFF}, ${((this ushr 24) and 0xFF) / 255.0})"

fun Color.toCss(): String = toArgb().argbToCss()
