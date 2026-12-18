package com.retro99.home.ui.navigation

import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class LibraryRemovalsTest {
    @Test
    fun theLibrarysIdsAreObservedAgainAfterAnError() = runTest {
        var attempts = 0
        val errors = mutableListOf<Throwable>()
        val ids = flow {
            if (attempts++ == 0) throw IllegalStateException("database closed")
            emit(setOf("a"))
            emit(emptySet())
        }

        val seen = ids.retryAfterErrors(pause = 1.seconds, onError = errors::add).take(2).toList()

        assertEquals(listOf(setOf("a"), emptySet()), seen)
        assertEquals(listOf("database closed"), errors.map { it.message })
    }
}
