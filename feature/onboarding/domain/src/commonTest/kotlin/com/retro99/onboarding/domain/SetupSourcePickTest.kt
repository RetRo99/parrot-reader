package com.retro99.onboarding.domain

import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Step 2: picking a source must not throw setup away (QA-BUG-2890, 2891, 2892). */
class SetupSourcePickTest {
    private val prefs = InMemoryPreferences()
    private val defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "install-1" }, { Variant.Fr })
    private fun fresh() = OnboardingController(OnboardingStore(prefs), defaults, InMemoryOnboardingFlags(), { 40 }, {}).also { it.start() }
    private fun controller() = fresh().also { it.go(StepId.Book) }
    private fun saved() = OnboardingStore(prefs).load(defaults)

    @Test
    fun `setup lists exactly the four book sources`() = assertEquals(
        listOf(SetupSource.Storyteller, SetupSource.Audiobookshelf, SetupSource.Opds, SetupSource.Dropbox), SetupSource.forSetup,
    )

    @Test
    fun `picking a source does not finish setup and stays on step 2`() = SetupSource.forSetup.forEach { source ->
        val c = controller()
        c.pickSource(source)
        listOf(c.state.value, saved()).forEach {
            assertFalse(it.finished, "$source: finished")
            assertEquals(StepId.Book, it.stepId, "$source: step")
            assertNull(it.ownBook)
        }
    }

    @Test
    fun `a picked source keeps the primary classic`() = SetupSource.forSetup.forEach { source ->
        val c = controller()
        val before = c.state.value.book
        c.pickSource(source)
        assertEquals(before, c.state.value.book, "$source")
        assertNotNull(c.state.value.book)
    }

    @Test
    fun `a setup left on a source screen resumes at step 2`() = SetupSource.forSetup.forEach { source ->
        controller().pickSource(source)
        assertEquals(StepId.Book, fresh().state.value.stepId, "$source")
        assertEquals(emptyMap(), fresh().state.value.voiceDownloads, "$source: no voice download")
    }

    @Test
    fun `the step setup was left on by finish is the one nothing draws (what the old pick left it on)`() {
        val c = controller()
        c.finish()
        assertEquals(StepId.Home, c.state.value.stepId)
    }
}
