package com.retro99.reader.ui.tts

import com.retro99.cloudaccount.domain.model.CloudProfileLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class CloudPreparedAudioPossibleTest {

    private val link = CloudProfileLink(localProfileId = "p1", cloudUserId = "u1", syncEnabled = true)

    @Test
    fun `a profile with no cloud link has no prepared audio to look for`() = runTest {
        assertFalse(cloudPreparedAudioPossible({ "p1" }) { null })
    }

    @Test
    fun `a linked profile looks even when its session is still starting`() = runTest {
        assertTrue(cloudPreparedAudioPossible({ "p1" }) { link })
    }

    @Test
    fun `the link is asked for the active profile`() = runTest {
        val asked = mutableListOf<String>()
        cloudPreparedAudioPossible({ "p9" }) { id -> asked += id; null }
        assertEquals(listOf("p9"), asked)
    }

    @Test
    fun `trouble reading the link keeps the old path`() = runTest {
        assertTrue(cloudPreparedAudioPossible({ "p1" }) { error("db closed") })
    }
}
