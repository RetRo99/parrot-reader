package com.retro99.onboarding.domain

import com.retro99.onboarding.domain.VoiceDownloadState.Done
import com.retro99.onboarding.domain.VoiceDownloadState.Downloading
import com.retro99.onboarding.domain.VoiceDownloadState.Failed
import com.retro99.onboarding.domain.VoiceDownloadState.Idle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceDownloadsTest {
    private val none = emptyMap<VoiceId, VoiceDownloadState>()

    @Test
    fun `a voice never touched is idle`() {
        assertEquals(Idle, VoiceDownloads.stateOf(none, VoiceId.Ava))
        assertNull(VoiceDownloads.active(none))
    }

    @Test
    fun `start moves idle to downloading with zero bytes`() {
        val d = VoiceDownloads.start(none, VoiceId.Theo)
        assertEquals(Downloading(0), VoiceDownloads.stateOf(d, VoiceId.Theo))
        assertEquals(VoiceId.Theo, VoiceDownloads.active(d))
    }

    @Test
    fun `progress updates a running download`() {
        val d = VoiceDownloads.progress(VoiceDownloads.start(none, VoiceId.Theo), VoiceId.Theo, 500)
        assertEquals(Downloading(500), VoiceDownloads.stateOf(d, VoiceId.Theo))
    }

    @Test
    fun `progress for a voice that is not downloading is ignored`() {
        assertEquals(none, VoiceDownloads.progress(none, VoiceId.Ava, 10))
        val done = mapOf(VoiceId.Ava to Done)
        assertEquals(done, VoiceDownloads.progress(done, VoiceId.Ava, 10))
    }

    @Test
    fun `complete moves downloading to done`() {
        val d = VoiceDownloads.complete(VoiceDownloads.start(none, VoiceId.Ava), VoiceId.Ava)
        assertEquals(Done, VoiceDownloads.stateOf(d, VoiceId.Ava))
        assertNull(VoiceDownloads.active(d))
    }

    @Test
    fun `a late completion of a cancelled download is ignored`() {
        val d = VoiceDownloads.start(VoiceDownloads.start(none, VoiceId.Ava), VoiceId.Theo)
        assertEquals(Idle, VoiceDownloads.stateOf(VoiceDownloads.complete(d, VoiceId.Ava), VoiceId.Ava))
    }

    @Test
    fun `fail moves downloading to failed`() {
        val d = VoiceDownloads.fail(VoiceDownloads.start(none, VoiceId.Mira), VoiceId.Mira)
        assertEquals(Failed, VoiceDownloads.stateOf(d, VoiceId.Mira))
        assertNull(VoiceDownloads.active(d))
    }

    @Test
    fun `a failed voice can be started again`() {
        val failed = mapOf(VoiceId.Mira to Failed)
        assertEquals(Downloading(0), VoiceDownloads.stateOf(VoiceDownloads.start(failed, VoiceId.Mira), VoiceId.Mira))
    }

    @Test
    fun `only one download runs at a time and switching cancels the unfinished one`() {
        val d = VoiceDownloads.start(VoiceDownloads.progress(VoiceDownloads.start(none, VoiceId.Ava), VoiceId.Ava, 700), VoiceId.Theo)
        assertEquals(Idle, VoiceDownloads.stateOf(d, VoiceId.Ava))
        assertEquals(Downloading(0), VoiceDownloads.stateOf(d, VoiceId.Theo))
        assertEquals(1, d.values.count { it is Downloading })
    }

    @Test
    fun `switching keeps a finished voice`() {
        val d = VoiceDownloads.start(mapOf(VoiceId.Ava to Done), VoiceId.Theo)
        assertEquals(Done, VoiceDownloads.stateOf(d, VoiceId.Ava))
        assertEquals(Downloading(0), VoiceDownloads.stateOf(d, VoiceId.Theo))
    }

    @Test
    fun `starting a finished voice keeps it done`() {
        val d = VoiceDownloads.start(mapOf(VoiceId.Ava to Done), VoiceId.Ava)
        assertEquals(Done, VoiceDownloads.stateOf(d, VoiceId.Ava))
    }

    @Test
    fun `starting a running voice keeps its progress`() {
        val running = mapOf<VoiceId, VoiceDownloadState>(VoiceId.Ava to Downloading(900))
        assertEquals(running, VoiceDownloads.start(running, VoiceId.Ava))
    }

    @Test
    fun `a failed voice survives switching to another`() {
        val d = VoiceDownloads.start(mapOf(VoiceId.Mira to Failed), VoiceId.Ava)
        assertEquals(Failed, VoiceDownloads.stateOf(d, VoiceId.Mira))
    }

    @Test
    fun `announce happens on a change of state only`() {
        assertTrue(VoiceDownloads.shouldAnnounce(Idle, Downloading(0)))
        assertTrue(VoiceDownloads.shouldAnnounce(Downloading(5), Done))
        assertTrue(VoiceDownloads.shouldAnnounce(Downloading(5), Failed))
        assertTrue(VoiceDownloads.shouldAnnounce(Failed, Downloading(0)))
        assertTrue(VoiceDownloads.shouldAnnounce(Downloading(5), Idle))
    }

    @Test
    fun `announce is silent while only the bytes change`() {
        assertFalse(VoiceDownloads.shouldAnnounce(Downloading(5), Downloading(900)))
        assertFalse(VoiceDownloads.shouldAnnounce(Done, Done))
        assertFalse(VoiceDownloads.shouldAnnounce(Idle, Idle))
    }
}
