package com.retro99.reader.ui.tts

import kotlinx.coroutines.Job
import kotlin.test.Test
import kotlin.test.assertEquals

class OwnVoiceChunkCallbackTest {
    @Test
    fun `a cancelled synthesis asks native generation to stop`() {
        val request = Job()
        val callback = OwnVoiceChunkCallback(4, request) { false }
        assertEquals(1, callback(FloatArray(1)))
        request.cancel()
        assertEquals(0, callback(FloatArray(1)))
        assertEquals(1, OwnVoiceChunkCallback(4, Job()) { false }(FloatArray(1)))
    }

    @Test
    fun `an explicit stop and a run on both end generation`() {
        var stopped = false
        val callback = OwnVoiceChunkCallback(4, Job()) { stopped }
        assertEquals(1, callback(FloatArray(2)))
        assertEquals(1, callback(FloatArray(2)))
        assertEquals(0, callback(FloatArray(1)))
        val next = OwnVoiceChunkCallback(4, Job()) { stopped }
        stopped = true
        assertEquals(0, next(FloatArray(1)))
    }
}
