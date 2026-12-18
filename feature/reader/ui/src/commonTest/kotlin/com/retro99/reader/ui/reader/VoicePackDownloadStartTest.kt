package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0195: a voice pack download on a metered connection asks first. */
class VoicePackDownloadStartTest {

    @Test
    fun `an unmetered connection starts the download at once`() {
        assertEquals(VoicePackDownloadStart.NOW, voicePackDownloadStart(isMetered = false, mobileDataAccepted = false))
    }

    @Test
    fun `a metered connection asks before the download starts`() {
        assertEquals(
            VoicePackDownloadStart.ASK_ABOUT_MOBILE_DATA,
            voicePackDownloadStart(isMetered = true, mobileDataAccepted = false),
        )
    }

    @Test
    fun `a metered connection starts once the reader chose to download now`() {
        assertEquals(VoicePackDownloadStart.NOW, voicePackDownloadStart(isMetered = true, mobileDataAccepted = true))
    }
}

/** QA-BUG-0309: a tapped prepared-chapter download asks on a metered connection, unless Dropbox was allowed mobile data. */
class PreparedChapterDownloadStartTest {

    @Test
    fun `a Parrot Cloud chapter asks on a metered connection`() {
        assertEquals(
            VoicePackDownloadStart.ASK_ABOUT_MOBILE_DATA,
            preparedChapterDownloadStart(isMetered = true, fromDropbox = false, dropboxMobileDataAllowed = true, mobileDataAccepted = false),
        )
    }

    @Test
    fun `a Dropbox chapter is not blocked when Dropbox may use mobile data`() {
        assertEquals(
            VoicePackDownloadStart.NOW,
            preparedChapterDownloadStart(isMetered = true, fromDropbox = true, dropboxMobileDataAllowed = true, mobileDataAccepted = false),
        )
    }

    @Test
    fun `a Dropbox chapter asks on a metered connection when Dropbox mobile data is off`() {
        assertEquals(
            VoicePackDownloadStart.ASK_ABOUT_MOBILE_DATA,
            preparedChapterDownloadStart(isMetered = true, fromDropbox = true, dropboxMobileDataAllowed = false, mobileDataAccepted = false),
        )
    }

    @Test
    fun `an unmetered connection or an answer of download now starts the chapter`() {
        assertEquals(
            VoicePackDownloadStart.NOW,
            preparedChapterDownloadStart(isMetered = false, fromDropbox = false, dropboxMobileDataAllowed = false, mobileDataAccepted = false),
        )
        assertEquals(
            VoicePackDownloadStart.NOW,
            preparedChapterDownloadStart(isMetered = true, fromDropbox = false, dropboxMobileDataAllowed = false, mobileDataAccepted = true),
        )
    }
}
