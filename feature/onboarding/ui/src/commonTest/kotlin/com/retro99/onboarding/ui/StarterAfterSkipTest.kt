package com.retro99.onboarding.ui

import com.retro99.books.domain.StarterLibrary
import com.retro99.onboarding.domain.Variant
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StarterAfterSkipTest {
    private class Fake(val fail: Boolean = false) : StarterLibrary {
        val calls = mutableListOf<Set<String>>()
        override suspend fun add(skip: Set<String>, onAdded: suspend (String, String) -> Unit): Boolean {
            calls += skip
            if (fail) error("offline")
            return true
        }
    }

    private fun onlyFile(call: Set<String>) = ALL_STARTER_FILES - call

    @Test
    fun `the starter book named in the dialog is added once and the others are skipped`() = runTest {
        val lib = Fake()
        assertTrue(addStarterAfterSkip(lib, Variant.Fr))
        assertEquals(1, lib.calls.size)
        assertEquals(setOf("frankenstein.epub"), onlyFile(lib.calls.single()))
    }

    @Test
    fun `the picked classic is the one starter file that goes in`() = runTest {
        val lib = Fake()
        addStarterAfterSkip(lib, Variant.Fr)
        assertEquals(listOf(setOf("frankenstein.epub")), lib.calls.map(::onlyFile).distinct())
    }

    @Test
    fun `no book chosen adds nothing`() = runTest {
        val lib = Fake()
        assertFalse(addStarterAfterSkip(lib, null))
        assertTrue(lib.calls.isEmpty())
    }

    @Test
    fun `a failed add does not throw so the library opens anyway`() = runTest {
        assertFalse(addStarterAfterSkip(Fake(fail = true), Variant.Fr))
    }

    private val saved = com.retro99.onboarding.domain.OnboardingState(
        theme = com.retro99.onboarding.domain.OnboardingTheme.Night, modeReason = com.retro99.onboarding.domain.ModeReason.System,
        book = Variant.Fr, installId = "i", variant = Variant.Fr, finished = true, skipped = true, starterPending = true,
    )

    @Test
    fun `an owed starter book is added at the next launch and then no longer owed`() = runTest {
        val lib = Fake()
        var after: com.retro99.onboarding.domain.OnboardingState? = null
        assertTrue(finishOwedStarter(saved, lib, { saved }) { after = it })
        assertEquals(setOf("frankenstein.epub"), onlyFile(lib.calls.single()))
        assertFalse(after!!.starterPending)
    }

    @Test
    fun `nothing is owed when setup is unfinished or the book is already settled`() = runTest {
        val lib = Fake()
        assertFalse(finishOwedStarter(saved.copy(starterPending = false), lib, { saved }) { error("no save") })
        assertFalse(finishOwedStarter(saved.copy(finished = false), lib, { saved }) { error("no save") })
        assertTrue(lib.calls.isEmpty())
    }

    @Test
    fun `a book owed by Open my library is added at the next launch too`() = runTest {
        val lib = Fake()
        assertTrue(finishOwedStarter(saved.copy(skipped = false), lib, { saved }) { })
        assertEquals(setOf("frankenstein.epub"), onlyFile(lib.calls.single()))
    }

    @Test
    fun `a failed owed add stays owed so the next launch tries again`() = runTest {
        assertFalse(finishOwedStarter(saved, Fake(fail = true), { saved }) { error("no save") })
    }

    @Test
    fun `settling saves the latest state so a download started meanwhile is kept`() = runTest {
        var after: com.retro99.onboarding.domain.OnboardingState? = null
        val newer = saved.copy(voiceDownloads = com.retro99.onboarding.domain.VoiceDownloads.start(emptyMap(), saved.voice))
        finishOwedStarter(saved, Fake(), { newer }) { after = it }
        assertEquals(newer.voiceDownloads, after!!.voiceDownloads)
        assertFalse(after!!.starterPending)
    }
}
