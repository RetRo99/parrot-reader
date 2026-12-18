package com.retro99.reader.ui.model

import com.retro99.reader.domain.model.ChapterProgressDisplayMode
import com.retro99.reader.domain.model.HighlightStyle
import com.retro99.reader.domain.model.NavigationAction
import com.retro99.reader.domain.model.PrepareAutoOnNotice
import com.retro99.reader.domain.model.ProgressBarPosition
import com.retro99.reader.domain.model.ProgressIndicatorMode
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.model.ReaderTextAlign
import com.retro99.reader.domain.model.ReaderTheme
import kotlin.test.Test
import kotlin.test.assertEquals

class ReaderSettingsKeepingTest {

    // Every field is set away from its default, so a field the mapper drops shows up as a difference.
    private val everyFieldChanged = ReaderSettingsDomainModel(
        fontSize = 1.4,
        fontFamily = "serif",
        fontWeight = 1.3,
        textNormalization = true,
        theme = ReaderTheme.SEPIA,
        lineHeight = 1.9f,
        paragraphSpacing = 0.5,
        marginHorizontal = 24,
        marginVertical = 28,
        scrollMode = true,
        pagesPerScreen = 2,
        textAlign = ReaderTextAlign.JUSTIFY,
        publisherStyles = false,
        playbackSpeed = 1.75f,
        audiobookSpeed = 1.5f,
        volume = 0.4f,
        ttsVoiceId = "voice-x",
        ttsRate = 1.25f,
        ttsPitch = 0.8f,
        ttsEnabled = true,
        saveAudioWhileListening = false,
        prepareUpcomingWhileCharging = true,
        prepareUpcomingWhileChargingChosen = true,
        deviceVoiceListenedHere = true,
        hasListenedWithDeviceVoice = true,
        prepareAutoOnNotice = PrepareAutoOnNotice.SHOWN,
        highlightColor = 0x11223344,
        underlineColor = 0x55667788,
        highlightStyle = HighlightStyle.UNDERLINE,
        showProgressBar = null,
        chapterProgressDisplayMode = ChapterProgressDisplayMode.PERCENTAGE,
        showTotalProgress = false,
        showBookPages = false,
        progressIndicatorMode = ProgressIndicatorMode.BOOK,
        progressBarPosition = ProgressBarPosition.TOP,
        fullscreenMode = true,
        showCurrentTime = false,
        showReadingTime = false,
        readingSpeedWpm = 333,
        volumeButtonsEnabled = true,
        volumeUpAction = NavigationAction.PREVIOUS_PAGE,
        volumeDownAction = NavigationAction.NEXT_PAGE,
        tapNavigationEnabled = false,
        leftTapAction = NavigationAction.NEXT_PAGE,
        rightTapAction = NavigationAction.PREVIOUS_PAGE,
        doubleTapTimeoutMs = 450,
        showAudioProgressBar = false,
        keepScreenOnDuringAudio = false,
        hideSearchResultsAhead = false,
    )

    @Test
    fun `a reader settings change keeps every setting it does not show`() {
        assertEquals(everyFieldChanged, everyFieldChanged.toUiModel().toDomainModelKeeping(everyFieldChanged))
    }
}
