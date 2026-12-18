package com.retro99.reader.ui.ask

import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-2305: the question box shows only when asking can work; until then Set up is the one next step. */
class AskInputShownTest {
    @Test fun `no service hides the question box`() =
        assertEquals(false, askInputShown(AskUiState(configured = false, noticeAccepted = false, input = "What does daughters mean here?")))

    @Test fun `a service whose notice is not accepted hides it too`() =
        assertEquals(false, askInputShown(AskUiState(configured = true, noticeAccepted = false)))

    @Test fun `a service with its notice accepted shows it`() =
        assertEquals(true, askInputShown(AskUiState(configured = true, noticeAccepted = true)))
}
