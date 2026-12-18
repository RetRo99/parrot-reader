package com.retro99.books.data

import com.retro99.base.book.BookFingerprintId
import com.retro99.books.data.source.bookIdNamespace
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudProfileLink
import kotlin.test.Test
import kotlin.test.assertEquals

/** Whose library a new book id belongs to: the Parrot Cloud account the profile is linked to, whatever the live sign-in state, else the profile. */
class BookIdNamespaceTest {

    private val account = CloudAccount(id = "11111111-2222-4333-8444-555555555555", email = "a@example.com")
    private val link = CloudProfileLink(localProfileId = "profile-1", cloudUserId = account.id, syncEnabled = true)
    private val accountNamespace = BookFingerprintId.accountNamespace(account.id)
    private val profileNamespace = BookFingerprintId.profileNamespace("profile-1")

    @Test
    fun `a linked profile is the account's library whatever the sign-in state is`() {
        // The state is not an input: restoring at cold start, offline and asked for the password again all name the same library
        assertEquals(accountNamespace, bookIdNamespace("profile-1", link))
    }

    @Test
    fun `a profile without a link is its own library`() {
        assertEquals(profileNamespace, bookIdNamespace("profile-1", null))
    }

    @Test
    fun `the link names the library even when another account is signed in`() {
        val other = "99999999-2222-4333-8444-555555555555"
        assertEquals(BookFingerprintId.accountNamespace(other), bookIdNamespace("profile-1", link.copy(cloudUserId = other)))
    }
}
