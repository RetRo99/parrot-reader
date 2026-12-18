package com.retro99.onboarding.domain

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The kokoro-misaki manifest's real total (web/app voice-manifest.json). */
private const val PACK_BYTES = 162_369_190L

class VoiceDownloadTest {
    private val theo = VoiceId.Theo

    @Test
    fun `wifi starts silently and mobile data asks and offline waits`() {
        assertEquals(StartDecision.Start, decideVoiceStart(NetworkKind.Unmetered, false, false))
        assertEquals(StartDecision.AskMobileData, decideVoiceStart(NetworkKind.Metered, false, false))
        assertEquals(StartDecision.Start, decideVoiceStart(NetworkKind.Metered, true, false))
        assertEquals(StartDecision.WaitOffline, decideVoiceStart(NetworkKind.Offline, true, false))
    }

    @Test
    fun `an installed pack is done on any network`() {
        NetworkKind.entries.forEach { assertEquals(StartDecision.AlreadyInstalled, decideVoiceStart(it, false, true)) }
    }

    @Test
    fun `megabytes rounds to the nearest whole megabyte`() {
        assertEquals(162, megabytes(PACK_BYTES))
        assertEquals(0, megabytes(0))
        assertEquals(1, megabytes(500_000))
        assertEquals(0, megabytes(499_999))
    }

    @Test
    fun `idle says how big the download is`() {
        assertEquals(VoiceStatus.Idle(162), voiceStatus(theo, VoiceDownloadState.Idle, PackPhase.Idle, PACK_BYTES))
        assertEquals(VoiceStatus.Idle(null), voiceStatus(theo, VoiceDownloadState.Idle, PackPhase.Idle, null))
    }

    @Test
    fun `downloading shows the real megabytes done and total`() {
        assertEquals(
            VoiceStatus.Downloading(theo, 12, 162),
            voiceStatus(theo, VoiceDownloadState.Downloading(12_300_000), PackPhase.Running(12_300_000), PACK_BYTES),
        )
        assertEquals(VoiceStatus.Downloading(theo, 0, null), voiceStatus(theo, VoiceDownloadState.Downloading(0), PackPhase.Idle, null))
    }

    @Test
    fun `done and failed ignore the pack phase`() {
        assertEquals(VoiceStatus.Done(theo), voiceStatus(theo, VoiceDownloadState.Done, PackPhase.Idle, PACK_BYTES))
        assertEquals(VoiceStatus.Failed(theo), voiceStatus(theo, VoiceDownloadState.Failed, PackPhase.Running(1), PACK_BYTES))
    }

    @Test
    fun `a running voice on mobile data shows the size warning and offline shows the failed copy`() {
        assertEquals(VoiceStatus.MobileData(theo, 162), voiceStatus(theo, VoiceDownloadState.Downloading(0), PackPhase.AskMobileData, PACK_BYTES))
        assertEquals(VoiceStatus.Failed(theo), voiceStatus(theo, VoiceDownloadState.Downloading(0), PackPhase.Offline, PACK_BYTES))
    }

    @Test
    fun `an idle saved voice on mobile data still shows the size warning`() {
        assertEquals(VoiceStatus.MobileData(theo, 162), voiceStatus(theo, VoiceDownloadState.Idle, PackPhase.AskMobileData, PACK_BYTES))
        assertEquals(
            LibraryCard.Preparing(theo, VoiceStatus.MobileData(theo, 162)),
            libraryCard(true, false, theo, VoiceDownloadState.Idle, PackPhase.AskMobileData, PACK_BYTES),
        )
    }

    @Test
    fun `the saved state seen through the live phase`() {
        val running = VoiceDownloadState.Downloading(5)
        assertEquals(VoiceDownloadState.Done, stateFromPhase(running, PackPhase.Installed))
        assertEquals(VoiceDownloadState.Downloading(7), stateFromPhase(running, PackPhase.Running(7)))
        assertEquals(VoiceDownloadState.Failed, stateFromPhase(running, PackPhase.Failed))
        assertEquals(running, stateFromPhase(running, PackPhase.Idle))
        assertEquals(running, stateFromPhase(running, PackPhase.AskMobileData))
        assertEquals(VoiceDownloadState.Done, stateFromPhase(VoiceDownloadState.Done, PackPhase.Idle))
    }

    @Test
    fun `the card is for people who finished setup and has not been dismissed`() {
        fun card(finished: Boolean, dismissed: Boolean) =
            libraryCard(finished, dismissed, theo, VoiceDownloadState.Done, PackPhase.Idle, PACK_BYTES)
        assertNull(card(finished = false, dismissed = false))
        assertNull(card(finished = true, dismissed = true))
        assertEquals(LibraryCard.Ready(theo), card(finished = true, dismissed = false))
    }

    @Test
    fun `the card waits with the status until the voice is done`() {
        fun card(saved: VoiceDownloadState, phase: PackPhase) = libraryCard(true, false, theo, saved, phase, PACK_BYTES)
        assertEquals(
            LibraryCard.Preparing(theo, VoiceStatus.Downloading(theo, 1, 162)),
            card(VoiceDownloadState.Downloading(0), PackPhase.Running(1_000_000)),
        )
        assertEquals(LibraryCard.Preparing(theo, VoiceStatus.Failed(theo)), card(VoiceDownloadState.Failed, PackPhase.Idle))
        assertEquals(LibraryCard.Ready(theo), card(VoiceDownloadState.Downloading(0), PackPhase.Installed))
        // A finished setup whose voice never started is not "waiting": it offers to start it (QA review 2).
        assertEquals(LibraryCard.NotStarted(theo, 162), card(VoiceDownloadState.Idle, PackPhase.Idle))
        assertEquals(LibraryCard.NotStarted(theo, null), libraryCard(true, false, theo, VoiceDownloadState.Idle, PackPhase.Idle, null))
    }

    @Test
    fun `the debug network override counts only in a debug build`() {
        assertEquals(NetworkKind.Metered, debugNetwork(true, "metered"))
        assertEquals(NetworkKind.Offline, debugNetwork(true, "offline"))
        assertEquals(NetworkKind.Unmetered, debugNetwork(true, "unmetered"))
        assertNull(debugNetwork(true, "junk"))
        assertNull(debugNetwork(true, null))
        assertNull(debugNetwork(false, "metered"))
    }

    @Test
    fun `each voice maps to its kokoro speaker`() {
        assertEquals("af_heart", VoiceId.Ava.kokoroVoiceId)
        assertEquals("am_michael", VoiceId.Theo.kokoroVoiceId)
        assertEquals("af_nova", VoiceId.Mira.kokoroVoiceId)
        assertEquals(listOf(3, 16, 7), VoiceId.entries.map { it.kokoroSpeaker })
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PackSizeCacheTest {
    private class SizePort(var size: Long?) : VoicePackPort {
        override val state = MutableStateFlow<PackProgress>(PackProgress.Idle)
        override fun network() = NetworkKind.Unmetered
        override suspend fun totalBytes() = size
        override suspend fun isInstalled() = false
        override fun start() = true
    }

    @Test
    fun `the size is read at once and the real megabytes are given`() = runTest {
        val cache = PackSizeCache(SizePort(PACK_BYTES), backgroundScope)
        assertEquals(0, cache.mb())
        runCurrent()
        assertEquals(162, cache.mb())
    }

    @Test
    fun `an unknown size is asked again until the manifest answers`() = runTest {
        val port = SizePort(null)
        val cache = PackSizeCache(port, backgroundScope, retryMs = 5_000)
        runCurrent()
        assertEquals(0, cache.mb())
        port.size = PACK_BYTES
        advanceTimeBy(5_001); runCurrent()
        assertEquals(162, cache.mb())
    }

    @Test
    fun `the download started event carries the real size`() = runTest {
        val cache = PackSizeCache(SizePort(PACK_BYTES), backgroundScope)
        runCurrent()
        val events = mutableListOf<OnboardingEvent>()
        val controller = OnboardingController(
            store = OnboardingStore(com.retro99.preferences.testing.InMemoryPreferences()),
            defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "i" }, { Variant.Fr }),
            flags = InMemoryOnboardingFlags(), voiceSizeMb = { cache.mb() }, emit = { events += it },
        )
        controller.start()
        controller.go(StepId.Voice)
        controller.commitVoice()
        assertEquals(OnboardingEvent.VoiceDownloadStarted(VoiceId.Ava, 162), events.filterIsInstance<OnboardingEvent.VoiceDownloadStarted>().single())
    }
}

class VoiceResumeTest {
    private fun saved(finished: Boolean = false, step: StepId = StepId.Voice, voice: VoiceDownloadState = VoiceDownloadState.Downloading(5)) =
        OnboardingState(
            stepId = step, theme = OnboardingTheme.Night, modeReason = ModeReason.System, book = null, installId = "i",
            finished = finished, variant = Variant.Fr, voiceDownloads = mapOf(VoiceId.Ava to voice),
        )

    @Test
    fun `a launch with nothing saved resumes nothing`() = assertFalse(shouldResumeVoiceDownload(null, dismissed = false))

    @Test
    fun `a download killed mid setup resumes on the next launch`() = assertTrue(shouldResumeVoiceDownload(saved(), dismissed = false))

    @Test
    fun `a download killed after setup resumes while the card is open`() {
        assertTrue(shouldResumeVoiceDownload(saved(finished = true, step = StepId.Home), dismissed = false))
        assertTrue(shouldResumeVoiceDownload(saved(finished = true, step = StepId.Home, voice = VoiceDownloadState.Failed), dismissed = false))
    }

    @Test
    fun `a finished voice or a closed card resumes nothing`() {
        assertFalse(shouldResumeVoiceDownload(saved(finished = true, step = StepId.Home, voice = VoiceDownloadState.Done), dismissed = false))
        assertFalse(shouldResumeVoiceDownload(saved(finished = true, step = StepId.Home), dismissed = true))
    }

    @Test
    fun `a finished or skipped setup that never started the pack starts nothing`() {
        assertFalse(shouldResumeVoiceDownload(saved(finished = true, step = StepId.Home, voice = VoiceDownloadState.Idle), dismissed = false))
    }

    @Test
    fun `an unfinished setup at the voice step with nothing started starts nothing`() =
        assertFalse(shouldResumeVoiceDownload(saved(step = StepId.Voice, voice = VoiceDownloadState.Idle), dismissed = false))

    @Test
    fun `a setup that has not reached a download resumes nothing`() =
        assertFalse(shouldResumeVoiceDownload(saved(step = StepId.Welcome, voice = VoiceDownloadState.Idle), dismissed = false))
}

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceDownloadCoordinatorTest {
    private class FakePort(var net: NetworkKind, var installed: Boolean = false) : VoicePackPort {
        var starts = 0
        override val state = MutableStateFlow<PackProgress>(PackProgress.Idle)
        override fun network() = net
        override suspend fun totalBytes() = PACK_BYTES
        override suspend fun isInstalled() = installed
        override fun start(): Boolean { starts++; state.value = PackProgress.Running(0); return true }
    }

    private fun TestScope.coordinator(port: VoicePackPort) = VoiceDownloadCoordinator(port, backgroundScope, pollMs = 5_000, retryMs = 30_000)

    @Test
    fun `wifi starts the pack once and follows it to installed`() = runTest {
        val port = FakePort(NetworkKind.Unmetered)
        val c = coordinator(port)
        c.want(); c.want()
        runCurrent()
        assertEquals(1, port.starts)
        assertEquals(PackPhase.Running(0), c.phase.value)
        port.state.value = PackProgress.Running(5_000_000)
        runCurrent()
        assertEquals(PackPhase.Running(5_000_000), c.phase.value)
        port.installed = true
        port.state.value = PackProgress.Done
        runCurrent()
        assertEquals(PackPhase.Installed, c.phase.value)
    }

    @Test
    fun `an installed pack starts nothing`() = runTest {
        val port = FakePort(NetworkKind.Metered, installed = true)
        val c = coordinator(port)
        c.want(); runCurrent()
        assertEquals(PackPhase.Installed, c.phase.value)
        assertEquals(0, port.starts)
    }

    @Test
    fun `mobile data waits for the answer and download now starts it`() = runTest {
        val port = FakePort(NetworkKind.Metered)
        val c = coordinator(port)
        c.want(); runCurrent()
        assertEquals(PackPhase.AskMobileData, c.phase.value)
        assertEquals(0, port.starts)
        c.allowMobileData(); runCurrent()
        assertEquals(1, port.starts)
        assertEquals(PackPhase.Running(0), c.phase.value)
    }

    @Test
    fun `wifi appearing starts a waiting download silently`() = runTest {
        val port = FakePort(NetworkKind.Metered)
        val c = coordinator(port)
        c.want(); runCurrent()
        port.net = NetworkKind.Unmetered
        advanceTimeBy(5_001); runCurrent()
        assertEquals(1, port.starts)
    }

    @Test
    fun `offline waits and starts when the network is back`() = runTest {
        val port = FakePort(NetworkKind.Offline)
        val c = coordinator(port)
        c.want(); runCurrent()
        assertEquals(PackPhase.Offline, c.phase.value)
        assertEquals(0, port.starts)
        advanceTimeBy(20_000); runCurrent()
        assertEquals(0, port.starts)
        port.net = NetworkKind.Unmetered
        advanceTimeBy(5_001); runCurrent()
        assertEquals(1, port.starts)
        assertEquals(PackPhase.Running(0), c.phase.value)
    }

    @Test
    fun `after a killed process a new coordinator restarts on wifi and asks on mobile data`() = runTest {
        // A relaunched process: the transfer is gone (port idle, pack not installed) and only the saved state remembers it.
        val wifi = FakePort(NetworkKind.Unmetered)
        coordinator(wifi).also { it.want() }
        runCurrent()
        assertEquals(1, wifi.starts)
        val mobile = FakePort(NetworkKind.Metered)
        val c = coordinator(mobile).also { it.want() }
        runCurrent()
        assertEquals(0, mobile.starts)
        assertEquals(PackPhase.AskMobileData, c.phase.value)
    }

    @Test
    fun `download now holds for one transfer only`() = runTest {
        val port = FakePort(NetworkKind.Metered)
        val c = coordinator(port)
        c.want(); runCurrent()
        c.allowMobileData(); runCurrent()
        assertEquals(1, port.starts)
        port.state.value = PackProgress.Failed
        runCurrent()
        advanceTimeBy(31_000); runCurrent()
        assertEquals(1, port.starts)
        assertEquals(PackPhase.AskMobileData, c.phase.value)
    }

    /** The port's state is mapped on another dispatcher: after start() it can still show the last transfer's result. */
    private class StalePort(initial: PackProgress) : VoicePackPort {
        var starts = 0
        override val state = MutableStateFlow(initial)
        override fun network() = NetworkKind.Unmetered
        override suspend fun totalBytes() = PACK_BYTES
        override suspend fun isInstalled() = false
        override fun start(): Boolean { starts++; return true }
    }

    @Test
    fun `a stale failed state before the first running one is ignored`() = runTest {
        val port = StalePort(PackProgress.Failed)
        val c = coordinator(port)
        c.want(); runCurrent()
        assertEquals(PackPhase.Idle, c.phase.value)
        advanceTimeBy(31_000); runCurrent()
        assertEquals(1, port.starts)
        port.state.value = PackProgress.Running(3)
        runCurrent()
        assertEquals(PackPhase.Running(3), c.phase.value)
    }

    @Test
    fun `a stale complete state for a deleted pack does not end as installed`() = runTest {
        val port = StalePort(PackProgress.Done)
        val c = coordinator(port)
        c.want(); runCurrent()
        assertEquals(PackPhase.Idle, c.phase.value)
        port.state.value = PackProgress.Running(0)
        runCurrent()
        port.state.value = PackProgress.Done
        runCurrent()
        assertEquals(PackPhase.Installed, c.phase.value)
        assertEquals(1, port.starts)
    }

    private class BusyPort : VoicePackPort {
        var starts = 0
        override val state = MutableStateFlow<PackProgress>(PackProgress.Idle)
        override fun network() = NetworkKind.Unmetered
        override suspend fun totalBytes() = PACK_BYTES
        override suspend fun isInstalled() = false
        override fun start(): Boolean { starts++; return false }
    }

    @Test
    fun `a port that cannot start shows failed and retries instead of waiting forever`() = runTest {
        val port = BusyPort()
        val c = coordinator(port)
        c.want(); runCurrent()
        assertEquals(PackPhase.Failed, c.phase.value)
        advanceTimeBy(29_000); runCurrent()
        assertEquals(1, port.starts)
        advanceTimeBy(2_000); runCurrent()
        assertEquals(2, port.starts)
    }

    @Test
    fun `a failed transfer shows failed then retries after the retry delay`() = runTest {
        val port = FakePort(NetworkKind.Unmetered)
        val c = coordinator(port)
        c.want(); runCurrent()
        port.state.value = PackProgress.Failed
        runCurrent()
        assertEquals(PackPhase.Failed, c.phase.value)
        advanceTimeBy(29_000); runCurrent()
        assertEquals(1, port.starts)
        advanceTimeBy(2_000); runCurrent()
        assertEquals(2, port.starts)
    }
}

class WebNetworkKindTest {
    private fun kind(online: Boolean = true, api: Boolean = true, saveData: Boolean = false, type: String? = null, eff: String? = null) =
        webNetworkKind(online, api, saveData, type, eff)

    @Test
    fun `no network information api means ask first`() = assertEquals(NetworkKind.Metered, kind(api = false))

    @Test
    fun `offline is offline whatever the api says`() {
        assertEquals(NetworkKind.Offline, kind(online = false))
        assertEquals(NetworkKind.Offline, kind(online = false, api = false))
    }

    @Test
    fun `save data asks first`() = assertEquals(NetworkKind.Metered, kind(saveData = true, type = "wifi"))

    @Test
    fun `cellular asks first`() = assertEquals(NetworkKind.Metered, kind(type = "cellular", eff = "4g"))

    @Test
    fun `wifi and ethernet start silently`() {
        assertEquals(NetworkKind.Unmetered, kind(type = "wifi", eff = "4g"))
        assertEquals(NetworkKind.Unmetered, kind(type = "ethernet"))
    }

    @Test
    fun `slow connections ask first`() {
        assertEquals(NetworkKind.Metered, kind(eff = "slow-2g"))
        assertEquals(NetworkKind.Metered, kind(eff = "2g"))
    }

    @Test
    fun `a desktop browser with only a fast effective type is not metered`() = assertEquals(NetworkKind.Unmetered, kind(eff = "4g"))

    @Test
    fun `an unknown type asks first`() {
        assertEquals(NetworkKind.Metered, kind(type = "unknown"))
        assertEquals(NetworkKind.Metered, kind(type = "other", eff = "4g"))
    }
}
