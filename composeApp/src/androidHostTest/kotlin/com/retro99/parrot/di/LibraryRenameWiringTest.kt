package com.retro99.parrot.di

import android.content.Context
import android.content.ContextWrapper
import com.retro99.reader.domain.tts.PreparedAudioStorage
import com.retro99.reader.ui.tts.AndroidPreparedAudioStorage
import com.retro99.sync.domain.BookIdReconciler
import com.retro99.sync.domain.LibraryBookMerger
import org.koin.dsl.module
import sun.misc.Unsafe
import java.io.File
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertSame

/**
 * Round 1's device check found what no hand-built host test could: the Koin compiler plugin ignores a constructor
 * parameter that has a default value, so the reconciler got a no-op PreparedAudioStorage and the importer and the
 * reconciler got a lock each. This starts the app's real graph and checks the pieces a rename depends on.
 * The lock is no longer checked here: LibraryImportLock is an object, so there is only one and no wiring can give a
 * second (QA-BUG-0897: that check could not fail).
 */
class LibraryRenameWiringTest {

    @Test
    fun `the reconciler and the merger get the real prepared audio storage and not a default`() {
        withGraph { graph ->
            val merger = graph.koin.get<BookIdReconciler>().privateField("merger")!!
            assertSame(graph.koin.get<LibraryBookMerger>(), merger)
            val storage = (merger.privateField("preparedAudio") as Lazy<*>).value
            assertIs<AndroidPreparedAudioStorage>(storage)
            assertSame(graph.koin.get<PreparedAudioStorage>(), storage)
        }
    }

    private fun withGraph(block: (RealAppGraph) -> Unit) {
        RealAppGraph().use { graph ->
            val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
            val context = ((field.get(null) as Unsafe).allocateInstance(FileContext::class.java) as FileContext).apply {
                root = graph.stagingRoot
            }
            graph.koin.loadModules(listOf(module { single<Context> { context } }))
            block(graph)
        }
    }

    private class FileContext : ContextWrapper(null) {
        lateinit var root: File
        override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
        override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
    }
}
