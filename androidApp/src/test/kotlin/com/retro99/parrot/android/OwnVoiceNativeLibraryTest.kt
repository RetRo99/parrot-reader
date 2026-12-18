package com.retro99.parrot.android

import com.retro99.base.ownvoice.OWN_VOICE
import kotlin.test.Test
import kotlin.test.assertTrue

/** The 24 MB sherpa-onnx library ships only in builds made with -Pparrot.ownVoice=true; the gate must not be on without it. */
class OwnVoiceNativeLibraryTest {
    @Test
    fun `own voice is not switched on in a build that leaves the native library out`() {
        val libraryShips = System.getProperty("parrot.ownVoice") == "true"
        assertTrue(!OWN_VOICE || libraryShips, "OWN_VOICE is true but libsherpa-onnx-jni.so is not packaged: build with -Pparrot.ownVoice=true")
    }
}
