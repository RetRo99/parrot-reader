package com.retro99.reader.ui.service

import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.bridge.EpubReaderBridgeRegistry
import com.retro99.reader.ui.bridge.FakeEpubReaderBridge
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosEpubPublicationServiceTest {
    private val bridge = FakeEpubReaderBridge().also(EpubReaderBridgeRegistry::register)
    private val service = IosEpubPublicationService(RecordingAnalytics())

    private fun opens() = bridge.calls.count { it.startsWith("open") }

    @Test
    fun `a second open of a book still loading waits for its own open`() = runTest {
        val first = async { service.openPublication("/a.epub", "local", "a", BookType.EBOOK) }
        runCurrent()
        val second = async { service.openPublication("/a.epub", "local", "a", BookType.EBOOK) }
        runCurrent()
        assertFalse(second.isCompleted)
        assertEquals(2, opens())
        bridge.pendingOpens.forEach { it() }
        runCurrent()
        assertTrue(first.isCompleted && second.isCompleted)
    }

    @Test
    fun `an opened book opens again at once`() = runTest {
        val first = async { service.openPublication("/a.epub", "local", "a", BookType.EBOOK) }
        runCurrent()
        bridge.pendingOpens.removeFirst()()
        first.await()
        service.openPublication("/a.epub", "local", "a", BookType.EBOOK)
        assertEquals(1, opens())
    }

    @Test
    fun `a slower open of a book left before does not claim the open book`() = runTest {
        async { service.openPublication("/a.epub", "local", "a", BookType.EBOOK) }
        runCurrent()
        val b = async { service.openPublication("/b.epub", "local", "b", BookType.EBOOK) }
        runCurrent()
        bridge.pendingOpens.removeFirst()() // a, late
        runCurrent()
        val again = async { service.openPublication("/a.epub", "local", "a", BookType.EBOOK) }
        runCurrent()
        assertFalse(again.isCompleted)
        assertFalse(b.isCompleted)
        // The bridge's open cannot be cancelled: left waiting, the test never ends (it hung the iPhone run).
        while (bridge.pendingOpens.isNotEmpty()) {
            bridge.pendingOpens.removeFirst()()
            runCurrent()
        }
        assertTrue(again.isCompleted && b.isCompleted)
    }

    @Test
    fun `a late open of a book left before is dropped and the bridge keeps the newer book`() = runTest {
        val a = async { service.openPublication("/a.epub", "local", "a", BookType.EBOOK) }
        runCurrent()
        val b = async { service.openPublication("/b.epub", "local", "b", BookType.EBOOK) }
        runCurrent()
        bridge.pendingOpens[1]() // b, fast
        bridge.pendingOpens[0]() // a, late
        runCurrent()
        assertTrue(b.await().isOk)
        assertTrue(a.isCancelled)
        assertEquals("/b.epub", bridge.openedPath)
    }

    @Test
    fun `a late failure of a book left before keeps the open book`() = runTest {
        val a = async { service.openPublication("/a.epub", "local", "a", BookType.EBOOK) }
        runCurrent()
        val b = async { service.openPublication("/b.epub", "local", "b", BookType.EBOOK) }
        runCurrent()
        bridge.pendingOpens[1]()
        bridge.pendingFailures[0]() // a fails late
        runCurrent()
        assertTrue(a.isCancelled)
        b.await()
        service.openPublication("/b.epub", "local", "b", BookType.EBOOK)
        assertEquals(2, opens())
        assertEquals(2, bridge.calls.count { it == "close" })
    }
}
