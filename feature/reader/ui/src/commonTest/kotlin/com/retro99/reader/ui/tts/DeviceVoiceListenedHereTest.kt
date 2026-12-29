package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.reader.domain.model.PrepareAutoOnNotice
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceVoiceListenedHereTest {
    private val root = createTestDirectory("listened-here")
    private val source = (root.parent!! / (root.name + "-source.wav")).also { it.writeBytes(ByteArray(2_000) { 1 }) }
    private val store = testPreparedStore(root)
    private val id = PreparedChapterId("book", "server", "chapter.xhtml")
    private val voice = PreparedVoiceSettings("system", null, 1f, 1f)
    private val key = TtsAudioCacheStore(root).key("system", null, 1f, 1f, "A sentence.")

    @AfterTest fun cleanup() { root.deleteTestTree(); systemFileSystem.delete(source) }

    private fun completeChapter(automatic: Boolean, whileCharging: Boolean = false) {
        if (automatic) store.beginAutomatic(id, voice, listOf(key), whileCharging = whileCharging)
        else store.begin(id, voice, listOf(key))
        store.add(id, key, source, 500)
        store.markComplete(id)
        if (whileCharging) store.markWhileChargingComplete(id, distanceFromCheckpoint = 0)
    }

    @Test fun `a chapter saved while listening is evidence of earlier listening`() {
        completeChapter(automatic = true)
        assertTrue(store.hasChapterSavedWhileListening())
    }

    @Test fun `chapters made while charging or by hand are not evidence`() {
        assertFalse(store.hasChapterSavedWhileListening())
        completeChapter(automatic = false)
        assertFalse(store.hasChapterSavedWhileListening())
        completeChapter(automatic = true, whileCharging = true)
        assertFalse(store.hasChapterSavedWhileListening())
    }

    @Test fun `an earlier listener with a history row is marked at start without opting into charging preparation`() = runTest {
        val settings = MutableStateFlow(ReaderSettingsDomainModel())
        recordDeviceVoiceListenedHere(settings, { settings.value = it }, MutableStateFlow(listOf(Unit)), earlierEvidence = { false })

        assertTrue(settings.value.deviceVoiceListenedHere)
        assertTrue(settings.value.hasListenedWithDeviceVoice)
        assertFalse(settings.value.prepareUpcomingWhileCharging)
        assertEquals(PrepareAutoOnNotice.NONE, settings.value.prepareAutoOnNotice)
    }

    @Test fun `phase A evidence alone marks an earlier listener`() = runTest {
        val settings = MutableStateFlow(ReaderSettingsDomainModel())
        recordDeviceVoiceListenedHere(settings, { settings.value = it }, MutableStateFlow(emptyList<Unit>()), earlierEvidence = { true })
        assertTrue(settings.value.deviceVoiceListenedHere)
    }

    @Test fun `a new listener is marked after the first finished sentence`() = runTest {
        val settings = MutableStateFlow(ReaderSettingsDomainModel())
        val history = MutableStateFlow(emptyList<Unit>())
        val watch = async { recordDeviceVoiceListenedHere(settings, { settings.value = it }, history, earlierEvidence = { false }) }
        runCurrent()
        assertFalse(settings.value.deviceVoiceListenedHere)

        history.value = listOf(Unit)
        watch.await()
        assertTrue(settings.value.deviceVoiceListenedHere)
        assertFalse(settings.value.prepareUpcomingWhileCharging)
    }

    @Test fun `someone who chose off stays off and gets no notice`() = runTest {
        val settings = MutableStateFlow(ReaderSettingsDomainModel(prepareUpcomingWhileChargingChosen = true))
        recordDeviceVoiceListenedHere(settings, { settings.value = it }, MutableStateFlow(listOf(Unit)), earlierEvidence = { false })
        assertTrue(settings.value.deviceVoiceListenedHere)
        assertFalse(settings.value.prepareUpcomingWhileCharging)
        assertEquals(PrepareAutoOnNotice.NONE, settings.value.prepareAutoOnNotice)
    }

    @Test fun `already marked phones are left alone`() = runTest {
        val marked = ReaderSettingsDomainModel(deviceVoiceListenedHere = true, prepareAutoOnNotice = PrepareAutoOnNotice.SHOWN)
        val settings = MutableStateFlow(marked)
        var saves = 0
        recordDeviceVoiceListenedHere(settings, { saves++ }, MutableStateFlow(listOf(Unit)), earlierEvidence = { true })
        assertEquals(0, saves)
    }
}
