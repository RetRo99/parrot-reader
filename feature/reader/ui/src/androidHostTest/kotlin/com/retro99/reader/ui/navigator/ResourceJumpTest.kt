package com.retro99.reader.ui.navigator

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A jump from Saved into an earlier chapter landed on that chapter's last page (QA F3,
 * 2026-10-14 on the Samsung; 4 of 6 backward jumps on the Fold 3, 2026-10-15). Readium 3.4.0's
 * pager treats a change of resource like a swipe and sometimes shows the last page of the earlier
 * resource instead of the locator; a go() within the resource always landed.
 */
class ResourceJumpTest {

    @Test
    fun `cross resource jump stays active until its final page arrives`() = runTest {
        val resource = MutableStateFlow("old")
        val page = MutableStateFlow("old page")
        val jump = async {
            goAcrossResources("new", "old", resource, settle = { page.first { it == "target page" } }) {
                if (resource.value == "old") {
                    resource.value = "new"
                    page.value = "intermediate page"
                }
            }
        }
        runCurrent()
        assertEquals(false, jump.isCompleted)
        page.value = "target page"
        runCurrent()
        assertEquals(true, jump.isCompleted)
    }

    /** Readium as seen on the phones: [go] into another resource lands on its last page. */
    private class RacingReadium(resource: String, var page: Int) {
        val resource = MutableStateFlow(resource)
        var goes = 0

        fun go(targetResource: String, targetPage: Int) {
            goes++
            page = if (resource.value != targetResource) LAST_PAGE else targetPage
            resource.value = targetResource
        }
    }

    @Test
    fun `a jump into an earlier chapter lands on its page, not the chapter's last page`() = runTest {
        val readium = RacingReadium("chapter13.xhtml", page = 13)

        goAcrossResources("chapter10.xhtml", readium.resource.value, readium.resource) {
            readium.go("chapter10.xhtml", targetPage = 10)
        }

        assertEquals(10, readium.page)
    }

    @Test
    fun `a jump within the chapter goes once`() = runTest {
        val readium = RacingReadium("chapter10.xhtml", page = 15)

        goAcrossResources("chapter10.xhtml", readium.resource.value, readium.resource) {
            readium.go("chapter10.xhtml", targetPage = 10)
        }

        assertEquals(10, readium.page)
        assertEquals(1, readium.goes)
    }

    @Test
    fun `when the chapter never arrives the jump stays as Readium made it`() = runTest {
        val stuck = MutableStateFlow("chapter13.xhtml")
        var goes = 0

        goAcrossResources("chapter10.xhtml", stuck.value, stuck) { goes++ }

        assertEquals(1, goes)
    }

    private companion object {
        const val LAST_PAGE = 28
    }
}
