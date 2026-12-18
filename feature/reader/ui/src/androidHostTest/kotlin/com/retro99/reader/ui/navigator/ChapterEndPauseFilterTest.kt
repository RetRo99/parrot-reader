package com.retro99.reader.ui.navigator

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A false chapter end during an "End of ch." pause must not start the next chapter. */
class ChapterEndPauseFilterTest {

    @Test
    fun `chapter ends during an end of chapter pause are dropped`() = runTest(UnconfinedTestDispatcher()) {
        val ends = MutableSharedFlow<String>()
        var pending: String? = null
        val seen = mutableListOf<String>()
        val job = launch { ends.unlessPausedAtChapterEnd { pending }.toList(seen) }

        ends.emit("ch1")
        pending = "ch2"
        ends.emit("ch1")
        pending = null
        ends.emit("ch2")
        job.cancel()

        assertEquals(listOf("ch1", "ch2"), seen)
    }
}
