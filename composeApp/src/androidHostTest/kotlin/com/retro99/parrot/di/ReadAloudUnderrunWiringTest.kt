package com.retro99.parrot.di

import android.content.Context
import android.content.ContextWrapper
import com.retro99.database.api.tts.ListeningActivityRecorder
import com.retro99.database.api.tts.TtsDeviceVoiceChapterHistoryDatabase
import com.retro99.reader.domain.tts.ChapterAudioQueueStatus
import com.retro99.reader.ui.navigator.AndroidTtsController
import com.retro99.reader.ui.tts.PreparationPauseState
import com.retro99.reader.ui.tts.QueueChapterAudioQueueStatus
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSynthesisUnderrunRecord
import com.retro99.reader.ui.tts.TtsSynthesisResult
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.TtsVoice
import java.io.File
import okio.Path
import org.koin.dsl.module
import sun.misc.Unsafe
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * RA-3 (c) and design decision 3: the engine counts live waits in the app-wide record the
 * Listen sheet reads. The Koin compiler plugin skips constructor parameters that have a
 * default value, so a defaulted record gave the engine a private one and the sheet never
 * heard about a wait (seen on the Galaxy S24, 2026-10-18).
 */
class ReadAloudUnderrunWiringTest {
    @Test
    fun `the engine reports waits to the app wide record the Listen sheet reads`() =
        withEngine { graph, engine ->
            assertSame(graph.koin.get<TtsSynthesisUnderrunRecord>(), engine.field("underruns"))
        }

    /**
     * RA-30: F2e thought the engine's chapter history and listening record were null in the
     * app. Both are nullable with bindings, so the generated code asks for them.
     */
    @Test
    fun `the engine gets the app's device voice history and listening record`() =
        withEngine { graph, engine ->
            assertSame(graph.koin.get<TtsDeviceVoiceChapterHistoryDatabase>(), engine.field("deviceVoiceHistory"))
            assertSame(graph.koin.get<ListeningActivityRecorder>(), engine.field("listeningActivity"))
        }

    /**
     * Koin-defaults sweep: the plugin never injects a non-nullable parameter that has a
     * default, so the Android read-aloud controller had a pause state of its own. Kotlin
     * compiles a defaulted parameter into a constructor taking DefaultConstructorMarker.
     */
    @Test
    fun `the android read aloud controller takes every parameter from the graph`() {
        val defaulted = AndroidTtsController::class.java.declaredConstructors.filter { constructor ->
            constructor.parameterTypes.any { type -> type.name == "kotlin.jvm.internal.DefaultConstructorMarker" }
        }
        assertEquals(emptyList(), defaulted.map { it.toString() })
    }

    @Test
    fun `the preparation pause state is one app wide instance for the controller and the queue readers`() =
        RealAppGraph().use { graph ->
            graph.koin.loadModules(listOf(module { single<Context> { graph.fileContext() } }))
            val shared = graph.koin.get<PreparationPauseState>()
            assertSame(shared, graph.koin.get<PreparationPauseState>())
            val status = graph.koin.get<ChapterAudioQueueStatus>()
            assertSame(shared, QueueChapterAudioQueueStatus::class.java.getDeclaredField("pauseState").apply { isAccessible = true }.get(status))
        }

    private fun withEngine(block: (RealAppGraph, TtsReadAloudEngine) -> Unit) =
        RealAppGraph().use { graph ->
            graph.koin.loadModules(listOf(module {
                single<Context> { graph.fileContext() }
                single<TtsSynthesizer> { HostSynthesizer() }
            }))
            block(graph, graph.koin.get<TtsReadAloudEngine>())
        }

    private fun TtsReadAloudEngine.field(name: String): Any? =
        TtsReadAloudEngine::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this)

    private fun RealAppGraph.fileContext(): Context {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        return ((field.get(null) as Unsafe).allocateInstance(FileContext::class.java) as FileContext).apply {
            root = stagingRoot
        }
    }

    private class FileContext : ContextWrapper(null) {
        lateinit var root: File
        override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
        override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
    }

    private class HostSynthesizer : TtsSynthesizer {
        override fun isReady() = true
        override suspend fun awaitReady(timeoutMs: Long) = true
        override fun availableVoices() = emptyList<TtsVoice>()
        override fun defaultVoice(): TtsVoice? = null
        override suspend fun synthesize(text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?): TtsSynthesisResult =
            error("This graph test does not synthesize")
        override fun stop() = Unit
        override suspend fun release() = Unit
    }
}
