package com.retro99.reader.ui.tts

import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import org.koin.core.annotation.Single
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Invalidates delayed live saves when a chapter is replaced, deleted or manually prepared. */
@Single
class TtsPreparedChapterWriteCoordinator {
    internal data class Token(val all: Long, val chapter: Long, val book: Long = 0L)

    // Writes hold the object's lock; generations have their own, so a token taken on the
    // main thread never waits behind Delete all or a manifest scan (review 5.3).
    private val writeLock = SynchronizedObject()
    private val generations = SynchronizedObject()
    private var allGeneration = 0L
    private val chapterGenerations = mutableMapOf<PreparedChapterId, Long>()
    // RA-42 round 3: bumped when a book's audio is deleted, so a writer that began before then writes nothing.
    private val bookGenerations = mutableMapOf<String, Long>()
    private val mutableChanges = MutableStateFlow(0L)
    internal val changes: StateFlow<Long> = mutableChanges

    /** The book the one preparation is running now, or null; set by `TtsChapterPreparationJob`. */
    internal var runningBook: () -> String? = { null }

    /** RA-54 round 3: the identity of the run going now (`TtsChapterPreparationCore.runningRun`); the book where none is wired. */
    internal var runningRun: () -> Any? = { runningBook() }

    /**
     * RA-42: the run that was preparing a book when the book's audio was deleted. While that
     * same run goes on nothing more is written for the book, so it cannot put back what was
     * deleted. Round 4: the run's own writes are fenced by its `sinceBook`; this stays for the
     * live saves offered after the delete while that run still goes (a token taken then is current).
     * RA-54 round 3: it holds the run, not the book, so a later run of the book (another identity)
     * is never fenced, and nothing has to be cleared outside the write lock.
     */
    private class Fence(val bookId: String, val run: Any)
    private val fence = atomic<Fence?>(null)

    /**
     * Whether a write of [id] may land, checked under the write lock by every writer: one that
     * began before its book's audio was deleted ([sinceBook], a token's book) writes nothing,
     * and nor does the run that was preparing the book then.
     */
    private fun wanted(id: PreparedChapterId, sinceBook: Long?): Boolean =
        (sinceBook == null || sinceBook == generationOf(id.bookId)) && !fenced(id)

    private fun fenced(id: PreparedChapterId): Boolean =
        fence.value?.let { held -> held.bookId == id.bookId && runningRun() == held.run } == true

    /** Taken when a writer for [bookId] begins; pass it to [replace] as `sinceBook`. */
    internal fun bookGeneration(bookId: String): Long {
        // Only for a book-only runningRun (tests): a run identity never matches again, so needs no clear.
        fence.value?.let { held ->
            if (runningRun() != held.run) synchronized(writeLock) {
                if (fence.value === held && runningRun() != held.run) fence.value = null
            }
        }
        return generationOf(bookId)
    }

    private fun generationOf(bookId: String): Long = synchronized(generations) { bookGenerations[bookId] ?: 0L }

    internal fun token(id: PreparedChapterId) = synchronized(generations) {
        Token(allGeneration, chapterGenerations.getOrPut(id) { 0L }, bookGenerations[id.bookId] ?: 0L)
    }

    internal fun isCurrent(id: PreparedChapterId, token: Token) = synchronized(generations) {
        token.all == allGeneration && token.chapter == (chapterGenerations[id] ?: 0L) &&
            token.book == (bookGenerations[id.bookId] ?: 0L)
    }

    internal fun runIfCurrent(id: PreparedChapterId, token: Token, write: () -> Unit): Boolean = synchronized(writeLock) {
        if (!isCurrent(id, token) || !wanted(id, token.book)) return false
        write()
        mutableChanges.value++
        return true
    }

    /** Returns false when the write was skipped (see [wanted]). */
    internal fun replace(id: PreparedChapterId, sinceBook: Long? = null, write: () -> Unit): Boolean = synchronized(writeLock) {
        if (!wanted(id, sinceBook)) return false
        synchronized(generations) { chapterGenerations[id] = (chapterGenerations[id] ?: 0L) + 1 }
        write()
        mutableChanges.value++
        return true
    }

    internal fun replaceAll(write: () -> Unit): Unit = synchronized(writeLock) {
        synchronized(generations) { allGeneration++ }
        write()
        mutableChanges.value++
    }

    internal fun replaceBook(bookId: String, write: () -> Unit): Unit = synchronized(writeLock) {
        val run = runningRun()
        if (run != null && runningBook() == bookId && runningRun() == run) fence.value = Fence(bookId, run)
        synchronized(generations) {
            bookGenerations[bookId] = (bookGenerations[bookId] ?: 0L) + 1
            chapterGenerations.keys.filter { id -> id.bookId == bookId }.forEach { id ->
                chapterGenerations[id] = (chapterGenerations[id] ?: 0L) + 1
            }
        }
        write()
        mutableChanges.value++
    }
}
