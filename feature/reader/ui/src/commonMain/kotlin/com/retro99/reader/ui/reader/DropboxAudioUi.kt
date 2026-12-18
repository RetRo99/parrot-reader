package com.retro99.reader.ui.reader

import kotlinx.coroutines.sync.withLock
import com.retro99.reader.ui.tts.PreparedChapterId

/** What this device's Dropbox sign-in lets Parrot do. */
enum class DropboxAccess { NotConnected, NeedsWrite, CanWrite }

/** Where one chapter stands on its way to the user's Dropbox (the sender's row line). */
enum class DropboxSendLine { Sending, Sent, WaitsForWifi, Full }

/** What the chapter row knows about Dropbox: the send line, and the receiver's state for a chapter Dropbox holds. */
data class DropboxChapterInputs(
    val send: DropboxSendLine? = null,
    val receive: PreparedChapterDownloadState = PreparedChapterDownloadState.NotInCloud,
    val offeredBytes: Long = 0L,
)

/** Place A: the one offer, and what its button does. */
enum class DropboxShareAction { TurnOn, AllowWrite }

data class DropboxShareOfferUi(val action: DropboxShareAction)

/** What Dropbox held last time counts only while Dropbox is connected: no card, rows or downloads from a stale cache. */
internal fun <T : Any> dropboxOfferWhenConnected(access: DropboxAccess, cached: T?): T? =
    cached.takeIf { access != DropboxAccess.NotConnected }

/** The book page's kept offer: asked for only while Dropbox is connected. */
internal suspend fun <T : Any> dropboxCachedOfferIfConnected(access: suspend () -> DropboxAccessInfo, cached: suspend () -> T?): T? =
    if (access().access == DropboxAccess.NotConnected) null else cached()

/** Which books this app run already asked Dropbox about (QA-BUG-0233); one lock per book keeps two opens of it from both listing, and never makes another book wait. */
internal class BookPageAsks(private val maxBooks: Int = MAX_BOOKS_REMEMBERED) {
    private val guard = kotlinx.atomicfu.locks.SynchronizedObject()
    private val asked = mutableSetOf<String>()
    private val locks = mutableMapOf<String, kotlinx.coroutines.sync.Mutex>()
    /** Books whose lock was handed out by [pin] and not yet [unpin]ned: not forgotten, even in the gap before it is taken. */
    private val pins = mutableMapOf<String, Int>()
    /** The book's lock, now the most recently used. */
    internal fun lockOf(bookId: String) = kotlinx.atomicfu.locks.synchronized(guard) {
        val lock = locks.remove(bookId) ?: kotlinx.coroutines.sync.Mutex()
        locks[bookId] = lock
        prune(keep = bookId)
        lock
    }

    /** The book's lock, kept until [unpin] even while nobody holds it yet (QA-BUG-0361). */
    internal fun pin(bookId: String) = kotlinx.atomicfu.locks.synchronized(guard) {
        pins[bookId] = (pins[bookId] ?: 0) + 1
        val lock = locks.remove(bookId) ?: kotlinx.coroutines.sync.Mutex()
        locks[bookId] = lock
        prune(keep = bookId)
        lock
    }

    internal fun unpin(bookId: String) = kotlinx.atomicfu.locks.synchronized(guard) {
        val n = (pins[bookId] ?: 1) - 1
        if (n <= 0) pins.remove(bookId) else pins[bookId] = n
        prune(keep = null)
    }

    // Least-recently-used first, skipping held and pinned locks.
    private fun prune(keep: String?) {
        while (locks.size > maxBooks) locks.keys.firstOrNull { k -> !locks.getValue(k).isLocked && k != keep && k !in pins }?.let { k -> locks.remove(k) } ?: break
    }

    /** Called once a lock is released: locks beyond the limit that were held until now can go (QA-BUG-0340). */
    internal fun released() = kotlinx.atomicfu.locks.synchronized(guard) { prune(keep = null) }
    internal fun wasAsked(bookId: String) = kotlinx.atomicfu.locks.synchronized(guard) {
        (bookId in asked).also { if (it) { asked.remove(bookId); asked.add(bookId) } }
    }
    internal fun markAsked(bookId: String) = kotlinx.atomicfu.locks.synchronized(guard) { asked.remove(bookId); asked.add(bookId); while (asked.size > maxBooks) asked.remove(asked.first()) }
    internal fun booksRemembered() = kotlinx.atomicfu.locks.synchronized(guard) { maxOf(asked.size, locks.size) }
}

/** How many books [BookPageAsks] remembers; the oldest are forgotten and asked about again at their next open (QA-BUG-0340). */
internal const val MAX_BOOKS_REMEMBERED = 64

/** A listing that has not come back by then counts as not answered; the next open asks again. */
internal const val BOOK_PAGE_LISTING_TIMEOUT_MS = 15_000L

/**
 * The book page's offer (QA-BUG-0233): the kept one, else one listing of Dropbox for this book, on an unmetered
 * network only, and only while Dropbox is connected. A book is remembered only after a listing that [answered];
 * an unavailable, thrown or timed-out one is asked again at the next open. A second open of the same book that
 * arrives while the first is listing waits on that book's lock and then reads what the first kept; other books
 * never wait. A throwing [access] (expired or reconnect-needed token) counts as not connected.
 */
internal suspend fun <T : Any> dropboxOfferForBookPage(
    bookId: String,
    asks: BookPageAsks,
    access: suspend () -> DropboxAccessInfo,
    unmetered: () -> Boolean,
    cached: suspend () -> T?,
    listing: suspend () -> T?,
    answered: (T) -> Boolean,
): T? {
    val connected = try {
        access().access != DropboxAccess.NotConnected
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
    if (!connected) return null
    cached()?.let { return it }
    if (!unmetered()) return null
    val lock = asks.pin(bookId)
    return try { lock.withLock {
        cached()?.let { return@withLock it }
        if (asks.wasAsked(bookId)) return@withLock null
        val offer = try {
            kotlinx.coroutines.withTimeoutOrNull(BOOK_PAGE_LISTING_TIMEOUT_MS) { listing() }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (offer != null && answered(offer)) asks.markAsked(bookId)
        offer
    } } finally { asks.unpin(bookId) }
}

/** A chapter row's Dropbox inputs; the send line is shown only while Dropbox is connected. */
internal fun dropboxChapterInputsFor(access: DropboxAccess, send: DropboxSendLine?, receive: PreparedChapterDownloadState, offeredBytes: Long) =
    DropboxChapterInputs(send = dropboxOfferWhenConnected(access, send), receive = receive, offeredBytes = offeredBytes)

/** Place A counts only chapters prepared on this device, not ones received from Dropbox or Parrot Cloud. */
internal fun hasChapterPreparedHere(complete: List<PreparedChapterId>, bookId: String, isReceived: (PreparedChapterId) -> Boolean): Boolean =
    complete.any { it.bookId == bookId && !isReceived(it) }

internal fun dropboxShareOffer(
    available: Boolean,
    access: DropboxAccess,
    sharingOn: Boolean,
    dismissed: Boolean,
    hasPreparedChapter: Boolean,
): DropboxShareOfferUi? {
    if (!available) return null
    // Sharing is on but this token cannot save: the one thing to do is allow it.
    if (access == DropboxAccess.NeedsWrite && sharingOn) return DropboxShareOfferUi(DropboxShareAction.AllowWrite)
    if (sharingOn || dismissed || !hasPreparedChapter) return null
    return DropboxShareOfferUi(if (access == DropboxAccess.NeedsWrite) DropboxShareAction.AllowWrite else DropboxShareAction.TurnOn)
}

/**
 * Place A's Turn on: sharing goes on at once when the token can save (null back); otherwise what the device still
 * needs comes back (sign-in, or the extra permission) so the screen can open Dropbox, and sharing stays off.
 */
internal fun dropboxTurnOn(info: DropboxAccessInfo, setSharing: (Boolean) -> Unit): DropboxAccessInfo? {
    // QA-BUG-0231: with sign-in still to do, sharing goes on only when that sign-in finishes (DropboxConnectViewModel).
    if (info.access != DropboxAccess.CanWrite) return info
    setSharing(true)
    return null
}

/** One voice Dropbox holds for the book, for the card. */
data class DropboxVoiceFacts(
    val voiceLabel: String?,
    val chapters: Int,
    val totalBytes: Long,
    /** What is not on this device yet. */
    val remainingBytes: Long,
    val installed: Int,
)

data class DropboxBookAudioInputs(
    /** The voice this device reads in; null when Dropbox holds none for it. */
    val chosen: DropboxVoiceFacts?,
    val others: List<DropboxVoiceFacts> = emptyList(),
    /** Chapters of this copy for which Dropbox holds audio of another text. */
    val mismatched: Int = 0,
    val fromCache: Boolean = false,
    val online: Boolean = true,
    val freeBytes: Long = Long.MAX_VALUE,
    /** (this chapter, of all) while a download runs. */
    val fetching: Pair<Int, Int>? = null,
)

data class DropboxBookCardUi(
    val body: DropboxVoiceFacts?,
    val progress: Pair<Int, Int>?,
    val allDone: Boolean,
    val otherVoices: List<DropboxVoiceFacts>,
    /** (matching, all) when some chapters differ. */
    val partial: Pair<Int, Int>?,
    /** (needed, free) bytes. */
    val noSpace: Pair<Long, Long>?,
    val offline: Boolean,
    val notChecked: Boolean,
    val canDownload: Boolean,
)

internal fun dropboxBookCard(inputs: DropboxBookAudioInputs?): DropboxBookCardUi? {
    if (inputs == null) return null
    val chosen = inputs.chosen
    if (chosen == null && inputs.others.isEmpty()) return null
    val allDone = chosen != null && chosen.chapters > 0 && chosen.installed >= chosen.chapters
    // Everything Dropbox holds is already here (this device sent it): nothing to get, so no "from your other device" card.
    if (allDone && inputs.others.isEmpty() && inputs.fetching == null) return null
    val needed = chosen?.remainingBytes ?: 0L
    val short = chosen != null && !allDone && inputs.fetching == null && inputs.freeBytes < needed
    return DropboxBookCardUi(
        body = chosen,
        progress = inputs.fetching,
        allDone = allDone,
        otherVoices = inputs.others,
        partial = if (chosen != null && inputs.mismatched > 0) chosen.chapters to chosen.chapters + inputs.mismatched else null,
        noSpace = if (short) needed to inputs.freeBytes else null,
        offline = !inputs.online,
        notChecked = inputs.fromCache,
        canDownload = chosen != null && !allDone && inputs.fetching == null && inputs.online && !short,
    )
}

/** Who Dropbox is for this device: what it may do, and the server to sign in again for. */
data class DropboxAccessInfo(val access: DropboxAccess = DropboxAccess.NotConnected, val serverId: String? = null, val accountId: String? = null)

/** What the read-aloud sheet shows about Dropbox: the offer (A) and the card (B). Empty where nothing applies. */
data class DropboxSheetUi(
    val offer: DropboxShareOfferUi? = null,
    val card: DropboxBookCardUi? = null,
    val serverId: String? = null,
)
