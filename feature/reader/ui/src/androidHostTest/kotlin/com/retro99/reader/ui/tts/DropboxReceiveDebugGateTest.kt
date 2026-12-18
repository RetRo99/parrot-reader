package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertTrue

class DropboxReceiveDebugGateTest {
    @Test fun `the debug receive entry can only be called by code that opts in`() {
        val methods = TtsPreparedChapterBackupCore::class.java.declaredMethods.filter { it.name == "dropboxReceiveDebug" }
        assertTrue(methods.isNotEmpty())
        methods.forEach { assertTrue(it.isAnnotationPresent(DebugOnlyDropboxReceive::class.java), "${it.name} lacks the opt-in marker") }
    }
}
