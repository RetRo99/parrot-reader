package com.retro99.reader.ui.model

import androidx.compose.ui.graphics.Color
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.reader.ui.bridge.webPageColours
import com.retro99.reader.domain.model.ChapterProgressDisplayMode
import com.retro99.reader.domain.model.HighlightStyle
import com.retro99.reader.domain.model.NavigationAction
import com.retro99.reader.domain.model.ProgressBarPosition
import com.retro99.reader.domain.model.ProgressIndicatorMode
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.model.showsPrepareAutoOnNotice
import com.retro99.reader.domain.model.ReaderSettingsDomainModel.Companion.DEFAULT_DOUBLE_TAP_TIMEOUT_MS
import com.retro99.reader.domain.model.ReaderSettingsDomainModel.Companion.DEFAULT_HIGHLIGHT_COLOR
import com.retro99.reader.domain.model.ReaderSettingsDomainModel.Companion.DEFAULT_READING_SPEED_WPM
import com.retro99.reader.domain.model.ReaderSettingsDomainModel.Companion.DEFAULT_UNDERLINE_COLOR
import com.retro99.reader.domain.model.ReaderTextAlign
import com.retro99.reader.domain.model.ReaderTheme

data class ReaderSettingsUiModel(
    val fontSize: Double = 1.0,
    val fontFamily: String = "default",
    val fontWeight: Double = 1.0,
    val textNormalization: Boolean = false,
    val theme: ReaderThemeUi = ReaderThemeUi.SYSTEM,
    val lineHeight: Float = 1.5f,
    val paragraphSpacing: Double = 0.0,
    val marginHorizontal: Int = 16,
    val marginVertical: Int = 16,
    val scrollMode: Boolean? = null,
    val pagesPerScreen: Int? = null,
    val textAlign: ReaderTextAlignUi = ReaderTextAlignUi.START,
    // When true, uses publisher's CSS styles. When false, allows custom lineHeight, textAlign, etc.
    val publisherStyles: Boolean = true,
    // Media playback settings for ReadAloud books
    val playbackSpeed: Float = 1.0f,
    val audiobookSpeed: Float = 1.0f,
    val volume: Float = 1.0f,
    val ttsVoiceId: String? = null,
    val ttsRate: Float = 1.0f,
    val ttsPitch: Float = 1.0f,
    val ttsEnabled: Boolean = false,
    val saveAudioWhileListening: Boolean = true,
    /** Read only: the Listening sheet's one-time line; saved through the domain model, not this one. */
    val showsPrepareAutoOnNotice: Boolean = false,
    // Highlight color for ReadAloud text highlighting (ARGB Int value)
    val highlightColor: Int = DEFAULT_HIGHLIGHT_COLOR,
    // Underline color for ReadAloud text highlighting (ARGB Int value)
    val underlineColor: Int = DEFAULT_UNDERLINE_COLOR,
    // Highlight style for ReadAloud text highlighting
    val highlightStyle: ReadAloudHighlightStyle = ReadAloudHighlightStyle.HIGHLIGHT,
    // Progress bar visibility: true = always, null = on tap (with controls), false = never
    val showProgressBar: Boolean? = true,
    // Chapter progress display mode: NONE, PERCENTAGE, RELATIVE, or FIXED
    val chapterProgressDisplayMode: ChapterProgressDisplayMode = ChapterProgressDisplayMode.RELATIVE,
    // Whether to show total book progress
    val showTotalProgress: Boolean = true,
    // Whether the page counter counts the whole book (print pages when the book has them)
    val showBookPages: Boolean = true,
    // Progress indicator mode: NONE, CHAPTER, or BOOK
    val progressIndicatorMode: ProgressIndicatorMode = ProgressIndicatorMode.CHAPTER,
    // Progress bar position: TOP or BOTTOM
    val progressBarPosition: ProgressBarPosition = ProgressBarPosition.BOTTOM,
    // Whether to hide system bars (status bar, navigation bar) for immersive reading
    val fullscreenMode: Boolean = false,
    // Whether to show current time in the progress bar
    val showCurrentTime: Boolean = true,
    // Whether to show estimated reading time for the current chapter
    val showReadingTime: Boolean = true,
    // Reading speed in words per minute (used for reading time estimation)
    val readingSpeedWpm: Int = DEFAULT_READING_SPEED_WPM,
    // Volume button navigation settings (for Onyx Boox e-readers)
    // Whether volume buttons are used for page navigation (only applies to ebooks, not read-aloud)
    val volumeButtonsEnabled: Boolean = false,
    // Action for volume up button
    val volumeUpAction: NavigationAction = NavigationAction.NEXT_PAGE,
    // Action for volume down button
    val volumeDownAction: NavigationAction = NavigationAction.PREVIOUS_PAGE,
    // Whether tap navigation is enabled (tap left/right sides of screen to turn pages)
    val tapNavigationEnabled: Boolean = true,
    // Action for left tap
    val leftTapAction: NavigationAction = NavigationAction.PREVIOUS_PAGE,
    // Action for right tap
    val rightTapAction: NavigationAction = NavigationAction.NEXT_PAGE,
    // Double-tap timeout in milliseconds
    val doubleTapTimeoutMs: Int = DEFAULT_DOUBLE_TAP_TIMEOUT_MS,
    // Audio progress bar visibility for ReadAloud: null = on tap (with controls), false = never
    val showAudioProgressBar: Boolean? = null,
    // Whether to keep the screen awake while ReadAloud audio is playing
    val keepScreenOnDuringAudio: Boolean = true,
    // Whether book search hides matches past the furthest page read (spoiler protection)
    val hideSearchResultsAhead: Boolean = true,
    // Days away before "Previously..." is offered on reopening; 0 turns it off
    val previouslyDays: Int = 7,
)

typealias ReaderThemeUi = ReaderTheme

typealias ReaderTextAlignUi = ReaderTextAlign

/**
 * Preset highlight colors for quick selection.
 * Each color has an associated ARGB value for rendering.
 */
object PresetHighlightColors {
    val YELLOW = 0x80FFEB3B.toInt()
    val GREEN = 0x8081C784.toInt()
    val BLUE = 0x8064B5F6.toInt()
    val PINK = 0x80F48FB1.toInt()
    val ORANGE = 0x80FFB74D.toInt()

    val all = listOf(YELLOW, GREEN, BLUE, PINK, ORANGE)
}

/**
 * Available highlight styles for ReadAloud text highlighting.
 */
enum class ReadAloudHighlightStyle {
    /** Background highlight only */
    HIGHLIGHT,

    /** Background highlight with underline */
    HIGHLIGHT_UNDERLINE,

    /** Underline only (no background highlight) */
    UNDERLINE,
}

fun ReaderSettingsDomainModel.toUiModel(): ReaderSettingsUiModel = ReaderSettingsUiModel(
    fontSize = fontSize,
    fontFamily = fontFamily,
    fontWeight = fontWeight,
    textNormalization = textNormalization,
    theme = theme,
    lineHeight = lineHeight,
    paragraphSpacing = paragraphSpacing,
    marginHorizontal = marginHorizontal,
    marginVertical = marginVertical,
    scrollMode = scrollMode,
    pagesPerScreen = pagesPerScreen,
    textAlign = textAlign,
    publisherStyles = publisherStyles,
    playbackSpeed = playbackSpeed,
    audiobookSpeed = audiobookSpeed,
    volume = volume,
    ttsVoiceId = ttsVoiceId,
    ttsRate = ttsRate,
    ttsPitch = ttsPitch,
    ttsEnabled = ttsEnabled,
    saveAudioWhileListening = saveAudioWhileListening,
    showsPrepareAutoOnNotice = showsPrepareAutoOnNotice,
    highlightColor = highlightColor,
    underlineColor = underlineColor,
    highlightStyle = highlightStyle.toUiHighlightStyle(),
    showProgressBar = showProgressBar,
    chapterProgressDisplayMode = chapterProgressDisplayMode,
    showTotalProgress = showTotalProgress,
    showBookPages = showBookPages,
    progressIndicatorMode = progressIndicatorMode,
    progressBarPosition = progressBarPosition,
    fullscreenMode = fullscreenMode,
    showCurrentTime = showCurrentTime,
    showReadingTime = showReadingTime,
    readingSpeedWpm = readingSpeedWpm,
    volumeButtonsEnabled = volumeButtonsEnabled,
    volumeUpAction = volumeUpAction,
    volumeDownAction = volumeDownAction,
    tapNavigationEnabled = tapNavigationEnabled,
    leftTapAction = leftTapAction,
    rightTapAction = rightTapAction,
    doubleTapTimeoutMs = doubleTapTimeoutMs,
    showAudioProgressBar = showAudioProgressBar,
    keepScreenOnDuringAudio = keepScreenOnDuringAudio,
    hideSearchResultsAhead = hideSearchResultsAhead,
    previouslyDays = previouslyDays,
)

fun ReaderSettingsUiModel.toDomainModel(): ReaderSettingsDomainModel = ReaderSettingsDomainModel(
    fontSize = fontSize,
    fontFamily = fontFamily,
    fontWeight = fontWeight,
    textNormalization = textNormalization,
    theme = theme,
    lineHeight = lineHeight,
    paragraphSpacing = paragraphSpacing,
    marginHorizontal = marginHorizontal,
    marginVertical = marginVertical,
    scrollMode = scrollMode,
    pagesPerScreen = pagesPerScreen,
    textAlign = textAlign,
    publisherStyles = publisherStyles,
    playbackSpeed = playbackSpeed,
    audiobookSpeed = audiobookSpeed,
    volume = volume,
    ttsVoiceId = ttsVoiceId,
    ttsRate = ttsRate,
    ttsPitch = ttsPitch,
    ttsEnabled = ttsEnabled,
    saveAudioWhileListening = saveAudioWhileListening,
    highlightColor = highlightColor,
    underlineColor = underlineColor,
    highlightStyle = highlightStyle.toDomainHighlightStyle(),
    showProgressBar = showProgressBar,
    chapterProgressDisplayMode = chapterProgressDisplayMode,
    showTotalProgress = showTotalProgress,
    showBookPages = showBookPages,
    progressIndicatorMode = progressIndicatorMode,
    progressBarPosition = progressBarPosition,
    fullscreenMode = fullscreenMode,
    showCurrentTime = showCurrentTime,
    showReadingTime = showReadingTime,
    readingSpeedWpm = readingSpeedWpm,
    volumeButtonsEnabled = volumeButtonsEnabled,
    volumeUpAction = volumeUpAction,
    volumeDownAction = volumeDownAction,
    tapNavigationEnabled = tapNavigationEnabled,
    leftTapAction = leftTapAction,
    rightTapAction = rightTapAction,
    doubleTapTimeoutMs = doubleTapTimeoutMs,
    showAudioProgressBar = showAudioProgressBar,
    keepScreenOnDuringAudio = keepScreenOnDuringAudio,
    hideSearchResultsAhead = hideSearchResultsAhead,
    previouslyDays = previouslyDays,
)

/** The reader's UI model holds only some settings: the rest are kept as last saved, never reset to defaults. */
fun ReaderSettingsUiModel.toDomainModelKeeping(latest: ReaderSettingsDomainModel): ReaderSettingsDomainModel =
    toDomainModel().copy(
        ttsVoiceId = latest.ttsVoiceId,
        ttsRate = latest.ttsRate,
        ttsPitch = latest.ttsPitch,
        ttsEnabled = latest.ttsEnabled,
        prepareUpcomingWhileCharging = latest.prepareUpcomingWhileCharging,
        prepareUpcomingWhileChargingChosen = latest.prepareUpcomingWhileChargingChosen,
        deviceVoiceListenedHere = latest.deviceVoiceListenedHere,
        hasListenedWithDeviceVoice = latest.hasListenedWithDeviceVoice,
        prepareAutoOnNotice = latest.prepareAutoOnNotice,
    )

private fun HighlightStyle.toUiHighlightStyle(): ReadAloudHighlightStyle = when (this) {
    HighlightStyle.HIGHLIGHT -> ReadAloudHighlightStyle.HIGHLIGHT
    HighlightStyle.HIGHLIGHT_UNDERLINE -> ReadAloudHighlightStyle.HIGHLIGHT_UNDERLINE
    HighlightStyle.UNDERLINE -> ReadAloudHighlightStyle.UNDERLINE
}

private fun ReadAloudHighlightStyle.toDomainHighlightStyle(): HighlightStyle = when (this) {
    ReadAloudHighlightStyle.HIGHLIGHT -> HighlightStyle.HIGHLIGHT
    ReadAloudHighlightStyle.HIGHLIGHT_UNDERLINE -> HighlightStyle.HIGHLIGHT_UNDERLINE
    ReadAloudHighlightStyle.UNDERLINE -> HighlightStyle.UNDERLINE
}

// Theme background colors matching Readium CSS
// https://github.com/readium/readium-css/blob/master/css/src/modules/ReadiumCSS-day_mode.css
private val LightBackgroundColor = Color(0xFFFFFFFF)

// https://github.com/readium/readium-css/blob/master/css/src/modules/ReadiumCSS-night_mode.css
private val DarkBackgroundColor = Color(0xFF000000)

// https://github.com/readium/readium-css/blob/master/css/src/modules/ReadiumCSS-sepia_mode.css
private val SepiaBackgroundColor = Color(0xFFFAF4E8)

/**
 * The theme the page is drawn in: Match app ([ReaderThemeUi.SYSTEM]) takes the app's own, Night
 * ([appDark]) giving the dark page and Day or E-ink the light one; the explicit themes stay.
 * [appDark] is the app's theme (its setting, which may follow the system), not Android's alone.
 */
fun ReaderThemeUi.resolved(appDark: Boolean): ReaderThemeUi = when {
    this != ReaderThemeUi.SYSTEM -> this
    appDark -> ReaderThemeUi.DARK
    else -> ReaderThemeUi.LIGHT
}

/**
 * The page the reader actually draws, and so the colour around it: on the phones Readium's page
 * for the [resolved] theme; on the web [webPageColours], which resolve Match app the same way.
 */
fun ReaderThemeUi.renderedPageColor(appDark: Boolean, web: Boolean = isWebPlatform(), eink: Boolean = false): Color = when {
    web -> webPageColours(name, appDark).page
    matchAppPage(appDark, eink) != null -> matchAppPage(appDark, eink)!!
    else -> when (resolved(appDark)) {
        ReaderThemeUi.DARK -> DarkBackgroundColor
        ReaderThemeUi.SEPIA -> SepiaBackgroundColor
        else -> LightBackgroundColor
    }
}

/**
 * Match app on the phones: the page is the app's own cream (Day) or warm brown (Night), not Readium's white or black
 * (QA-BUG-2293, 2389). Null for every other theme, and on e-ink where the page stays the e-ink white.
 */
fun ReaderThemeUi.matchAppPage(appDark: Boolean, eink: Boolean): Color? = when {
    this != ReaderThemeUi.SYSTEM || eink -> null
    appDark -> com.retro99.base.ui.compose.EmberNightColors.bg
    else -> com.retro99.base.ui.compose.EmberDayColors.bg
}

/** The sample page of the Display preview where no navigator draws the page (the iPhone): its colours. */
data class PreviewPage(val background: Color, val text: Color)

/** [PreviewPage] for the theme: the page [renderedPageColor] gives, in text that reads on it (Readium's own tones). */
fun ReaderThemeUi.previewPage(appDark: Boolean, eink: Boolean = false): PreviewPage = PreviewPage(
    background = renderedPageColor(appDark, web = false, eink = eink),
    text = when (resolved(appDark)) {
        ReaderThemeUi.DARK -> Color(0xFFFEFEFE)
        else -> Color(0xFF121212)
    },
)

/**
 * Whether the book's page is actually rendered dark, which is what the page's own marks
 * (highlight fills, note rules) have to contrast against.
 */
fun ReaderThemeUi.isDarkPage(appDark: Boolean): Boolean = resolved(appDark) == ReaderThemeUi.DARK
