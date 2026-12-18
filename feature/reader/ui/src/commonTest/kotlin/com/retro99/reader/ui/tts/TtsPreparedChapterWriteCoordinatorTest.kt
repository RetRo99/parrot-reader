package com.retro99.reader.ui.tts

import okio.Path
import okio.Path.Companion.toPath
import okio.FileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TtsPreparedChapterWriteCoordinatorTest {
    @Test
    fun `delete or replacement invalidates a delayed live save`() {
        val writes = TtsPreparedChapterWriteCoordinator()
        val id = PreparedChapterId("book", "server", "chapter.xhtml")
        val token = writes.token(id)
        var wrote = false

        writes.replace(id) { }
        assertFalse(writes.runIfCurrent(id, token) { wrote = true })
        assertFalse(wrote)

        val current = writes.token(id)
        assertTrue(writes.runIfCurrent(id, current) { wrote = true })
        assertTrue(wrote)
    }

    @Test
    fun `a delayed save cannot recreate a chapter deleted after it was queued`() {
        val root = createTestDirectory("stale-prepared-save")
        try {
            val writes = TtsPreparedChapterWriteCoordinator()
            val store = testPreparedStore(root)
            val id = PreparedChapterId("book", "server", "chapter.xhtml")
            val settings = PreparedVoiceSettings("system", null, 1f, 1f)
            val key = TtsAudioCacheStore(root).key("system", null, 1f, 1f, "sentence")
            val token = writes.token(id)
            writes.replace(id) { store.delete(id) }

            assertFalse(writes.runIfCurrent(id, token) { store.begin(id, settings, listOf(key)) })
            assertEquals(PreparedChapterState.NotPrepared, store.state(id, settings))
        } finally {
            root.deleteRecursively()
        }
    }
}
