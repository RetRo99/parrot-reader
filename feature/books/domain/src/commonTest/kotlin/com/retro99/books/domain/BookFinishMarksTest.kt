package com.retro99.books.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookFinishMarksTest {
    @Test
    fun aMarkIsStoredAsAJsonStringSoItCanSync() {
        assertEquals("\"finished:5:u\"", BookFinishMarks.encode("u", BookFinishMark(true, 5)))
        assertEquals("\"unread:0:u\"", BookFinishMarks.encode("u", BookFinishMark(false, 0)))
    }

    @Test
    fun bothTheJsonAndTheOldPlainFormDecode() {
        assertEquals("u" to BookFinishMark(true, 5), BookFinishMarks.decode("book_mark_u", "\"finished:5\""))
        assertEquals("u" to BookFinishMark(false, 9), BookFinishMarks.decode("book_mark_u", "unread:9"))
        assertNull(BookFinishMarks.decode("book_mark_u", "\"nonsense\""))
        assertNull(BookFinishMarks.decode("goal_books_per_year", "\"finished:5\""))
    }

    @Test
    fun aMarkKeyPassesTheServerKeyRuleAndGivesBackTheUuid() {
        val uuid = "78d8476e-0221-43ce-9207-4ffebcbb99fb"
        val key = BookFinishMarks.key(uuid)
        assertTrue(Regex("^[A-Za-z][A-Za-z0-9_]{0,127}$").matches(key))
        assertEquals(uuid to BookFinishMark(true, 5), BookFinishMarks.decode(key, "\"finished:5\""))
        // Marks made before 2026-10-18 kept the hyphens and still count here.
        assertEquals(uuid to BookFinishMark(true, 5), BookFinishMarks.decode("book_mark_$uuid", "finished:5"))
    }

    @Test
    fun anAudiobookshelfItemIdWithUnderscoresComesBackWhole() {
        val id = "li_8yfj2k3n4m"
        val key = BookFinishMarks.key(id)
        assertEquals(id to BookFinishMark(true, 5), BookFinishMarks.decode(key, BookFinishMarks.encode(id, BookFinishMark(true, 5))))
        // An id that would break the JSON string is read from the key.
        val odd = "a\"b"
        assertEquals("a_b" to BookFinishMark(true, 5), BookFinishMarks.decode("book_mark_a_b", BookFinishMarks.encode(odd, BookFinishMark(true, 5))))
    }

    @Test
    fun aValueFromThisBranchWithoutAUuidReadsItFromTheKey() {
        val uuid = "78d8476e-0221-43ce-9207-4ffebcbb99fb"
        assertEquals(uuid to BookFinishMark(true, 5), BookFinishMarks.decode(BookFinishMarks.key(uuid), "\"finished:5\""))
    }
}
