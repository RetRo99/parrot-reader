package com.retro99.base.ownvoice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock

/** Parrot Cloud's state of the voice, as the server assigned it. Revision 0 is "no row". */
data class OwnVoiceRemoteState(val revision: Long, val sha256: String, val deleted: Boolean)

/** What the server did with a state change. Only [Ok] wrote anything. */
sealed interface OwnVoiceSetResult {
    data class Ok(val state: OwnVoiceRemoteState) : OwnVoiceSetResult

    /** Another phone changed the state first; [current] is what the server holds now. */
    data class Conflict(val current: OwnVoiceRemoteState) : OwnVoiceSetResult

    /** This very change was written before (its answer was lost on the way); it is not written a second time. */
    data class AlreadyApplied(val current: OwnVoiceRemoteState) : OwnVoiceSetResult

    /** The sample the state would name is not stored (another phone tidied it away after the upload). */
    data object MissingSample : OwnVoiceSetResult
}

/** Parrot Cloud's side of the sync. Every call names the [account] the pass resolved at its start. */
interface OwnVoiceCloudStore {
    /** The signed-in Parrot Cloud account right now; null when nobody is (nothing to sync, and not a failure). */
    suspend fun accountId(): String?
    /** The account whose session is stored for the active profile, read without waiting for the client's start-up (UI code reads it). */
    fun knownAccountId(): String?
    suspend fun readState(account: String): OwnVoiceRemoteState?
    suspend fun readSample(account: String, sha256: String): ByteArray?
    /** Stores the sample under its own hash. Never replaces another sample: the name is the hash. */
    suspend fun uploadSample(account: String, sha256: String, wav: ByteArray)
    /**
     * The compare-and-set: changes the state only when the server's revision is [expectedRevision], the sample it names is
     * stored, and the change [intent] has not been written before.
     */
    suspend fun setState(account: String, expectedRevision: Long, sha256: String, deleted: Boolean, intent: String): OwnVoiceSetResult
    /** The hashes of every stored sample. */
    suspend fun listSamples(account: String): List<String>
    /** Removes these samples. The server keeps the one the state names, whatever is asked. */
    suspend fun deleteSamples(account: String, sha256s: List<String>)
}

enum class OwnVoiceSyncOutcome { Synced, SignedOut, RejectedDownload, Busy }

sealed interface OwnVoiceSyncAction {
    data object Nothing : OwnVoiceSyncAction
    data class PushSample(val expectedRevision: Long) : OwnVoiceSyncAction
    data class PushDelete(val expectedRevision: Long) : OwnVoiceSyncAction
    data object Download : OwnVoiceSyncAction
    data object DeleteLocal : OwnVoiceSyncAction
    data class MarkSynced(val revision: Long) : OwnVoiceSyncAction
}

/**
 * What to do, from this phone's state and the server's. Two rules, and clocks play no part in either:
 * a change made here that the cloud does not have yet (dirty: a recording or a delete) is newer than anything this phone
 * has seen, so it is written over whatever the cloud holds, at the cloud's current revision, whatever this phone's base;
 * a phone with nothing waiting takes what the cloud holds and never writes.
 * So the change that reaches the server last stands, on every phone.
 */
fun decideOwnVoiceSync(local: OwnVoiceLocalState?, remote: OwnVoiceRemoteState?): OwnVoiceSyncAction {
    val revision = remote?.revision ?: 0L
    val cloudSample = remote?.takeIf { !it.deleted }?.sha256
    if (local == null) return if (cloudSample == null) OwnVoiceSyncAction.Nothing else OwnVoiceSyncAction.Download
    val phoneSample = local.sha256.takeIf { !local.deleted }
    val same = remote != null && cloudSample == phoneSample // the same sample, or deleted on both sides
    return when {
        local.dirty && same -> OwnVoiceSyncAction.MarkSynced(revision)
        local.dirty -> if (local.deleted) OwnVoiceSyncAction.PushDelete(revision) else OwnVoiceSyncAction.PushSample(revision)
        remote == null -> OwnVoiceSyncAction.Nothing
        same -> if (revision == local.base) OwnVoiceSyncAction.Nothing else OwnVoiceSyncAction.MarkSynced(revision)
        cloudSample == null -> OwnVoiceSyncAction.DeleteLocal
        else -> OwnVoiceSyncAction.Download
    }
}

private const val MAX_ROUNDS = 6

/**
 * One sync pass. The account is resolved ONCE, here, and every store and cloud call of the pass uses it, so a sign-out or a
 * switch to another account part-way cannot send this voice to the other account or let that account's state touch it.
 * Passes for one account run one at a time. [onLocalDeleted] runs when a delete from the cloud removed the phone's sample,
 * so everything made from it goes too.
 */
suspend fun syncOwnVoicePass(
    stores: OwnVoiceAccountStores,
    cloud: OwnVoiceCloudStore,
    onLocalDeleted: suspend () -> Unit,
): OwnVoiceSyncOutcome {
    val account = cloud.accountId() ?: return OwnVoiceSyncOutcome.SignedOut
    return stores.passLock(account).withLock {
        // The account can change while this pass waits for the one before it: then it has nothing to do.
        if (cloud.accountId() != account) OwnVoiceSyncOutcome.SignedOut
        else syncOwnVoice(account, stores.forAccount(account), cloud, onLocalDeleted)
    }
}

/**
 * The pass itself; the caller holds the account's pass lock. The person may record or delete while it runs: every write
 * the pass makes to the phone's state is refused when the state is no longer the one the pass read, and it goes round again.
 */
suspend fun syncOwnVoice(
    account: String,
    store: OwnVoiceSampleStore,
    cloud: OwnVoiceCloudStore,
    onLocalDeleted: suspend () -> Unit,
): OwnVoiceSyncOutcome {
    var remote = cloud.readState(account)

    /** Every pass that ends in sync ends by tidying up, so what an earlier pass of any phone failed to remove goes now. */
    suspend fun synced(): OwnVoiceSyncOutcome {
        removeStaleSamples(account, cloud, remote)
        return OwnVoiceSyncOutcome.Synced
    }

    repeat(MAX_ROUNDS) {
        val local = store.state()

        /** The server's answer to writing the change [intent]. True when nothing is waiting any more. */
        suspend fun written(result: OwnVoiceSetResult, intent: String): Boolean = when (result) {
            is OwnVoiceSetResult.Ok -> {
                remote = result.state
                // False when the person changed the voice during the push: that newer change goes up in the next round.
                store.markSynced(result.state.revision, intent)
            }
            is OwnVoiceSetResult.AlreadyApplied -> {
                // The change was in the cloud before and other phones may have changed the voice since: it is not waiting
                // any more, and the next round takes what the cloud holds now.
                remote = result.current.takeIf { it.revision > 0 }
                store.markSynced(local?.base ?: 0L, intent)
                false
            }
            is OwnVoiceSetResult.Conflict -> {
                remote = result.current.takeIf { it.revision > 0 }
                false
            }
            OwnVoiceSetResult.MissingSample -> false // the next round uploads it again
        }

        when (val action = decideOwnVoiceSync(local, remote)) {
            OwnVoiceSyncAction.Nothing -> return synced()
            is OwnVoiceSyncAction.MarkSynced -> if (store.markSynced(action.revision, checkNotNull(local).intent)) return synced()
            is OwnVoiceSyncAction.PushSample -> {
                // One reading: the hash is computed from the bytes that go up, and the intent is the one that made them.
                val snapshot = store.snapshot()
                if (snapshot == null) {
                    // A sample that cannot be read cannot be pushed; a state that changed meanwhile is decided again.
                    if (store.state() == local) return synced()
                } else {
                    // The object first, then the state that points at it: a state never names a sample that is not there.
                    cloud.uploadSample(account, snapshot.sha256, snapshot.wav)
                    val result = cloud.setState(account, action.expectedRevision, snapshot.sha256, deleted = false, snapshot.intent)
                    if (written(result, snapshot.intent)) return synced()
                }
            }
            is OwnVoiceSyncAction.PushDelete -> {
                val intent = checkNotNull(local).intent
                if (written(cloud.setState(account, action.expectedRevision, "", deleted = true, intent), intent)) return synced()
            }
            OwnVoiceSyncAction.Download -> {
                val state = checkNotNull(remote)
                val bytes = cloud.readSample(account, state.sha256)
                if (bytes == null) {
                    // Another phone replaced the sample and tidied it away since the state was read: decide again. A state
                    // that still names it is a state without its sample: nothing to take.
                    remote = cloud.readState(account)
                    if (remote == state) return OwnVoiceSyncOutcome.RejectedDownload
                } else {
                    if (!isUsableOwnVoiceDownload(bytes, state.sha256)) return OwnVoiceSyncOutcome.RejectedDownload
                    if (store.applyRemote(bytes, state.revision, expected = local)) return synced()
                }
            }
            OwnVoiceSyncAction.DeleteLocal -> if (store.applyRemoteDelete(checkNotNull(remote).revision, expected = local)) {
                onLocalDeleted()
                return synced()
            }
        }
    }
    return OwnVoiceSyncOutcome.Busy
}

/** A downloaded sample is kept only when it is the bytes the state names and a recording the engine can use. */
fun isUsableOwnVoiceDownload(bytes: ByteArray, expectedSha256: String): Boolean {
    if (sha256Hex(bytes) != expectedSha256) return false
    val wav = wavToPcm16(bytes) ?: return false
    if (wav.pcm.isEmpty()) return false
    return checkOwnVoiceSample(wav.pcm, wav.sampleRate) == OwnVoiceSampleCheck.Ok
}

/**
 * Removes every stored sample the state does not name: what a phone replaced or deleted, and what a push that never
 * finished left behind, so a deleted voice leaves nothing in the cloud. [known] is the state this pass ended with; when
 * something else is stored, the state is read again AFTER the list, so a sample another phone made current in the
 * meantime is never asked to go; and the server refuses to remove the current one whatever is asked, and refuses a state
 * whose sample is gone, so a phone that is still pushing uploads it again.
 * Housekeeping: its failure never fails a sync that already succeeded, and the next pass of any phone does it again.
 */
private suspend fun removeStaleSamples(account: String, cloud: OwnVoiceCloudStore, known: OwnVoiceRemoteState?) {
    try {
        val stored = cloud.listSamples(account)
        val named = known?.takeIf { !it.deleted }?.sha256
        if (stored.all { it == named }) return
        val current = cloud.readState(account)?.takeIf { !it.deleted }?.sha256
        val stale = stored.filter { it != current }
        if (stale.isNotEmpty()) cloud.deleteSamples(account, stale)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
    }
}

/** A change made on this phone is waiting for the cloud, and a Parrot Cloud account is signed in: only then is a background retry worth scheduling. */
fun shouldScheduleOwnVoiceSync(enabled: Boolean, signedIn: Boolean, local: OwnVoiceLocalState?): Boolean =
    enabled && signedIn && local?.dirty == true

/** Whether the background work is done with this pass. False (a busy server, a failed call: [outcome] null): it runs again later, with backoff. */
fun ownVoiceSyncFinished(outcome: OwnVoiceSyncOutcome?): Boolean =
    outcome == OwnVoiceSyncOutcome.Synced || outcome == OwnVoiceSyncOutcome.SignedOut || outcome == OwnVoiceSyncOutcome.RejectedDownload
