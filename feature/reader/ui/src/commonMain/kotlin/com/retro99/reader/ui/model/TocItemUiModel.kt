package com.retro99.reader.ui.model

/**
 * Represents a table of contents entry in the reader.
 *
 * @param href The href/link to navigate to this chapter
 * @param title The display title of the chapter
 * @param level The nesting level (0 for top-level, 1 for sub-chapters, etc.)
 * @param children Nested child entries for hierarchical TOC
 * @param place Set only on chapters Parrot found in the text (toc-fallback): where the title is
 *   in its file, so a jump lands there by its words when the page cannot place the anchor.
 */
data class TocItemUiModel(
    val href: String,
    val title: String,
    val level: Int = 0,
    val children: List<TocItemUiModel> = emptyList(),
    val place: TocPlace? = null,
)

/** A found chapter's title in its file: the share of the file's text before it, and its words. */
data class TocPlace(
    val progression: Double,
    val before: String,
    val highlight: String,
    val after: String,
)

