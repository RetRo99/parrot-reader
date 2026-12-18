package com.retro99.base.ownvoice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OwnVoiceGateTest {
    private val bigPhone = 7_400_000_000L

    private fun availability(
        enabled: Boolean = true,
        platform: Boolean = true,
        ram: Long = bigPhone,
        is64: Boolean = true,
    ) = ownVoiceAvailability(enabled, platform, ram, is64)

    @Test
    fun `the shipped flag is on`() = assertTrue(OWN_VOICE)

    @Test
    fun `a big phone with the flag on gets the voice`() = assertEquals(OwnVoiceAvailability.Available, availability())

    @Test
    fun `the flag off hides it even on a big phone`() = assertEquals(OwnVoiceAvailability.Hidden, availability(enabled = false))

    @Test
    fun `a platform without the engine hides it`() = assertEquals(OwnVoiceAvailability.Hidden, availability(platform = false))

    @Test
    fun `a 6 GB phone is refused with the memory message`() =
        assertEquals(OwnVoiceAvailability.TooLittleMemory, availability(ram = 5_600_000_000L))

    @Test
    fun `exactly the minimum is enough and one byte less is not`() {
        assertEquals(OwnVoiceAvailability.Available, availability(ram = OWN_VOICE_MIN_RAM_BYTES))
        assertEquals(OwnVoiceAvailability.TooLittleMemory, availability(ram = OWN_VOICE_MIN_RAM_BYTES - 1))
    }

    @Test
    fun `a 32 bit phone is unsupported whatever its memory`() =
        assertEquals(OwnVoiceAvailability.Unsupported, availability(is64 = false))

    @Test
    fun `unknown memory reported as zero is refused`() = assertEquals(OwnVoiceAvailability.TooLittleMemory, availability(ram = 0))

    @Test
    fun `English tags are allowed`() {
        listOf("en", "en-US", "EN_gb", "eng", "English").forEach { tag -> assertTrue(ownVoiceAllowedForLanguage(tag), tag) }
    }

    @Test
    fun `other languages and unknown languages are not allowed`() {
        listOf("de", "sl", "fr-CA", "pt", "", "  ", null).forEach { tag -> assertFalse(ownVoiceAllowedForLanguage(tag), tag.toString()) }
    }

    @Test
    fun `loading needs a gigabyte free at that moment`() {
        assertTrue(ownVoiceHasFreeMemory(OWN_VOICE_MIN_FREE_RAM_BYTES))
        assertFalse(ownVoiceHasFreeMemory(OWN_VOICE_MIN_FREE_RAM_BYTES - 1))
    }
}
