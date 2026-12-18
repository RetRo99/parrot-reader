package com.retro99.base.ownvoice

import kotlin.test.Test
import kotlin.test.assertEquals

class OwnVoiceNormalizeTest {
    @Test
    fun `typographic quotes become plain ones`() =
        assertEquals("\"She did indeed, Louisa.\" It's late.", normalizeForOwnVoice("“She did indeed, Louisa.” It’s late."))

    @Test
    fun `an em dash becomes a comma pause`() = assertEquals("Aye, that is because you have the right disposition.", normalizeForOwnVoice("Aye—that is because you have the right disposition."))

    @Test
    fun `an en dash becomes a hyphen and an ellipsis three points`() =
        assertEquals("1-2 and wait...", normalizeForOwnVoice("1–2 and wait…"))

    @Test
    fun `no-break and thin spaces become spaces and soft hyphens vanish`() =
        assertEquals("Mr. Bingley's room, accomplished", normalizeForOwnVoice("Mr. Bingley’s room, accom­plished"))

    @Test
    fun `zero width marks vanish and spaces collapse`() = assertEquals("a b c", normalizeForOwnVoice("a﻿  b \n c"))

    @Test
    fun `plain text is untouched`() = assertEquals("The quick brown fox jumps over the lazy dog.", normalizeForOwnVoice("The quick brown fox jumps over the lazy dog."))

    @Test
    fun `an em dash next to a space does not leave a double comma`() = assertEquals("Wait, no.", normalizeForOwnVoice("Wait — no."))
}
