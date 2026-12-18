package com.retro99.base.ownvoice

import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private class ProcessDied : RuntimeException()

class OwnVoiceLoadGuardTest {
    private val fs = FakeFileSystem()

    /** A process start: the guard is made and looks for what the last process left. */
    private fun start(appVersion: String = "100") = OwnVoiceLoadGuard(fs, "/o".toPath(), appVersion).also { it.start() }

    /** The process dies inside the native load: the next start happens with the load never having come back. */
    private fun crashDuringLoad(appVersion: String = "100"): OwnVoiceLoadGuard {
        lateinit var next: OwnVoiceLoadGuard
        // The process is gone from the moment the next one starts: nothing after that point of the old one counts.
        runCatching { start(appVersion).loading { next = start(appVersion); throw ProcessDied() } }
        return next
    }

    @Test
    fun `a phone that never loaded the model has the voice on`() = assertEquals(false, start().disabled)

    @Test
    fun `a load that returns leaves the voice on`() {
        assertEquals(7, start().loading { 7 })
        assertEquals(false, start().disabled)
    }

    @Test
    fun `a load that throws leaves the voice on`() {
        assertFailsWith<IllegalStateException> { start().loading { error("the model is broken") } }
        assertEquals(false, start().disabled)
    }

    // Round 5: a kill is not proof (the system kills the app for memory too), so one crash is forgiven and two in a row are not.

    @Test
    fun `one load that killed the app is tried again at the next start`() = assertEquals(false, crashDuringLoad().disabled)

    @Test
    fun `two loads in a row that killed the app turn the voice off`() {
        crashDuringLoad()
        assertEquals(true, crashDuringLoad().disabled)
    }

    @Test
    fun `the voice stays off at every later start so the app cannot crash again and again`() {
        crashDuringLoad()
        crashDuringLoad()
        assertEquals(true, start().disabled)
        assertEquals(true, start().disabled)
    }

    @Test
    fun `a load that came back in between makes the next crash the first again`() {
        crashDuringLoad()
        start().loading { 1 }
        assertEquals(false, crashDuringLoad().disabled)
    }

    @Test
    fun `a library load that came back is no proof that the model loads`() {
        crashDuringLoad()
        start().loading(provesTheModel = false) { 1 }
        assertEquals(true, crashDuringLoad().disabled)
    }

    @Test
    fun `try again clears a voice that was turned off`() {
        crashDuringLoad()
        val off = crashDuringLoad()
        assertEquals(true, off.disabled)
        off.tryAgain()
        assertEquals(false, off.disabled)
        assertEquals(false, start().disabled)
        assertEquals(false, crashDuringLoad().disabled) // and it is forgiven once more
    }

    @Test
    fun `an updated app tries the model again`() {
        crashDuringLoad("100")
        crashDuringLoad("100")
        assertEquals(false, start("101").disabled)
    }

    @Test
    fun `crashes of an older app version do not count towards the updated app`() {
        crashDuringLoad("100")
        assertEquals(false, crashDuringLoad("101").disabled)
    }

    @Test
    fun `two loads at once do not delete each others marker`() {
        lateinit var next: OwnVoiceLoadGuard
        val guard = start()
        runCatching {
            guard.loading {
                guard.loading { } // a second load starts and returns while the first is still running
                next = start() // the process dies now
                throw ProcessDied()
            }
        }
        crashDuringLoad() // the next process also crashes, and now the voice is off
        assertEquals(true, start().disabled, "the first crash was not noticed")
    }

    @Test
    fun `a phone where the load crashed says so instead of offering the voice`() {
        assertEquals(OwnVoiceAvailability.CrashedOnLoad, ownVoiceAvailability(enabled = true, platformSupported = true, totalRamBytes = 8_000_000_000L, is64Bit = true, loadCrashed = true))
        assertEquals(OwnVoiceAvailability.Available, ownVoiceAvailability(enabled = true, platformSupported = true, totalRamBytes = 8_000_000_000L, is64Bit = true, loadCrashed = false))
        assertEquals(OwnVoiceAvailability.Hidden, ownVoiceAvailability(enabled = false, platformSupported = true, totalRamBytes = 8_000_000_000L, is64Bit = true, loadCrashed = true))
    }
}
