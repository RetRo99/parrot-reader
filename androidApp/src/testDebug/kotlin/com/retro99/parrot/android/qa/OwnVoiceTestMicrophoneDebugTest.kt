package com.retro99.parrot.android.qa

import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

/** The debug build has the test microphone, in the debug source set only (the library module carries none). */
class OwnVoiceTestMicrophoneDebugTest {
    @Test
    fun `debug has the test microphone and the library has none`() {
        assertNotNull(Class.forName("com.retro99.parrot.android.qa.OwnVoiceFileMicrophone"))
        assertFailsWith<ClassNotFoundException> { Class.forName("com.retro99.reader.ui.tts.FileMicrophone") }
    }
}
