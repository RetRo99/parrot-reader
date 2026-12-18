package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The "Back where the voice paused" notice and the "Back to listening" pill do not fight (R3 plan). */
class BackToListeningNoticeTest {
    @Test
    fun `the pill shows when the page is away and no notice is up`() {
        assertTrue(backToListeningShown(pillWanted = true, noticeShowing = false))
    }

    @Test
    fun `the notice owns the moment`() {
        assertFalse(backToListeningShown(pillWanted = true, noticeShowing = true))
    }

    @Test
    fun `no pill when the page follows the voice`() {
        assertFalse(backToListeningShown(pillWanted = false, noticeShowing = false))
        assertFalse(backToListeningShown(pillWanted = false, noticeShowing = true))
    }

    @Test
    fun `the mini player keeps its button while the pill still settles`() {
        val drawn = backToListeningDrawn(pillWanted = true, settled = false, noticeShowing = false)
        assertFalse(drawn)
        assertTrue(miniPlayerOffersBackToVoice(awayFromVoice = true, pillDrawn = drawn))
    }

    @Test
    fun `the mini player keeps its button while the notice is up`() {
        val drawn = backToListeningDrawn(pillWanted = true, settled = true, noticeShowing = true)
        assertFalse(drawn)
        assertTrue(miniPlayerOffersBackToVoice(awayFromVoice = true, pillDrawn = drawn))
    }

    @Test
    fun `the mini player hides its button only while the pill is drawn`() {
        val drawn = backToListeningDrawn(pillWanted = true, settled = true, noticeShowing = false)
        assertTrue(drawn)
        assertFalse(miniPlayerOffersBackToVoice(awayFromVoice = true, pillDrawn = drawn))
    }
}
