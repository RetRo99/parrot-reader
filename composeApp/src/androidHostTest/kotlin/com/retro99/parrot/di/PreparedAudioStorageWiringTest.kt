package com.retro99.parrot.di

import android.content.Context
import android.content.ContextWrapper
import com.retro99.reader.domain.tts.PreparedAudioStorage
import com.retro99.reader.ui.tts.AndroidPreparedAudioStorage
import java.io.File
import kotlinx.coroutines.runBlocking
import org.koin.dsl.module
import sun.misc.Unsafe
import kotlin.test.Test
import kotlin.test.assertIs

class PreparedAudioStorageWiringTest {
    @Test
    fun `settings reads the prepared total through the real android implementation`() {
        RealAppGraph().use { graph ->
            val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
            val context = ((field.get(null) as Unsafe).allocateInstance(FileContext::class.java) as FileContext).apply {
                root = graph.stagingRoot
            }
            graph.koin.loadModules(listOf(module { single<Context> { context } }))
            // The Settings view model resolves this by interface; a missing binding would
            // silently report no prepared audio at all.
            assertIs<AndroidPreparedAudioStorage>(graph.koin.get<PreparedAudioStorage>())
        }
    }

    @Test
    fun `book detail reads the same binding for design decision 8`() {
        RealAppGraph().use { graph ->
            val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
            val context = ((field.get(null) as Unsafe).allocateInstance(FileContext::class.java) as FileContext).apply {
                root = graph.stagingRoot
            }
            graph.koin.loadModules(listOf(module { single<Context> { context } }))
            // BookDetailViewModel resolves the same interface lazily when a book leaves the
            // device. Without a binding it would fall back to PreparedAudioStorage.None and
            // delete nothing, in silence — which is the bug design decision 8 fixes.
            val storage = graph.koin.get<PreparedAudioStorage>()
            assertIs<AndroidPreparedAudioStorage>(storage)
            runBlocking { storage.deleteBook("a-book-that-prepared-nothing") }
        }
    }

    private class FileContext : ContextWrapper(null) {
        lateinit var root: File
        override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
        override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
    }
}
