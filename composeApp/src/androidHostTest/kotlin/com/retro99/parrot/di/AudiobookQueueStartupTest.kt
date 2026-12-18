package com.retro99.parrot.di

import com.retro99.base.AppInitializer
import com.retro99.reader.domain.queue.AudiobookQueueCleanup
import com.retro99.reader.ui.audiobook.AudiobookQueueRunner
import org.koin.core.annotation.KoinInternalApi
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Up next queue advances when a book ends with no player screen open: after a cold start
 * (resume from the notification or the mini player) nothing had created the runner that listens
 * for the end, because it was only made when a player screen opened.
 */
class AudiobookQueueStartupTest {

    @OptIn(KoinInternalApi::class)
    private fun startsWithTheApp(type: KClass<*>) = RealAppGraph().use { graph ->
        // By definition, not getAll: building every initializer needs Android services the host lacks.
        val bound = graph.koin.instanceRegistry.instances.values.map { it.beanDefinition }.filter { it.primaryType == type }
        assertEquals(1, bound.size, "$type is declared once")
        assertTrue(AppInitializer::class in bound.single().secondaryTypes, "$type is created at app start")
    }

    @Test
    fun `the queue runner is created at app start, not when a player screen opens`() = startsWithTheApp(AudiobookQueueRunner::class)

    @Test
    fun `the queue cleanup is created at app start`() = startsWithTheApp(AudiobookQueueCleanup::class)

    @Test
    fun `the queue cleanup can be built from the app's own graph`() = RealAppGraph().use { graph ->
        graph.koin.get<AudiobookQueueCleanup>()
        Unit
    }
}
