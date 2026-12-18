package com.retro99.parrot.di

import android.content.Context
import android.content.ContextWrapper
import com.retro99.base.AppInitializer
import com.retro99.reader.ui.tts.TtsSynthesisResult
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.TtsVoice
import java.io.File
import okio.Path
import org.koin.dsl.module
import sun.misc.Unsafe
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertSame

/**
 * The chapter-audio queue has to be one app-wide instance and it has to be reached at app
 * start, because that is what makes it survive an app kill: the claim of the process that
 * is gone goes back to the queue and the chapters carry on. Phase B has no WorkManager, so
 * this initializer is the whole of its recovery.
 *
 * It is internal to the reader module, so it is named rather than typed here; what matters
 * is that the real graph can build it, with the profile's database and the publication
 * service it needs.
 */
class ChapterAudioQueueWiringTest {

    @Test
    fun `the chapter audio queue resolves from the real app graph as one app wide initializer`() {
        RealAppGraph().use { graph ->
            val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
            val context = ((field.get(null) as Unsafe).allocateInstance(FileContext::class.java) as FileContext).apply {
                root = graph.stagingRoot
            }
            graph.koin.loadModules(listOf(module {
                single<Context> { context }
                single<TtsSynthesizer> { HostSynthesizer() }
            }))

            val queue = graph.koin.getAll<AppInitializer>()
                .singleOrNull { initializer -> initializer::class.qualifiedName == QUEUE_CLASS }
            assertNotNull(queue, "no $QUEUE_CLASS among the app initializers")
            assertSame(
                queue,
                graph.koin.getAll<AppInitializer>()
                    .single { initializer -> initializer::class.qualifiedName == QUEUE_CLASS },
            )
        }
    }

    private companion object {
        const val QUEUE_CLASS = "com.retro99.reader.ui.tts.AndroidTtsChapterAudioQueue"
    }

    /** The graph builds every initializer, and some of them want a synthesizer. */
    private class HostSynthesizer : TtsSynthesizer {
        override fun isReady() = true
        override suspend fun awaitReady(timeoutMs: Long) = true
        override fun availableVoices() = emptyList<TtsVoice>()
        override fun defaultVoice(): TtsVoice? = null
        override suspend fun synthesize(
            text: String,
            voiceId: String?,
            rate: Float,
            pitch: Float,
            outputFile: Path,
            language: String?,
        ): TtsSynthesisResult = error("This graph test does not synthesize")
        override fun stop() = Unit
        override suspend fun release() = Unit
    }

    private class FileContext : ContextWrapper(null) {
        lateinit var root: File
        override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
        override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
    }
}
