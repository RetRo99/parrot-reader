package com.retro99.parrot.android.qa

import kotlin.test.Test
import kotlin.test.assertFailsWith

/** Runs on the release variant's classes: the clip-as-microphone (an audio import path) must not be compiled into release at all. */
class OwnVoiceTestMicrophoneReleaseTest {
    @Test
    fun `release carries no test microphone`() {
        listOf("com.retro99.reader.ui.tts.FileMicrophone", "com.retro99.parrot.android.qa.OwnVoiceFileMicrophone").forEach { name ->
            assertFailsWith<ClassNotFoundException>(name) { Class.forName(name) }
        }
    }
}
