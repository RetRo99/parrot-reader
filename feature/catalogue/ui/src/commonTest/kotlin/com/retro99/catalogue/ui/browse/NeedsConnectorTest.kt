package com.retro99.catalogue.ui.browse

import com.retro99.base.result.AppError
import com.retro99.server.api.CatalogueErrorKind
import kotlin.test.Test
import kotlin.test.assertEquals

// QA-BUG-0140: only a catalogue the browser blocked (online, answers, no CORS) says it needs the Connector.
class NeedsConnectorTest {
    private fun problem(kind: CatalogueErrorKind) = AppError.ApiError(0, kind.name).toLoadProblem()

    @Test
    fun aBlockedCatalogueSaysItNeedsTheConnector() {
        assertEquals(CatalogueLoadProblem.Failed(CataloguePageFailure.NeedsConnector), problem(CatalogueErrorKind.BlockedByBrowser))
    }

    @Test
    fun aServerThatDoesNotAnswerIsNotOfflineButNoSavedCopyIs() {
        // QA-BUG-0645: a stopped server on a phone that is online must not say "You're offline".
        assertEquals(CatalogueLoadProblem.Failed(CataloguePageFailure.ServerUnreachable), problem(CatalogueErrorKind.Unreachable))
        assertEquals(CatalogueLoadProblem.Offline, problem(CatalogueErrorKind.OfflineNoSavedCopy))
    }

    @Test
    fun aCatalogueWithoutSearchSaysSoInsteadOfTheGenericError() {
        assertEquals(CatalogueLoadProblem.Failed(CataloguePageFailure.SearchUnsupported), AppError.ApiError(400, "UnsupportedSearch").toLoadProblem())
        assertEquals(CatalogueLoadProblem.Failed(CataloguePageFailure.CatalogueError), AppError.ApiError(500, "SomethingElse").toLoadProblem())
    }
}
