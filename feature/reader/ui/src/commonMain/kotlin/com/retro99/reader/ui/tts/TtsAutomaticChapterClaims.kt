package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.PreparedChapterClaim
import com.retro99.books.domain.PreparedChapterClaimResult
import com.retro99.books.domain.PreparedChapterClaims
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The automatic runner's side of chapter claims (prepare-smart §4): it claims a chapter
 * before this phone generates it, skips a chapter another phone holds, and gives a claim
 * back when the work on it ends. A chapter asked for by hand never comes here.
 *
 * Only claims this process took are given back. shortcut: after an app kill the old
 * claims are not remembered and simply expire (30 min) unless the next slice renews them.
 */
internal class TtsAutomaticChapterClaims(
    private val port: PreparedChapterClaims,
    private val deviceId: () -> String,
    /** "phone" or "tablet", sent with the claim; null when the device cannot say. */
    private val deviceKind: () -> String?,
    /** Whether this phone could back the chapter up afterwards; only then does it claim. */
    private val canBackUp: suspend (TtsPreparationJob) -> Boolean,
    /** The path the chapter's backup uploads to, which is the claim's key. */
    private val relativePath: (TtsPreparationJob) -> String,
    /** Where a held entry's expiry waits, so a lapsed claim leaves [held] with no slice running. */
    private val expiryScope: CoroutineScope,
) {
    /** (library book id, relative path) of every claim this phone holds. */
    private val log = Logger.withTag("PrepareClaims")
    // Guards [ours] and [expiries], which ConcurrentHashMap did on the JVM.
    private val lock = SynchronizedObject()
    private val ours = mutableSetOf<Pair<String, String>>()
    private val mutableHeld = MutableStateFlow<Map<String, String?>>(emptyMap())
    private val expiries = mutableMapOf<String, Job>()

    /** Automatic job ids another device holds, with the holder's "phone"/"tablet" or null. */
    val held: StateFlow<Map<String, String?>> = mutableHeld.asStateFlow()

    /** One slice's view of the claims; [waiting] is the automatic jobs still queued. */
    fun slice(waiting: List<TtsPreparationJob>): Slice {
        val ids = waiting.map { job -> job.jobId }.toSet()
        mutableHeld.value.keys.filterNot { id -> id in ids }.forEach(::unhold)
        return Slice()
    }

    /** Gives back this phone's claim on the job, if it holds one. */
    suspend fun release(job: TtsPreparationJob) {
        unhold(job.jobId)
        if (!claimable(job)) return
        releaseAfterBackup(job.identity.bookId, relativePath(job))
    }

    /** Gives back this phone's claim on a chapter whose backup has ended. */
    suspend fun releaseAfterBackup(libraryBookId: String, relativePath: String) {
        // A release that cannot reach the server is dropped; expiry ends the claim.
        if (synchronized(lock) { ours.remove(libraryBookId to relativePath) }) {
            port.release(libraryBookId, relativePath, deviceId())
            log.i { "released $relativePath" }
        }
    }

    private fun unhold(jobId: String) {
        synchronized(lock) { expiries.remove(jobId) }?.cancel()
        mutableHeld.update { held -> held - jobId }
    }

    /** Shows the job as held until the holder's claim runs out, unless a slice sees it first. */
    private fun hold(jobId: String, kind: String?, secondsLeft: Int) {
        mutableHeld.update { held -> held + (jobId to kind) }
        val expiry = expiryScope.launch(start = CoroutineStart.LAZY) {
            delay(secondsLeft * 1_000L)
            mutableHeld.update { held -> held - jobId }
        }
        synchronized(lock) { expiries.put(jobId, expiry) }?.cancel()
        expiry.invokeOnCompletion {
            synchronized(lock) { if (expiries[jobId] === expiry) expiries.remove(jobId) }
        }
        expiry.start()
    }

    /** Only a library book has a Parrot Cloud identity; catalogue books are never claimed. */
    private fun claimable(job: TtsPreparationJob) =
        job.identity.serverId == LOCAL_SERVER_ID && job.identity.bookId.isNotEmpty()

    inner class Slice {
        /** Set once a call fails or is slow: no more claim calls in this slice. */
        private var offline = false
        private var cannotBackUpLogged = false

        private fun goOffline() {
            if (!offline) log.i { "offline, working without claims" }
            offline = true
        }
        private val others = mutableMapOf<String, List<PreparedChapterClaim>>()

        /** True when this phone may generate the job now; false when another device holds it. */
        suspend fun mayGenerate(job: TtsPreparationJob): Boolean {
            if (offline || !claimable(job)) return generate(job)
            val book = job.identity.bookId
            val path = relativePath(job)
            if (backsUp(job)) {
                when (val claim = port.claim(book, path, deviceId(), deviceKind())) {
                    is PreparedChapterClaimResult.Granted -> {
                        val added = synchronized(lock) { ours.add(book to path) }
                        log.i { if (added) "granted $path" else "renewed $path" }
                        return generate(job)
                    }
                    is PreparedChapterClaimResult.Held -> return held(job, claim.deviceKind, claim.secondsLeft)
                    PreparedChapterClaimResult.Unreachable -> {
                        goOffline()
                        return generate(job)
                    }
                    // The server's backstop: it cannot be backed up after all, so
                    // the chapter is treated like one from a phone that cannot back up.
                    PreparedChapterClaimResult.NotAllowed -> Unit
                }
            }
            if (!cannotBackUpLogged) {
                cannotBackUpLogged = true
                log.i { "not claimed: cannot back up" }
            }
            val holder = othersFor(book)?.firstOrNull { claim -> claim.relativePath == path }
                ?: return generate(job)
            return held(job, holder.deviceKind, holder.secondsLeft)
        }

        private suspend fun backsUp(job: TtsPreparationJob): Boolean = try {
            canBackUp(job)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }

        /** Read once per book per slice; null when Parrot Cloud cannot be reached. */
        private suspend fun othersFor(book: String): List<PreparedChapterClaim>? {
            others[book]?.let { return it }
            val list = port.heldByOthers(book, deviceId())
            if (list == null) goOffline() else others[book] = list
            return list
        }

        private fun generate(job: TtsPreparationJob): Boolean {
            unhold(job.jobId)
            return true
        }

        private fun held(job: TtsPreparationJob, kind: String?, secondsLeft: Int): Boolean {
            log.i { "held ${relativePath(job)} by ${kind ?: "unknown"}" }
            hold(job.jobId, kind, secondsLeft)
            return false
        }
    }
}
