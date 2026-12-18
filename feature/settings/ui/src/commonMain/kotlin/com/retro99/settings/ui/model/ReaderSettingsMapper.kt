package com.retro99.settings.ui.model

import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.model.ReaderTextAlign
import com.retro99.reader.domain.model.ReaderTheme

fun ReaderSettingsDomainModel.toUiModel(): ReaderSettingsUiModel = ReaderSettingsUiModel(
    fontSize = fontSize,
    fontFamily = fontFamily.toUiModel(),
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
    highlightColor = highlightColor,
    underlineColor = underlineColor,
    highlightStyle = highlightStyle,
    showProgressBar = showProgressBar,
    chapterProgressDisplayMode = chapterProgressDisplayMode,
    showTotalProgress = showTotalProgress,
    showBookPages = showBookPages,
    progressIndicatorMode = progressIndicatorMode,
    progressBarPosition = progressBarPosition,
    fullscreenMode = fullscreenMode,
    showCurrentTime = showCurrentTime,
    showReadingTime = showReadingTime,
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
    ttsVoiceId = ttsVoiceId,
    ttsRate = ttsRate,
    playbackSpeed = playbackSpeed,
    audiobookSpeed = audiobookSpeed,
    volume = volume,
    readingSpeedWpm = readingSpeedWpm,
    ttsPitch = ttsPitch,
    ttsEnabled = ttsEnabled,
    saveAudioWhileListening = saveAudioWhileListening,
    prepareUpcomingWhileCharging = prepareUpcomingWhileCharging,
    prepareUpcomingWhileChargingChosen = prepareUpcomingWhileChargingChosen,
    deviceVoiceListenedHere = deviceVoiceListenedHere,
    hasListenedWithDeviceVoice = hasListenedWithDeviceVoice,
    prepareAutoOnNotice = prepareAutoOnNotice,
)

fun ReaderSettingsUiModel.toDomainModel(): ReaderSettingsDomainModel = ReaderSettingsDomainModel(
    fontSize = fontSize,
    fontFamily = fontFamily.toDomainModel(),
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
    highlightColor = highlightColor,
    underlineColor = underlineColor,
    highlightStyle = highlightStyle,
    showProgressBar = showProgressBar,
    chapterProgressDisplayMode = chapterProgressDisplayMode,
    showTotalProgress = showTotalProgress,
    showBookPages = showBookPages,
    progressIndicatorMode = progressIndicatorMode,
    progressBarPosition = progressBarPosition,
    fullscreenMode = fullscreenMode,
    showCurrentTime = showCurrentTime,
    showReadingTime = showReadingTime,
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
    ttsVoiceId = ttsVoiceId,
    ttsRate = ttsRate,
    playbackSpeed = playbackSpeed,
    audiobookSpeed = audiobookSpeed,
    volume = volume,
    readingSpeedWpm = readingSpeedWpm,
    ttsPitch = ttsPitch,
    ttsEnabled = ttsEnabled,
    saveAudioWhileListening = saveAudioWhileListening,
    prepareUpcomingWhileCharging = prepareUpcomingWhileCharging,
    prepareUpcomingWhileChargingChosen = prepareUpcomingWhileChargingChosen,
    deviceVoiceListenedHere = deviceVoiceListenedHere,
    hasListenedWithDeviceVoice = hasListenedWithDeviceVoice,
    prepareAutoOnNotice = prepareAutoOnNotice,
)

fun String.toUiModel(): FontFamilyUiModel =
    toUiModel(customFonts = emptyList())

fun String.toUiModel(customFonts: List<CustomReaderFontDomainModel>): FontFamilyUiModel =
    FontFamilyUiModel.BUILT_IN.find { it.cssValue == this }
        ?: customFonts.firstOrNull { it.cssFamily == this }?.toUiModel()
        ?: FontFamilyUiModel(
            id = this,
            cssValue = this,
            displayName = this,
            isCustom = true,
        )

fun FontFamilyUiModel.toDomainModel(): String = cssValue

fun CustomReaderFontDomainModel.toUiModel(): FontFamilyUiModel =
    FontFamilyUiModel(
        id = id,
        cssValue = cssFamily,
        displayName = displayName,
        isCustom = true,
        previewFilePath = filePath,
    )
