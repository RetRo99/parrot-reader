package com.retro99.statistics.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** A reading session names the chapter it ended in: the book's own words, blank in a session recording (owner, 2026-11-15). */
class SessionDetailReplayMaskTest {
    @Test
    fun theLineWithTheChapterTitleIsMasked() {
        val source = File("src/commonMain/kotlin/com/retro99/statistics/ui/SessionDetailContent.kt").readText()
        assertTrue(".noSessionReplay()" in source)
    }
}
