package com.retro99.catalogue.ui.add

import com.retro99.server.api.OpdsAccountDetails
import com.retro99.server.api.ServerType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Adding a WebDAV server: the password's route (https anywhere, plain http only on the local network) and the account being kept. */
class WebdavAddFlowTest {
    private class Store : CatalogueAddStore {
        val added = mutableListOf<Triple<String, String, OpdsAccountDetails?>>()
        override suspend fun existingAddresses(): Set<String> = emptySet()
        override suspend fun addValidated(name: String, address: String, account: OpdsAccountDetails?): String {
            added += Triple(name, address, account)
            return "webdav-1"
        }
    }

    private fun flow(address: String, store: Store, seen: MutableList<Pair<String, OpdsAccountDetails?>> = mutableListOf(), answer: CatalogueValidation = CatalogueValidation.Accepted()) =
        CatalogueAddFlow(
            validator = { a, account -> seen += a to account; answer },
            store = store,
            allowHttp = true,
            initialAddress = address,
            needsAccount = true,
            username = "rok",
            kind = ServerType.Webdav,
        ).also { it.updatePassword("app-password") }

    @Test
    fun a_server_on_the_home_network_over_http_asks_before_the_password_is_sent_or_anything_is_saved() = runTest {
        val store = Store()
        val seen = mutableListOf<Pair<String, OpdsAccountDetails?>>()
        val flow = flow("http://192.168.1.20:8080/dav/", store, seen)

        flow.submit()

        assertEquals(CatalogueAddDialog.PasswordHttpLocal, flow.state.value.dialog)
        assertTrue(seen.isEmpty(), "no request at all before the person agrees: $seen")
        assertTrue(store.added.isEmpty(), "nothing is saved before the person agrees")
    }

    @Test
    fun after_the_person_agrees_the_password_goes_to_the_local_server_and_the_server_is_added_with_its_account() = runTest {
        val store = Store()
        val seen = mutableListOf<Pair<String, OpdsAccountDetails?>>()
        val flow = flow("http://192.168.1.20:8080/dav/", store, seen)
        flow.submit()

        flow.confirmPasswordHttpLocal()

        assertEquals(OpdsAccountDetails("rok", "app-password"), seen.single().second, "the password is sent to the local server")
        assertEquals(OpdsAccountDetails("rok", "app-password"), store.added.single().third)
        assertEquals("webdav-1", flow.state.value.addedSourceId)
        assertNull(flow.state.value.dialog)
    }

    @Test
    fun going_back_from_the_question_sends_and_saves_nothing_and_a_changed_address_is_asked_about_again() = runTest {
        val store = Store()
        val seen = mutableListOf<Pair<String, OpdsAccountDetails?>>()
        val flow = flow("http://192.168.1.20:8080/dav/", store, seen)
        flow.submit()
        flow.dismissDialog()
        flow.confirmPasswordHttpLocal()
        assertTrue(seen.isEmpty() && store.added.isEmpty(), "a confirm with no question open does nothing")

        flow.updateAddress("http://192.168.1.21:8080/dav/")
        flow.submit()
        assertEquals(CatalogueAddDialog.PasswordHttpLocal, flow.state.value.dialog, "a changed address is asked about again")
        assertTrue(seen.isEmpty() && store.added.isEmpty())
        flow.confirmPasswordHttpLocal()
        assertEquals("http://192.168.1.21:8080/dav/", seen.single().first, "the password goes only to the address that was asked about")
    }

    @Test
    fun a_public_http_address_never_gets_the_password() = runTest {
        val store = Store()
        val seen = mutableListOf<Pair<String, OpdsAccountDetails?>>()
        val flow = flow("http://cloud.example.com/dav/", store, seen)

        flow.submit()

        assertNull(seen.single().second, "no password over plain http to a public host")
        assertEquals(CatalogueAddDialog.PasswordHttp, flow.state.value.dialog)
        assertTrue(store.added.isEmpty())
    }

    @Test
    fun a_secure_address_gets_the_password_anywhere() = runTest {
        val store = Store()
        val seen = mutableListOf<Pair<String, OpdsAccountDetails?>>()
        flow("https://cloud.example.com/remote.php/dav/files/rok/", store, seen).submit()

        assertEquals(OpdsAccountDetails("rok", "app-password"), seen.single().second)
        assertEquals(OpdsAccountDetails("rok", "app-password"), store.added.single().third)
    }

    @Test
    fun an_opds_catalogue_on_the_home_network_still_gets_no_password_over_http() = runTest {
        val store = Store()
        val seen = mutableListOf<Pair<String, OpdsAccountDetails?>>()
        val opds = CatalogueAddFlow({ a, account -> seen += a to account; CatalogueValidation.Accepted() }, store, true, initialAddress = "http://192.168.1.20:8080/opds", needsAccount = true, username = "rok")
        opds.updatePassword("pw")

        opds.submit()

        assertNull(seen.single().second)
    }

    @Test
    fun a_wrong_password_is_told_plainly_and_nothing_is_saved() = runTest {
        val store = Store()
        val flow = flow("https://cloud.example.com/dav/", store, answer = CatalogueValidation.InvalidCredentials)

        flow.submit()

        assertEquals(CatalogueAddError.WrongCredentials, flow.state.value.error)
        assertEquals("", flow.state.value.password)
        assertTrue(store.added.isEmpty())
    }

    @Test
    fun the_server_is_named_by_its_host_when_it_gives_no_name() = runTest {
        val store = Store()
        flow("https://cloud.example.com/dav/", store).submit()
        assertEquals("cloud.example.com", store.added.single().first)
    }

    @Test
    fun a_public_host_that_hides_a_local_address_after_a_fragment_or_query_never_gets_the_password() = runTest {
        // Ktor reads the host of these as evil.com; the local address is only text in the fragment or the query.
        for (address in listOf("http://evil.com#@192.168.1.5", "http://evil.com?@192.168.1.5/dav/", "http://evil.com/dav/#@192.168.1.5")) {
            val store = Store()
            val seen = mutableListOf<Pair<String, OpdsAccountDetails?>>()
            flow(address, store, seen).submit()

            assertNull(seen.single().second, "no password over plain http to $address")
            assertTrue(store.added.isEmpty(), address)
        }
    }

    @Test
    fun a_local_host_with_user_info_still_counts_as_local() = runTest {
        val store = Store()
        val seen = mutableListOf<Pair<String, OpdsAccountDetails?>>()
        val flow = flow("http://rok:pw@192.168.1.5:8080/dav/", store, seen)
        flow.submit()
        assertEquals(CatalogueAddDialog.PasswordHttpLocal, flow.state.value.dialog)
        flow.confirmPasswordHttpLocal()

        assertEquals(OpdsAccountDetails("rok", "app-password"), seen.single().second)
    }
}
