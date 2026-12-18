package com.retro99.books.ui.detail

import com.retro99.books.domain.model.BookKind
import com.retro99.server.api.KosyncAccount
import com.retro99.server.api.KosyncProblem
import com.retro99.server.api.KosyncPulled
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun account(autoSync: Boolean = true, trouble: KosyncProblem? = null, lastExchangeAt: Long? = null) =
    KosyncAccount("kosync-1", "https://sync.example.com", "rok", autoSync, lastExchangeAt, trouble)

class BookDetailKosyncRowTest {

    @Test
    fun `the row shows for an epub or a pdf with an account`() {
        assertTrue(kosyncRowShown(account(), hasEbook = true, kind = BookKind.EPUB))
        assertTrue(kosyncRowShown(account(), hasEbook = true, kind = BookKind.PDF))
    }

    @Test
    fun `the row stays away from comics audiobooks and when there is no account`() {
        assertFalse(kosyncRowShown(account(), hasEbook = true, kind = BookKind.COMIC))
        assertFalse(kosyncRowShown(account(), hasEbook = false, kind = BookKind.EPUB))
        assertFalse(kosyncRowShown(null, hasEbook = true, kind = BookKind.EPUB))
    }

    @Test
    fun `the row shows even when auto sync is off so the person sees why nothing moves`() {
        assertTrue(kosyncRowShown(account(autoSync = false), hasEbook = true, kind = BookKind.EPUB))
    }

    @Test
    fun `the status line says why or when`() {
        assertEquals(KosyncBookStatus.AutoSyncOff, kosyncBookStatus(account(autoSync = false), pulled = null))
        assertEquals(KosyncBookStatus.Trouble(KosyncProblem.Unreachable), kosyncBookStatus(account(trouble = KosyncProblem.Unreachable), pulled = null))
        assertEquals(KosyncBookStatus.LastSynced(5_000L), kosyncBookStatus(account(lastExchangeAt = 5_000L), pulled = null))
        assertEquals(KosyncBookStatus.NothingSentYet, kosyncBookStatus(account(), pulled = null))
    }

    @Test
    fun `what a pull found wins over the older lines`() {
        assertEquals(KosyncBookStatus.Checked, kosyncBookStatus(account(lastExchangeAt = 5_000L), pulled = KosyncPulled.Checked))
        assertEquals(KosyncBookStatus.NoFile, kosyncBookStatus(account(), pulled = KosyncPulled.NoFile))
        assertEquals(KosyncBookStatus.Trouble(KosyncProblem.NotKosync), kosyncBookStatus(account(), pulled = KosyncPulled.Trouble(KosyncProblem.NotKosync)))
        assertEquals(KosyncBookStatus.AutoSyncOff, kosyncBookStatus(account(autoSync = false), pulled = KosyncPulled.Off))
    }

    @Test
    fun `pull now is offered only while auto sync is on`() {
        assertTrue(kosyncPullOffered(account()))
        assertFalse(kosyncPullOffered(account(autoSync = false)))
        assertFalse(kosyncPullOffered(null))
    }

    @Test
    fun `no account is no status`() {
        assertNull(kosyncBookStatus(null, pulled = null))
    }

    @Test
    fun `a book that was converted from MOBI or AZW3 gets no row`() {
        assertFalse(kosyncRowShown(account(), hasEbook = true, kind = BookKind.EPUB, syncsBook = false))
        assertTrue(kosyncRowShown(account(), hasEbook = true, kind = BookKind.EPUB, syncsBook = true))
    }

    @Test
    fun `a pull the open gave up waiting for is still checking and says so`() {
        assertEquals(KosyncBookStatus.StillChecking, kosyncBookStatus(account(), pulled = KosyncPulled.StillChecking))
    }

    @Test
    fun `a pull for a book KOReader cannot hold says so`() {
        assertEquals(KosyncBookStatus.NotSynced, kosyncBookStatus(account(), pulled = KosyncPulled.NotSynced))
    }
}
