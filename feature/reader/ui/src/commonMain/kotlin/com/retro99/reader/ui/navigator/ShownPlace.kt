package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.ReaderSettingsUiModel

/**
 * The place last shown by its first words, as the native readers keep it. A reflow (text size, font,
 * a resize) goes back to it and [hold]s it: the page the reflow lands on starts earlier, and taking
 * that start would creep back a page on every round trip (100% to 125% and back). Only the reader's
 * own move ([release]), a jump ([forget]) or another chapter replaces it.
 */
internal class ShownPlace<T : Any> {
    var place: T? = null
        private set
    private var chapter: String? = null
    private var held = false

    /** Whether a reflow's place is still the one to go back to (the reader has not moved since). */
    val isHeld: Boolean get() = held

    /** A page shown in [chapter] starting at [shown]; returns the place to keep and save. */
    fun shown(chapter: String, shown: T?): T? {
        if (!held || this.chapter != chapter) {
            this.chapter = chapter
            place = shown
            held = false
        }
        return place
    }

    fun hold() {
        held = place != null
    }

    fun release() {
        held = false
    }

    fun forget() {
        place = null
        held = false
    }
}

/** Whether going from [old] to these settings lays the text out again (not only its colours). */
internal fun ReaderSettingsUiModel.reflowsFrom(old: ReaderSettingsUiModel): Boolean =
    fontSize != old.fontSize || fontFamily != old.fontFamily || fontWeight != old.fontWeight ||
        textNormalization != old.textNormalization || lineHeight != old.lineHeight ||
        paragraphSpacing != old.paragraphSpacing || marginHorizontal != old.marginHorizontal ||
        marginVertical != old.marginVertical || scrollMode != old.scrollMode ||
        pagesPerScreen != old.pagesPerScreen || textAlign != old.textAlign || publisherStyles != old.publisherStyles
