package com.retro99.cloudaccount.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class CloudBookStorageStateTest {

    @Test
    fun theFlagIsOffUntilItHasBeenRead() {
        val storage = CloudBookStorageState(readFlag = { true }, isSignedIn = { true })

        assertFalse(storage.enabled.value)
    }

    @Test
    fun aReadThatSaysOnTurnsItOn() = runTest {
        val storage = CloudBookStorageState(readFlag = { true }, isSignedIn = { true })

        storage.refresh()

        assertTrue(storage.enabled.value)
    }

    @Test
    fun aReadThatSaysOffKeepsItOff() = runTest {
        val storage = CloudBookStorageState(readFlag = { false }, isSignedIn = { true })

        storage.refresh()

        assertFalse(storage.enabled.value)
    }

    @Test
    fun aMissingRowCountsAsOff() = runTest {
        val storage = CloudBookStorageState(readFlag = { null }, isSignedIn = { true })

        storage.refresh()

        assertFalse(storage.enabled.value)
    }

    @Test
    fun aFailedReadGivesOffEvenAfterOn() = runTest {
        var failing = false
        val storage = CloudBookStorageState(
            readFlag = { if (failing) error("offline") else true },
            isSignedIn = { true },
        )
        storage.refresh()
        assertTrue(storage.enabled.value)

        failing = true
        storage.refresh()

        assertFalse(storage.enabled.value)
    }

    @Test
    fun signedOutGivesOffAndNeverAsksTheServer() = runTest {
        var asked = 0
        var signedIn = true
        val storage = CloudBookStorageState(readFlag = { asked++; true }, isSignedIn = { signedIn })
        storage.refresh()
        assertTrue(storage.enabled.value)

        signedIn = false
        storage.refresh()

        assertFalse(storage.enabled.value)
        assertEquals(1, asked)
    }

    @Test
    fun cancellationIsNotSwallowed() = runTest {
        val storage = CloudBookStorageState(readFlag = { throw CancellationException("stop") }, isSignedIn = { true })

        assertFailsWith<CancellationException> { storage.refresh() }
    }

    @Test
    fun theLatestStartedRefreshWinsWhenTheEarlierOneFinishesLast() = runTest {
        val first = CompletableDeferred<Boolean?>()
        val second = CompletableDeferred<Boolean?>()
        val answers = ArrayDeque(listOf(first, second))
        val storage = CloudBookStorageState(readFlag = { answers.removeFirst().await() }, isSignedIn = { true })

        launch { storage.refresh() }
        runCurrent()
        launch { storage.refresh() }
        runCurrent()
        second.complete(false)
        runCurrent()
        first.complete(true)
        runCurrent()

        assertFalse(storage.enabled.value)
    }
}
