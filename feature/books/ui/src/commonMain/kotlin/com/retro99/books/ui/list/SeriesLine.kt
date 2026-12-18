package com.retro99.books.ui.list

import com.retro99.books.domain.formatSeriesNumber

/** The arguments of a Library row's series line ("%1$s #%2$s"): the name, and the number when the book has one. */
internal fun seriesLineArgs(name: String, position: Double?): List<String> =
    if (position == null) listOf(name) else listOf(name, formatSeriesNumber(position))
