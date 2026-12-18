package com.retro99.reader.ui.playback.auto

import com.retro99.reader.ui.navigator.ReadAloudSentencePlace
import com.retro99.reader.ui.tts.TtsSentence
import kotlinx.coroutines.test.runTest
import com.retro99.reader.ui.tts.TtsVoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CarReadAloudTest {
    private val system = TtsVoice("system-en", "System", "en-US")
    private val pack = TtsVoice("supertonic:0", "Installed neural voice", "en", isNeural = true)

    @Test
    fun `a compatible installed preferred pack wins over the system default`() {
        assertEquals(pack, carReadingVoice("en", pack.id, system.id, listOf(system, pack)))
    }

    @Test
    fun `a book without language can use the installed system default without setup`() {
        assertEquals(system, carReadingVoice(null, null, system.id, listOf(system, pack)))
        assertEquals(system, carReadingVoice("und", null, system.id, listOf(system, pack)))
    }

    @Test
    fun `the fallback never selects a pack awaiting download or an Android voice without its data`() {
        assertNull(carReadingVoice("en", pack.id, system.id, listOf(pack.copy(isDownloaded = false), system.copy(isDownloaded = false))))
        assertEquals(system, carReadingVoice("en", pack.id, system.id, listOf(pack.copy(isDownloaded = false), system)))
    }

    @Test
    fun `the installed multilingual pack can speak a French book when no French system voice exists`() {
        assertEquals(pack, carReadingVoice("fr-FR", system.id, system.id, listOf(system, pack)))
        assertNull(carReadingVoice("sw", system.id, system.id, listOf(system, pack)))
    }

    @Test
    fun `network voices never qualify even if preferred or registered as downloaded`() {
        assertNull(carReadingVoice("en", "endpoint:custom", null, listOf(pack.copy(id = "endpoint:custom"), system.copy(requiresNetwork = true))))
    }

    private val order = listOf("cover.xhtml", "one.xhtml", "two.xhtml")
    private val chapter = listOf(TtsSentence(0, "s0", "One."), TtsSentence(1, "s1", "Two."))
    private suspend fun text(href: String): List<TtsSentence> = if (href == order.first()) emptyList() else chapter

    @Test
    fun `start from a saved sentence or the newer synced chapter and skip a textless cover`() = runTest {
        val place = ReadAloudSentencePlace("two.xhtml", "s1", savedAtMs = 20)
        assertEquals(1, carReadAloudStart(order, place, "one.xhtml", 0.0, 10, ::text)?.index)
        val newer = carReadAloudStart(order, place, "one.xhtml", 0.0, 30, ::text)
        assertEquals("one.xhtml", newer?.href)
        assertEquals(0, newer?.index)
        assertEquals("one.xhtml", carReadAloudStart(order, null, null, null, null, ::text)?.href)
        assertNull(carReadAloudStart(order, null, null, null, null) { emptyList() })
    }

    @Test
    fun `a newer page or another device can resume partway through a chapter without sentence ids`() = runTest {
        val start = carReadAloudStart(order, null, "two.xhtml#page2", 0.6, 30, ::text)
        assertEquals("two.xhtml", start?.href)
        assertEquals(1, start?.index)
    }
}
