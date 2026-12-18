package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals

class TtsPreviewEndTest {
    @Test
    fun `a skip during the preview gets the reading voice back after it`() {
        assertEquals(
            AfterPreview(resume = false, reloadReadingVoice = true, closeModel = false),
            afterPreview(resumeWanted = false, isReading = true, readingVoiceIsNeural = true, readingVoiceOn = false),
        )
    }

    @Test
    fun `a resume during the preview resumes and the resume reloads the voice`() {
        assertEquals(
            AfterPreview(resume = true, reloadReadingVoice = false, closeModel = false),
            afterPreview(resumeWanted = true, isReading = false, readingVoiceIsNeural = true, readingVoiceOn = false),
        )
    }

    @Test
    fun `a preview of the reading voice itself leaves it loaded`() {
        assertEquals(
            AfterPreview(resume = false, reloadReadingVoice = false, closeModel = false),
            afterPreview(resumeWanted = false, isReading = true, readingVoiceIsNeural = true, readingVoiceOn = true),
        )
    }

    @Test
    fun `paused reading loads nothing until play`() {
        assertEquals(
            AfterPreview(resume = false, reloadReadingVoice = false, closeModel = false),
            afterPreview(resumeWanted = false, isReading = false, readingVoiceIsNeural = true, readingVoiceOn = false),
        )
    }

    @Test
    fun `with the browser voice chosen the previewed model is closed`() {
        assertEquals(
            AfterPreview(resume = false, reloadReadingVoice = false, closeModel = true),
            afterPreview(resumeWanted = false, isReading = false, readingVoiceIsNeural = false, readingVoiceOn = false),
        )
        assertEquals(
            AfterPreview(resume = true, reloadReadingVoice = false, closeModel = true),
            afterPreview(resumeWanted = true, isReading = true, readingVoiceIsNeural = false, readingVoiceOn = false),
        )
    }
}
