package com.retro99.reader.ui.m4b

import com.retro99.server.api.DetailsEditPermission
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class M4bPlanTest {
    @Test
    fun `chapters start where the one before ended and empty ones get no marker`() {
        val marks = buildM4bChapterMarks(
            listOf(M4bChapterAudio("Intro", 60_000), M4bChapterAudio("Skipped", 0), M4bChapterAudio(null, 30_000), M4bChapterAudio("  End ", 5_000)),
        )
        assertEquals(listOf(M4bChapterMark("Intro", 0), M4bChapterMark("Chapter 2", 60_000), M4bChapterMark("End", 90_000)), marks)
    }

    @Test
    fun `narrator names Parrot and the voice`() {
        assertEquals("Parrot · Heart", m4bNarrator(" Heart "))
        assertEquals("Parrot", m4bNarrator(null))
    }

    @Test
    fun `size is 48 kbit a second and work counts only what is not prepared`() {
        val e = estimateM4b(characters = 150_000, unpreparedCharacters = 50_000, audioMsPerCharacter = 60.0, workMsPerCharacter = 10.0)
        assertEquals(9_000_000L, e.audioMs)
        assertEquals(54_000_000L, e.sizeBytes)
        assertEquals(500_000L, e.workMs)
        assertNull(estimateM4b(1000, 1000, null, null).workMs)
    }

    @Test
    fun `resume asks only for chapters that are not ready, in order`() {
        assertEquals(listOf("c", "d"), m4bChaptersToPrepare(listOf("a", "b", "c", "d"), setOf("a", "b")))
        assertTrue(m4bChaptersToPrepare(listOf("a"), setOf("a")).isEmpty())
    }

    @Test
    fun `only a missing upload permission refuses`() {
        assertTrue(m4bUploadRefused(DetailsEditPermission.Missing))
        assertTrue(!m4bUploadRefused(DetailsEditPermission.Unknown))
        assertTrue(!m4bUploadRefused(DetailsEditPermission.Allowed))
    }
}

class M4bJobFileTest {
    @Test
    fun `the request survives a kill and a damaged file is no request`() {
        val state = M4bJobState("b", null, "T", listOf("A"), M4bOutput.Upload("s", "l", "f", "/p"), "file:///c.jpg")
        assertEquals(state, M4bJobFile.decode(M4bJobFile.encode(state)))
        assertNull(M4bJobFile.decode("{not json"))
        assertNull(M4bJobFile.decode(null))
    }
}
