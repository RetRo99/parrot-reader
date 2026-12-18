package com.retro99.onboarding.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetupSourceTest {
    @Test
    fun `the six sources keep the order of the book step`() {
        assertEquals(
            listOf(SetupSource.ParrotCloud, SetupSource.Storyteller, SetupSource.Audiobookshelf, SetupSource.Opds, SetupSource.Dropbox, SetupSource.Kosync),
            SetupSource.entries,
        )
    }

    @Test
    fun `the id round trips and an unknown one is none`() {
        SetupSource.entries.forEach { assertEquals(it, SetupSource.fromId(it.id)) }
        assertNull(SetupSource.fromId("nope"))
    }
}
