package com.retro99.settings.ui.sources

import com.retro99.catalogue.ui.settings.CatalogueLibraryAction
import com.retro99.server.api.*
import com.retro99.settings.ui.servers.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SourceRecoveryTest {
    @Test fun `servers route each problem to the existing recovery`() {
        assertNull(serverSourceStatusLine(ServerStatus.Connected(""), ServerType.Storyteller).fix)
        assertEquals(ServerSourceAction.SignIn, serverSourceStatusLine(ServerStatus.SignedOut, ServerType.Storyteller).fix?.action)
        assertEquals(ServerSourceAction.SignIn, serverSourceStatusLine(ServerStatus.SessionExpired, ServerType.Audiobookshelf).fix?.action)
        assertEquals(ServerSourceAction.SignIn, serverSourceStatusLine(ServerStatus.PasswordRejected, ServerType.Storyteller).fix?.action)
        assertEquals(ServerSourceAction.Retry, serverSourceStatusLine(ServerStatus.NotReachable, ServerType.Storyteller).fix?.action)
        assertEquals(ServerSourceAction.Retry, serverSourceStatusLine(ServerStatus.Offline, ServerType.Audiobookshelf).fix?.action)
        assertEquals(ServerSourceAction.Cloud, serverSourceStatusLine(ServerStatus.SignedOut, ServerType.ParrotCloud).fix?.action)
    }
    @Test fun `a recovered catalogue does not offer retry for an older error`() {
        val recovered = CatalogueAccessStatus(lastCheck = CatalogueLastCheck(
            lastSuccessAt = 20, lastError = CatalogueErrorKind.Timeout, lastErrorAt = 10,
        ))
        assertNull(catalogueSourceStatusLine(recovered).fix)
    }
    @Test fun `catalogues keep their access specific fixes`() {
        assertNull(catalogueSourceStatusLine(CatalogueAccessStatus()).fix)
        assertEquals(CatalogueLibraryAction.Account, catalogueSourceStatusLine(CatalogueAccessStatus(ServerAccessState.SignInNeeded)).fix?.action)
        assertEquals(CatalogueLibraryAction.Details, catalogueSourceStatusLine(CatalogueAccessStatus(ServerAccessState.SignInUnsupported)).fix?.action)
        assertEquals(CatalogueLibraryAction.TurnOn, catalogueSourceStatusLine(CatalogueAccessStatus(ServerAccessState.TurnedOff)).fix?.action)
        assertEquals(CatalogueLibraryAction.Retry, catalogueSourceStatusLine(CatalogueAccessStatus(lastCheck = CatalogueLastCheck(lastError = CatalogueErrorKind.Timeout, lastErrorAt = 10))).fix?.action)
    }
}
