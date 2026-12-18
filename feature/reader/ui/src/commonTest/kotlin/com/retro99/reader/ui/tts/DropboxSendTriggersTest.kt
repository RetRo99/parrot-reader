package com.retro99.reader.ui.tts

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceUntilIdle
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class DropboxSendTriggersTest {
    @Test fun `a start with sharing already on sweeps without any change`() = runTest {
        var sweeps = 0
        // A change flow that never emits: the startup sweep must not depend on it.
        val triggers = DropboxSendTriggers({ true }, MutableSharedFlow(), {}, { sweeps++ })
        triggers.start(this)
        advanceUntilIdle()
        assertEquals(1, sweeps)
        coroutineContext[kotlinx.coroutines.Job]!!.children.forEach { it.cancel() }
    }

    @Test fun `a start with sharing off does not sweep`() = runTest {
        var sweeps = 0
        val triggers = DropboxSendTriggers({ false }, MutableSharedFlow(), {}, { sweeps++ })
        triggers.start(this)
        advanceUntilIdle()
        assertEquals(0, sweeps)
        coroutineContext[kotlinx.coroutines.Job]!!.children.forEach { it.cancel() }
    }

    @Test fun `turning sharing on resumes and sweeps and turning it off does not`() = runTest {
        var sweeps = 0
        var resumes = 0
        val changes = MutableStateFlow(false to false)
        val triggers = DropboxSendTriggers({ false }, changes, { resumes++ }, { sweeps++ })
        triggers.start(this)
        advanceUntilIdle()
        assertEquals(0, sweeps)
        changes.value = true to false
        advanceUntilIdle()
        assertEquals(1, sweeps)
        assertEquals(1, resumes)
        changes.value = false to false
        advanceUntilIdle()
        assertEquals(1, sweeps)
        coroutineContext[kotlinx.coroutines.Job]!!.children.forEach { it.cancel() }
    }
}
