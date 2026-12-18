package com.retro99.books.ui.detail

import com.retro99.base.result.AppError
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class BookGoneCheckTest {

    private val syncRunning = MutableStateFlow(false)
    private var left = 0
    private var lookUps = 0
    private var lookUpResult: AppError? = AppError.NotFoundError("gone")

    private fun TestScope.check() = BookGoneCheck(
        scope = backgroundScope,
        syncRunning = syncRunning,
        lookUpAgain = { lookUps++; lookUpResult },
        onGone = { left++ },
    )

    @Test
    fun `a book still missing when a running sync ends leaves the page once`() = runTest {
        val check = check()
        syncRunning.value = true

        check.missed()
        check.missed()
        // A sync far longer than the old fixed wait keeps the page.
        advanceTimeBy(60_000)
        assertEquals(0, left)

        syncRunning.value = false
        runCurrent()

        assertEquals(1, left)
        assertEquals(1, lookUps)
    }

    @Test
    fun `a book that comes back during the sync keeps the page`() = runTest {
        val check = check()
        syncRunning.value = true

        check.missed()
        advanceTimeBy(10_000)
        check.found()
        syncRunning.value = false
        advanceUntilIdle()

        assertEquals(0, left)
    }

    @Test
    fun `a book found when looked up after the sync keeps the page`() = runTest {
        lookUpResult = null
        val check = check()
        syncRunning.value = true

        check.missed()
        runCurrent()
        syncRunning.value = false
        advanceUntilIdle()

        assertEquals(0, left)
    }

    @Test
    fun `a real deletion with no sync leaves after the settle`() = runTest {
        val check = check()

        check.missed()
        advanceTimeBy(1_999)
        assertEquals(0, left)
        advanceTimeBy(2)
        runCurrent()

        assertEquals(1, left)
        assertEquals(1, lookUps)
    }

    @Test
    fun `a miss just after a sync finished does not wait for another sync`() = runTest {
        val check = check()
        syncRunning.value = true
        runCurrent()
        syncRunning.value = false

        check.missed()
        advanceTimeBy(2_001)
        runCurrent()

        assertEquals(1, left)
    }

    @Test
    fun `a book that comes back during the settle stays`() = runTest {
        val check = check()

        check.missed()
        advanceTimeBy(1_000)
        check.found()
        advanceUntilIdle()

        assertEquals(0, left)
        assertEquals(0, lookUps)
    }

    @Test
    fun `a partial removal then a short miss during a sync stays`() = runTest {
        lookUpResult = null
        val check = check()

        check.removalFinished()
        check.found()
        syncRunning.value = true
        check.missed()
        advanceTimeBy(5_000)
        assertEquals(0, lookUps)
        syncRunning.value = false
        runCurrent()

        assertEquals(0, left)
        assertEquals(1, lookUps)
    }

    @Test
    fun `a partial removal found before it finished then a short miss during a sync stays`() = runTest {
        lookUpResult = null
        val check = check()

        check.found()
        check.removalFinished()
        syncRunning.value = true
        check.missed()
        advanceTimeBy(5_000)
        assertEquals(0, lookUps)
        syncRunning.value = false
        runCurrent()

        assertEquals(0, left)
        assertEquals(1, lookUps)
    }

    @Test
    fun `a sync that starts during the settle is waited for`() = runTest {
        val check = check()

        check.missed()
        advanceTimeBy(1_000)
        syncRunning.value = true
        advanceTimeBy(10_000)
        assertEquals(0, lookUps)
        syncRunning.value = false
        runCurrent()

        assertEquals(1, left)
    }

    @Test
    fun `a partial removal finished during a sync after a miss waits for the sync and stays`() = runTest {
        val check = check()
        syncRunning.value = true

        check.missed()
        runCurrent()
        check.removalFinished()
        advanceTimeBy(10_000)
        assertEquals(0, lookUps)
        lookUpResult = null
        syncRunning.value = false
        runCurrent()

        assertEquals(0, left)
        assertEquals(1, lookUps)
    }

    @Test
    fun `a removal finished after a miss that then finds the book stays`() = runTest {
        lookUpResult = null
        val check = check()

        check.missed()
        runCurrent()
        check.removalFinished()
        runCurrent()

        assertEquals(0, left)
        assertEquals(1, lookUps)
    }

    @Test
    fun `a removal this page finished leaves a missing book without the settle`() = runTest {
        val check = check()

        check.missed()
        runCurrent()
        check.removalFinished()
        runCurrent()

        assertEquals(1, left)
    }

    @Test
    fun `a removal finished before the miss leaves after the settle`() = runTest {
        val check = check()

        check.removalFinished()
        runCurrent()
        assertEquals(0, left)
        check.missed()
        advanceTimeBy(1_999)
        assertEquals(0, left)
        advanceTimeBy(2)
        runCurrent()

        assertEquals(1, left)
    }
}
