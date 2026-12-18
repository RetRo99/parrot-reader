package com.retro99.reader.ui.reader.saved

import com.retro99.saved.ui.selection.SelectionShortcut

/** Keep unavailable actions out of both the saved row and More. Exact names can open the local dictionary. */
internal fun selectionAvailableShortcuts(
    singleWord: Boolean, knownName: Boolean, listen: Boolean, translate: Boolean, sentence: Boolean,
    thisIs: Boolean, ask: Boolean, pronunciation: Boolean,
): List<SelectionShortcut> = SelectionShortcut.entries.filter { action ->
    when (action) {
        SelectionShortcut.LookUp -> singleWord || knownName
        SelectionShortcut.SaveWord -> singleWord
        SelectionShortcut.Listen -> listen
        SelectionShortcut.Translate -> translate
        SelectionShortcut.TranslateSentence -> sentence
        SelectionShortcut.ThisIs -> thisIs
        SelectionShortcut.Ask -> ask
        SelectionShortcut.FixPronunciation -> pronunciation
        else -> true
    }
}

/**
 * More opens away from the selection: the toolbar keeps the side the one-row toolbar took (below the selection it grows
 * down, above it grows up) and flips if it no longer fits. For a selection without usable space on either
 * side, dock the card at the edge with more room. [collapsedHeight] is the height before More opened.
 */
internal fun selectionToolbarYOpen(
    top: Int, bottom: Int, height: Int, collapsedHeight: Int, availableTop: Int, availableBottom: Int, aboveGap: Int, belowGap: Int,
): Int {
    val belowY = bottom + belowGap
    val aboveY = top - aboveGap - height
    val belowFits = belowY >= availableTop && belowY + height <= availableBottom
    val aboveFits = aboveY >= availableTop && top - aboveGap <= availableBottom
    val rowBelow = belowY >= availableTop && belowY + collapsedHeight <= availableBottom
    val rowAbove = !rowBelow && top - aboveGap - collapsedHeight >= availableTop && top - aboveGap <= availableBottom
    return when {
        !belowFits && !aboveFits -> if (top - aboveGap - availableTop > availableBottom - belowY) {
            availableTop
        } else (availableBottom - height).coerceAtLeast(availableTop)
        rowBelow -> if (belowFits) belowY else aboveY
        rowAbove -> if (aboveFits) aboveY else belowY
        else -> (availableBottom - height).coerceAtLeast(availableTop) // a page-long selection: nowhere clear to go
    }
}

/** Bound the whole card, including its padding and pinned action, before measuring the scrollable list. */
internal fun selectionMoreCardHeight(top: Int, bottom: Int, minimum: Int, availableTop: Int, availableBottom: Int, aboveGap: Int, belowGap: Int): Int {
    val readerHeight = (availableBottom - availableTop).coerceAtLeast(0)
    val adjacent = maxOf(availableBottom - bottom - belowGap, top - aboveGap - availableTop).coerceIn(0, readerHeight)
    return if (adjacent >= minimum) adjacent else readerHeight
}

internal enum class LookUpTarget { Sheet, OutsideApp }

/** Look up always opens Parrot's sheet; only the person's own choice of another dictionary app sends it outside. */
internal fun lookUpTarget(showsBuiltInDefinition: Boolean): LookUpTarget =
    if (showsBuiltInDefinition) LookUpTarget.Sheet else LookUpTarget.OutsideApp

/** What the Look up sheet shows: the wait, the entry, or what the built-in dictionary cannot give. */
internal sealed interface LookUpBody {
    data object Loading : LookUpBody
    data class Entry(val entry: com.retro99.dictionary.DictionaryEntry) : LookUpBody
    data class Message(val state: com.retro99.dictionary.DefinitionState) : LookUpBody
}

internal fun lookUpBody(loading: Boolean, definition: com.retro99.dictionary.DefinitionState?, word: String): LookUpBody = when {
    loading -> LookUpBody.Loading
    definition is com.retro99.dictionary.DefinitionState.Found -> LookUpBody.Entry(definition.entry)
    else -> LookUpBody.Message(definition ?: com.retro99.dictionary.DefinitionState.NotFound(word))
}
