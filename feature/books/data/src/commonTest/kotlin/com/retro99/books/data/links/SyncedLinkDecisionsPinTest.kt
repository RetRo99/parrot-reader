package com.retro99.books.data.links

import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.database.api.links.SYNCED_LINK_DECISIONS
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0602: a merge queues exactly the decisions Parrot Cloud accepts; a new syncing type must reach it. */
class SyncedLinkDecisionsPinTest {
    @Test
    fun `the decisions a merge queues are the ones that sync`() {
        assertEquals(LinkDecisionType.entries.filter { it.syncs }.map { it.value }.toSet(), SYNCED_LINK_DECISIONS)
    }
}
