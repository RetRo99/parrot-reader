package com.retro99.reader.ui.tts

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertTrue

/** The lock behaviour across real threads; the rest of the coordinator's tests are in commonTest. */
class TtsPreparedChapterWriteCoordinatorThreadTest {
    @Test
    fun `a token is handed out while a chapter is being replaced`() {
        val writes = TtsPreparedChapterWriteCoordinator()
        val id = PreparedChapterId("book", "server", "chapter.xhtml")
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val replacing = thread { writes.replace(id) { writing.countDown(); release.await() } }
        try {
            assertTrue(writing.await(5, TimeUnit.SECONDS))
            // Delete all can take seconds; the main thread asking for a token must not wait for it.
            val token = CompletableFuture.supplyAsync { writes.token(id) }.get(1, TimeUnit.SECONDS)
            release.countDown()
            replacing.join()
            assertTrue(writes.runIfCurrent(id, token) { }, "taken during the replacement, so it is the new one")
        } finally {
            release.countDown()
        }
    }

}
