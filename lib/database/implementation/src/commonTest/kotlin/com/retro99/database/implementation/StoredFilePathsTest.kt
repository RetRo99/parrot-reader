package com.retro99.database.implementation

import kotlin.test.Test
import kotlin.test.assertEquals

class StoredFilePathsTest {

    private val oldHome = "/var/mobile/Containers/Data/Application/A786EC01-1111-2222-3333-444455556666"
    private val newHome = "/var/mobile/Containers/Data/Application/167AE644-AAAA-BBBB-CCCC-DDDDEEEEFFFF"
    private val simHome = "/Users/x/Library/Developer/CoreSimulator/Devices/0877AD0B-A5CC-4C6B-AE77-F4280D08F064" +
        "/data/Containers/Data/Application/167AE644-AAAA-BBBB-CCCC-DDDDEEEEFFFF"

    @Test
    fun withoutMovableHomePathsAreUnchanged() {
        val path = "/data/user/0/com.retro99.parrot/files/library/b_ebook.epub"
        assertEquals(path, path.toStoredPath(home = null))
        assertEquals(path, path.toResolvedPath(home = null))
        assertEquals("library/x.epub", "library/x.epub".toResolvedPath(home = null))
    }

    @Test
    fun pathInsideHomeIsStoredRelative() {
        assertEquals("Documents/library/b_ebook.epub", "$newHome/Documents/library/b_ebook.epub".toStoredPath(newHome))
        assertEquals("Library/Application Support/ebooks/b_audiobook", "$simHome/Library/Application Support/ebooks/b_audiobook".toStoredPath("$simHome/"))
    }

    @Test
    fun relativePathResolvesAgainstCurrentHome() {
        assertEquals("$newHome/Documents/library/b_ebook.epub", "Documents/library/b_ebook.epub".toResolvedPath(newHome))
    }

    @Test
    fun absolutePathIntoOldContainerIsRebased() {
        val old = "$oldHome/Documents/library/b_ebook.epub"
        assertEquals("$newHome/Documents/library/b_ebook.epub", old.toResolvedPath(newHome))
        assertEquals("Documents/library/b_ebook.epub", old.toStoredPath(newHome))
        assertEquals("Documents/library/b_ebook.epub", "/private$old".toStoredPath(newHome))
    }

    @Test
    fun absolutePathOutsideAnyContainerIsKept() {
        assertEquals("/tmp/x.epub", "/tmp/x.epub".toResolvedPath(newHome))
        assertEquals("/tmp/x.epub", "/tmp/x.epub".toStoredPath(newHome))
    }

    @Test
    fun storingIsIdempotent() {
        val stored = "Documents/library/b_ebook.epub"
        assertEquals(stored, stored.toStoredPath(newHome))
    }

    @Test
    fun downloadStoredUnderCachesResolvesToApplicationSupport() {
        val moved = "$newHome/Library/Application Support/ebooks/b_audiobook"
        assertEquals(moved, "Library/Caches/ebooks/b_audiobook".toResolvedPath(newHome))
        assertEquals(moved, "$oldHome/Library/Caches/ebooks/b_audiobook".toResolvedPath(newHome))
        assertEquals("Library/Application Support/ebooks/b_audiobook", "Library/Caches/ebooks/b_audiobook".toStoredPath(newHome))
        assertEquals("$newHome/Library/Caches/other", "Library/Caches/other".toResolvedPath(newHome))
        assertEquals("Library/Caches/ebooks/b", "Library/Caches/ebooks/b".toResolvedPath(home = null))
    }
}
