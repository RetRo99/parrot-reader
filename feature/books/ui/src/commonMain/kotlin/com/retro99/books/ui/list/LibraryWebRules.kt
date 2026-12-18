package com.retro99.books.ui.list

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberDayStyle
import com.retro99.base.ui.compose.EmberStyle

// Web Library rules (dfix-web, QA-BUG-2394), here so host tests reach them: web/app has no tests.

/** Library covers are flat on web and in Day. */
internal fun libraryCoverElevation(style: EmberStyle, web: Boolean): Dp =
    if (web || style == EmberDayStyle) 0.dp else style.coverElevation
