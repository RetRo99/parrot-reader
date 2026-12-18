package com.retro99.reader.ui.bridge

import androidx.compose.ui.graphics.toArgb
import com.retro99.base.bundledReaderFonts
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.matchAppPage
import com.retro99.reader.ui.model.resolved

data class EpubReaderCustomFont(
    val cssFamily: String,
    val filePath: String,
)

/**
 * Reader settings data class for iOS bridge.
 * This is a simple data holder that can be passed to Swift.
 * Add new settings properties here as needed.
 */
data class EpubReaderSettings(
    val fontSize: Double,
    val fontFamily: String,
    val fontWeight: Double,
    val textNormalization: Boolean,
    val theme: String,
    val matchAppBackgroundArgb: Int? = null,
    val lineHeight: Float,
    val paragraphSpacing: Double,
    val marginHorizontal: Int,
    val marginVertical: Int,
    val scrollMode: Boolean?,
    // 1 or 2 pages side by side. Web: as asked, null by the window's width; iPhone and iPad: as
    // shown, resolved by reflowPagesOnScreen (IosBookController.setPagesShown).
    val pagesPerScreen: Int? = null,
    val textAlign: String,
    val publisherStyles: Boolean,
    // Highlight color as ARGB Int value
    val highlightColorArgb: Int,
    // Underline color as ARGB Int value
    val underlineColorArgb: Int,
    val highlightStyle: String,
    val initialPosition: PositionUiModel?,
    val customFonts: List<EpubReaderCustomFont>,
) {
    /** What Readium is given ([ReadiumChoices]): the font, null for the book's own. */
    val readiumFontFamily: String? get() = ReadiumChoices.fontFamily(fontFamily)

    /** The weight override, null for the book's own. */
    val readiumFontWeight: Double? get() = ReadiumChoices.fontWeight(fontWeight)

    /** The phones' side margin factor. */
    val pageMargins: Double get() = ReadiumChoices.pageMargins(marginHorizontal)

    companion object {
        fun from(
            settings: ReaderSettingsUiModel,
            initialPosition: PositionUiModel? = null,
            customFonts: List<CustomReaderFontDomainModel> = emptyList(),
            appDark: Boolean = false,
            appEink: Boolean = false,
        ): EpubReaderSettings {
            return EpubReaderSettings(
                fontSize = settings.fontSize,
                fontFamily = settings.fontFamily,
                fontWeight = settings.fontWeight,
                textNormalization = settings.textNormalization,
                theme = settings.theme.resolved(appDark).name,
                matchAppBackgroundArgb = settings.theme.matchAppPage(appDark, appEink)?.toArgb(),
                lineHeight = settings.lineHeight,
                paragraphSpacing = settings.paragraphSpacing,
                marginHorizontal = settings.marginHorizontal,
                marginVertical = settings.marginVertical,
                scrollMode = settings.scrollMode,
                pagesPerScreen = settings.pagesPerScreen,
                textAlign = settings.textAlign.name,
                publisherStyles = settings.publisherStyles,
                highlightColorArgb = settings.highlightColor,
                underlineColorArgb = settings.underlineColor,
                highlightStyle = settings.highlightStyle.name,
                initialPosition = initialPosition,
                customFonts = customFonts.map {
                    EpubReaderCustomFont(
                        cssFamily = it.cssFamily,
                        filePath = it.filePath,
                    )
                },
            )
        }
    }
}

/**
 * Frame of the iOS navigator's visible WebView relative to the navigator root, and the root
 * size, in points. Produced by the Swift bridge; consumed by [com.retro99.reader.ui.navigator.IosBookController].
 */
data class EpubWebViewGeometry(
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
    val rootWidth: Double,
    val rootHeight: Double,
)

data class SearchResultLocator(
    val href: String,
    val type: String,
    val title: String?,
    val progression: Double?,
    val position: Int?,
    val totalProgression: Double?,
    val before: String?,
    val match: String?,
    val after: String?,
    val index: Int,
    val locatorJson: String,
)

/**
 * Table of contents item data class for iOS bridge.
 * This is a simple data holder that can be passed from Swift to Kotlin.
 */
data class TocItem(
    val href: String,
    val title: String,
    val level: Int,
)

/**
 * Position locator data class for iOS bridge.
 * This is a simple data holder that can be passed from Swift to Kotlin.
 */
data class PositionLocator(
    val href: String,
    val type: String,
    val title: String?,
    val progression: Double?,
    val position: Int?,
    val totalProgression: Double?,
    val cssSelector: String? = null,
)

/**
 * Playback state data class for iOS bridge.
 * This is a simple data holder that can be passed from Swift to Kotlin.
 */
data class PlaybackState(
    val isPlaying: Boolean,
    val currentPositionMs: Long,
    val durationMs: Long?,
)

/**
 * Audio locator data class for iOS bridge.
 * This is a simple data holder that can be passed from Swift to Kotlin.
 *
 * @param sentenceDurationMs The duration of the current sentence in milliseconds.
 *                           Used for pre-emptive page turn calculations.
 */
data class AudioLocator(
    val href: String,
    val type: String,
    val title: String?,
    val progression: Double?,
    val position: Int?,
    val totalProgression: Double?,
    val fragment: String?,
    val sentenceDurationMs: Long,
    /** The part of the element read aloud now, as the page has it, with its page text around it; null lights the whole element (RA-59). */
    val textHighlight: String? = null,
    val textBefore: String? = null,
    val textAfter: String? = null,
)

/** A saved highlight for the page, anchored by its text. */
data class SavedDecorationLocator(
    val id: String,
    val href: String,
    val type: String,
    val progression: Double?,
    val before: String?,
    val highlight: String,
    val after: String?,
    /** Fill blended onto the text, ARGB, alpha included. A transparent fill (e-ink) is only there
     *  to carry the taps: the rules and edge bars are drawn by the page script. */
    val fill: Int,
    /** The fill lands on a dark page: it lightens onto the glyphs instead of darkening them. */
    val darkPage: Boolean = false,
    /** The element holding the range (CSS path), so a repeated paragraph is marked at its own place; null when not measured. */
    val cssSelector: String? = null,
)

/**
 * A bundled reader font as the iPhone's Readium declares it: [file] (and [boldFile]) in the app's
 * reader-fonts/, the face claiming [minWeight]..[maxWeight] (400..400 for a static file).
 */
data class EpubBundledFont(
    val cssFamily: String,
    val file: String,
    val minWeight: Int,
    val maxWeight: Int,
    val boldFile: String?,
)

val epubBundledFonts: List<EpubBundledFont> = bundledReaderFonts.map {
    EpubBundledFont(it.cssFamily, it.file, it.weights?.first ?: 400, it.weights?.last ?: 400, it.boldFile)
}
