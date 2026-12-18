package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScrollPageStepTest {
    // top, viewport, content, line
    @Test
    fun forwardMovesOneScreenLessALine() = assertEquals(1700.0, ScrollPageStep.target("1000,750,20000,50", forward = true))

    @Test
    fun backwardMovesOneScreenLessALine() = assertEquals(300.0, ScrollPageStep.target("1000,750,20000,50", forward = false))

    @Test
    fun theLastPartOfTheFileStopsAtItsEnd() = assertEquals(19250.0, ScrollPageStep.target("19000,750,20000,50", forward = true))

    @Test
    fun theFirstPartOfTheFileStopsAtItsStart() = assertEquals(0.0, ScrollPageStep.target("200,750,20000,50", forward = false))

    @Test
    fun atTheEndTheFileChanges() = assertNull(ScrollPageStep.target("19250,750,20000,50", forward = true))

    @Test
    fun atTheStartTheFileChanges() = assertNull(ScrollPageStep.target("0,750,20000,50", forward = false))

    @Test
    fun aFileShorterThanTheScreenChanges() = assertNull(ScrollPageStep.target("0,750,600,50", forward = true))

    @Test
    fun aHugeLineStillMovesHalfAScreen() = assertEquals(1375.0, ScrollPageStep.target("1000,750,20000,700", forward = true))

    @Test
    fun androidQuotesTheResult() = assertEquals(1700.0, ScrollPageStep.target("\"1000,750,20000,50\"", forward = true))

    @Test
    fun noPageOrABadAnswerTurnsAsBefore() {
        assertNull(ScrollPageStep.target(null, forward = true))
        assertNull(ScrollPageStep.target("null", forward = true))
        assertNull(ScrollPageStep.target("1,2,3", forward = true))
    }
}
