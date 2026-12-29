package com.retro99.reader.ui.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.fail

@OptIn(ExperimentalCoroutinesApi::class)
class OwnVoiceEngineTest {
    @Test
    fun `Play waiting during idle expiry still gets an engine`() = runTest {
        val engine = Any()
        val replacement = Any()
        val available = ArrayDeque(listOf(engine, replacement))
        val released = mutableListOf<Any>()
        val holder = OwnVoiceEngine(
            scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            open = { available.removeFirst() },
            close = { released += it },
        )
        assertSame(engine, holder.withEngine({ false }) { it })

        val finish = CompletableDeferred<Unit>()
        val generation = async(start = CoroutineStart.UNDISPATCHED) {
            holder.withEngine({ false }) {
                finish.await()
                it
            }
        }
        advanceTimeBy(OWN_VOICE_IDLE_RELEASE_MS)
        runCurrent()
        assertEquals(emptyList(), released)

        val play = async(start = CoroutineStart.UNDISPATCHED) { holder.withEngine({ false }) { it } }
        finish.complete(Unit)
        assertSame(engine, generation.await())
        assertSame(engine, play.await())
        assertEquals(emptyList(), released)

        advanceTimeBy(OWN_VOICE_IDLE_RELEASE_MS)
        runCurrent()
        assertEquals(listOf(engine), released)
        assertFalse(holder.isReady())
        assertSame(replacement, holder.withEngine({ false }) { it })
        holder.release()
        advanceTimeBy(OWN_VOICE_IDLE_RELEASE_MS)
        runCurrent()
        assertEquals(listOf(engine, replacement), released)
    }

    @Test
    fun `explicit stop cancels queued generation while release waits for active generation`() = runTest {
        var stopped = false
        val engine = Any()
        val released = mutableListOf<Any>()
        val holder = OwnVoiceEngine(backgroundScope, { engine }, { released += it })
        assertSame(engine, holder.withEngine({ stopped }) { it })

        val finish = CompletableDeferred<Unit>()
        val generation = async(start = CoroutineStart.UNDISPATCHED) {
            holder.withEngine({ stopped }) {
                finish.await()
                it
            }
        }
        val queued = async(start = CoroutineStart.UNDISPATCHED) {
            holder.withEngine({ stopped }) { fail("stopped request entered generation") }
        }
        stopped = true
        val release = async(start = CoroutineStart.UNDISPATCHED) { holder.release() }
        assertEquals(emptyList(), released)

        finish.complete(Unit)
        assertSame(engine, generation.await())
        assertNull(queued.await())
        release.await()
        assertEquals(listOf(engine), released)
    }
}
