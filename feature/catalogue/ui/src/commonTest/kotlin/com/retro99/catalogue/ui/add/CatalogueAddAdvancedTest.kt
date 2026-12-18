package com.retro99.catalogue.ui.add

import com.retro99.server.api.OpdsAccountDetails
import com.retro99.server.api.PendingServerAccess
import com.retro99.server.api.ServerHeader
import com.retro99.server.api.ServerType
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.coroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A catalogue behind an auth proxy can be added: the check and the save carry what was typed in Advanced. */
class CatalogueAddAdvancedTest {
    private val secret = ServerHeader("CF-Access-Client-Secret", "s3cret")
    private val checks = mutableListOf<PendingServerAccess?>()
    private val saves = mutableListOf<PendingServerAccess?>()

    private val validator = CatalogueAddressValidator { _, _ ->
        checks += coroutineContext[PendingServerAccess]
        CatalogueValidation.Accepted("Books")
    }
    private val store = object : CatalogueAddStore {
        override suspend fun existingAddresses(): Set<String> = emptySet()
        override suspend fun addValidated(name: String, address: String, account: OpdsAccountDetails?): String {
            saves += coroutineContext[PendingServerAccess]
            return "source-1"
        }
    }

    @Test
    fun theCheckAndTheSaveCarryTheHeadersAndLocalAddress() = runTest {
        val flow = CatalogueAddFlow(validator, store, allowHttp = true, initialAddress = "https://books.example/opds")
        flow.updateAccess(listOf(secret), "http://192.168.1.10:8083/opds")

        flow.submit()

        for (seen in checks + saves) {
            val config = assertNotNull(seen).config
            assertEquals(listOf(secret), config.headers)
            assertEquals("http://192.168.1.10:8083/opds", config.localAddress)
            assertEquals("https://books.example/opds", config.baseUrl)
            assertEquals(ServerType.Opds, config.type)
        }
        assertEquals(1, checks.size)
        assertEquals(1, saves.size)
    }

    @Test
    fun nothingTypedInAdvancedSendsNothingExtra() = runTest {
        CatalogueAddFlow(validator, store, allowHttp = true, initialAddress = "https://books.example/opds").submit()

        assertNull(checks.single())
        assertNull(saves.single())
    }

    @Test
    fun headersTypedForOneHostAreDroppedWhenTheAddressMovesToAnotherHost() = runTest {
        val flow = CatalogueAddFlow(validator, store, allowHttp = true, initialAddress = "https://books.example/opds")
        flow.updateAccess(listOf(secret), null)

        flow.updateAddress("https://books.example/other-feed")
        assertEquals(listOf(secret), flow.state.value.headers)

        flow.updateAddress("https://elsewhere.example/opds")
        assertEquals(emptyList(), flow.state.value.headers)
    }
}
