package com.retro99.books.domain

import com.retro99.books.domain.BookDetailsError.AddSeriesName
import com.retro99.books.domain.BookDetailsError.AddTitle
import com.retro99.books.domain.BookDetailsError.ShortenDescription
import com.retro99.books.domain.BookDetailsError.UseNumber
import com.retro99.books.domain.BookDetailsField.Description
import com.retro99.books.domain.BookDetailsField.SeriesName
import com.retro99.books.domain.BookDetailsField.SeriesNumber
import com.retro99.books.domain.BookDetailsField.Title
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BookDetailsEditingTest {
    private val book = BookDetailsFields("Emma", "Jane Austen", "Austen", "2", "A novel.")

    @Test
    fun aValidFormHasNoErrors() {
        listOf("2", "2.5", "02", "1234", "").forEach { number ->
            assertEquals(emptyMap(), validateBookDetails(book.copy(seriesNumber = number)), number)
        }
    }

    @Test
    fun eachRuleGivesItsSentence() {
        assertEquals(mapOf(Title to AddTitle), validateBookDetails(book.copy(title = "   ")))
        listOf("two", "2.55", "12345", "2,5", "-1").forEach { number ->
            assertEquals(mapOf(SeriesNumber to UseNumber), validateBookDetails(book.copy(seriesNumber = number)), number)
        }
        assertEquals(mapOf(SeriesName to AddSeriesName), validateBookDetails(book.copy(seriesName = " ")))
        assertEquals(emptyMap(), validateBookDetails(book.copy(description = "x".repeat(DESCRIPTION_MAX_LENGTH))))
        assertEquals(mapOf(Description to ShortenDescription), validateBookDetails(book.copy(description = "x".repeat(DESCRIPTION_MAX_LENGTH + 1))))
    }

    @Test
    fun onlyChangedFieldsAreOverriddenTrimmedAndEmptiedOnesClear() {
        assertEquals(BookDetailsOverride(), bookDetailsOverride(book, book.copy(title = " Emma ")))
        assertEquals(
            BookDetailsOverride(title = "Mine", authors = "", description = ""),
            bookDetailsOverride(book, book.copy(title = " Mine", authors = "  ", description = "")),
        )
        // Series name and number go together.
        assertEquals(BookDetailsOverride(seriesName = "Austen", seriesNumber = "3"), bookDetailsOverride(book, book.copy(seriesNumber = "3")))
    }

    @Test
    fun seriesNumbersShowWithoutATrailingZero() {
        assertEquals("2", formatSeriesNumber(2.0))
        assertEquals("2.5", formatSeriesNumber(2.5))
        assertEquals("", formatSeriesNumber(null))
    }

    @Test
    fun onlyJpegPngAndWebpUpTo10MbAreUsableCovers() {
        assertEquals("image/jpeg", coverImageType(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)))
        assertEquals("image/png", coverImageType(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())))
        assertEquals("image/webp", coverImageType("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".encodeToByteArray()))
        assertNull(coverImageType("GIF89a".encodeToByteArray()))
        assertNull(coverImageType(ByteArray(0)))
        assertNull(coverImageType(ByteArray(COVER_MAX_BYTES + 1).also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte() }))
    }
}
