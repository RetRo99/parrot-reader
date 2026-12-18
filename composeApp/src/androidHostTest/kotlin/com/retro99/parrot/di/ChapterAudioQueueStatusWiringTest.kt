package com.retro99.parrot.di

import android.content.Context
import android.content.ContextWrapper
import com.retro99.reader.domain.tts.ChapterAudioQueueStatus
import com.retro99.reader.ui.tts.AndroidChapterAudioQueueStatus
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.koin.dsl.module
import sun.misc.Unsafe
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * The Settings row and the notification's "Open queue" action reach the queue through
 * [ChapterAudioQueueStatus], because `feature:settings:ui` does not depend on
 * `feature:reader:ui`. Resolved by interface, so a missing binding would not fail to
 * compile: the row would fall back to `ChapterAudioQueueStatus.None`, report an empty
 * queue for ever and open nothing, in silence.
 */
class ChapterAudioQueueStatusWiringTest {

    @Test
    fun `settings reads the queue through the real android implementation`() {
        RealAppGraph().use { graph ->
            graph.koin.loadModules(listOf(module { single<Context> { graph.fileContext() } }))
            assertIs<AndroidChapterAudioQueueStatus>(graph.koin.get<ChapterAudioQueueStatus>())
        }
    }

    @Test
    fun `an empty queue counts as nothing preparing and nothing waiting`() {
        RealAppGraph().use { graph ->
            graph.koin.loadModules(listOf(module { single<Context> { graph.fileContext() } }))
            val status = graph.koin.get<ChapterAudioQueueStatus>()
            val counts = runBlocking { status.counts.first() }
            assertEquals(0, counts.preparing)
            assertEquals(0, counts.waiting)
            assertEquals(0, counts.total)
        }
    }

    @Test
    fun `asking for the sheet reaches whoever hosts it`() {
        RealAppGraph().use { graph ->
            graph.koin.loadModules(listOf(module { single<Context> { graph.fileContext() } }))
            val status = graph.koin.get<ChapterAudioQueueStatus>()
            // The ask is made before anything collects, as a notification tap is: the host
            // may not be composed yet, and the ask must not be lost.
            status.requestOpen()
            assertEquals(Unit, runBlocking { status.openRequests.first() })
        }
    }

    private fun RealAppGraph.fileContext(): Context {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        return ((field.get(null) as Unsafe).allocateInstance(FileContext::class.java) as FileContext)
            .apply { root = stagingRoot }
    }

    private class FileContext : ContextWrapper(null) {
        lateinit var root: File
        override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
        override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
    }
}
