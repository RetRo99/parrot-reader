package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals

class ChapterPageCalculatorTest {

    private fun result(current: Int, total: Int) = """{"status":"success","currentPage":$current,"totalPages":$total}"""

    @Test
    fun webCountsEveryPage() {
        val info = ChapterPageCalculator.parsePageResult(result(5, 5), blankEndPages = 0)!!
        assertEquals(5, info.currentPage)
        assertEquals(5, info.totalPages)
    }

    @Test
    fun nativeLeavesOutTheBlankEndPage() {
        assertEquals(4, ChapterPageCalculator.parsePageResult(result(2, 5))!!.totalPages)
    }

    @Test
    fun totalIsNeverBelowTheCurrentPage() {
        assertEquals(5, ChapterPageCalculator.parsePageResult(result(5, 5))!!.totalPages)
        assertEquals(1, ChapterPageCalculator.parsePageResult(result(1, 1))!!.totalPages)
    }
}
