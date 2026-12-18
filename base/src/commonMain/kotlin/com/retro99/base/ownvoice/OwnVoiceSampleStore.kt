package com.retro99.base.ownvoice

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.sync.Mutex
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

data class OwnVoiceSampleInfo(val sha256: String)

/**
 * What this phone knows of the voice. [dirty] means a change made here (a new recording, or a delete) is not in the cloud
 * yet. A delete keeps a tombstone (deleted, no hash) so sync can tell "deleted" from "never had one". [intent] names the
 * last change made to this state: every recording and every delete made here gets a new one, so a sync pass can tell that
 * the person changed something while it was talking to the server, and the server can tell a change it already has from
 * a new one. [base] is the server revision this phone last agreed with (0: never); it decides nothing, clocks neither.
 */
data class OwnVoiceLocalState(val base: Long, val sha256: String, val deleted: Boolean, val dirty: Boolean, val intent: String = "")

/** The sample read once: [sha256] is computed from [wav], the very bytes that go up, and [intent] is the change that made it. */
class OwnVoiceSnapshot(val sha256: String, val wav: ByteArray, val intent: String)

/**
 * The recorded sample of ONE account on this phone: `sample.wav` and `sample.json` in [directory]. Every read and write
 * holds [lock], so a change by the person and a write by a sync pass never cross.
 */
class OwnVoiceSampleStore(
    private val fs: FileSystem,
    private val directory: Path,
    private val lock: SynchronizedObject = SynchronizedObject(),
) {
    private val wavFile get() = directory / "sample.wav"
    private val jsonFile get() = directory / "sample.json"
    private val pendingWav get() = directory / "sample.wav.new"
    private val pendingJson get() = directory / "sample.json.new"

    fun state(): OwnVoiceLocalState? = synchronized(lock) { readState() }

    fun info(): OwnVoiceSampleInfo? = synchronized(lock) {
        readState()?.takeIf { !it.deleted && fs.exists(wavFile) }?.let { OwnVoiceSampleInfo(it.sha256) }
    }

    /** The sample's bytes, or null when there is none or they no longer match the saved hash. */
    fun loadWav(): ByteArray? = snapshot()?.wav

    /** The sample and the change that made it, read together; null when there is none or the bytes are not the saved hash's. */
    fun snapshot(): OwnVoiceSnapshot? = synchronized(lock) {
        val state = readState()?.takeIf { !it.deleted } ?: return@synchronized null
        val bytes = runCatching { fs.read(wavFile) { readByteArray() } }.getOrNull() ?: return@synchronized null
        val sha256 = sha256Hex(bytes)
        if (sha256 == state.sha256) OwnVoiceSnapshot(sha256, bytes, state.intent) else null
    }

    /** A new recording made here: kept, and waiting for the cloud. */
    fun save(wav: ByteArray): OwnVoiceSampleInfo = synchronized(lock) {
        val info = OwnVoiceSampleInfo(sha256Hex(wav))
        commit(wav, OwnVoiceLocalState(readState()?.base ?: 0L, info.sha256, deleted = false, dirty = true, intent = newIntent()))
        info
    }

    /** The user's delete: the sample goes and a tombstone waits for the cloud. Nothing happens on a phone that never had a voice. */
    fun delete(): Unit = synchronized(lock) {
        val old = readState()
        if (old == null && !fs.exists(wavFile)) return@synchronized
        if (old != null && old.deleted && !old.dirty) return@synchronized
        // The tombstone first: a process that dies after it still has the delete, one that dies before it still has the sample.
        writeState(OwnVoiceLocalState(old?.base ?: 0L, "", deleted = true, dirty = true, intent = newIntent()))
        fs.delete(wavFile, mustExist = false)
    }

    /**
     * The cloud's sample, already checked by the caller: taken as the current voice at the server's [revision], but only
     * while the phone's state is still [expected], the one the pass decided on. False: the person changed it meanwhile.
     */
    fun applyRemote(wav: ByteArray, revision: Long, expected: OwnVoiceLocalState?): Boolean = synchronized(lock) {
        if (readState()?.intent != expected?.intent) return@synchronized false
        commit(wav, OwnVoiceLocalState(revision, sha256Hex(wav), deleted = false, dirty = false, intent = newIntent()))
        true
    }

    /** The cloud's delete: the sample goes and nothing is waiting, on the same condition as [applyRemote]. */
    fun applyRemoteDelete(revision: Long, expected: OwnVoiceLocalState?): Boolean = synchronized(lock) {
        if (readState()?.intent != expected?.intent) return@synchronized false
        writeState(OwnVoiceLocalState(revision, "", deleted = true, dirty = false, intent = newIntent()))
        fs.delete(wavFile, mustExist = false)
        true
    }

    /**
     * The change [intent] is in the cloud at the server's [revision]: nothing is waiting any more. False, and nothing
     * written, when the person has changed the voice since: that newer change is still waiting.
     */
    fun markSynced(revision: Long, intent: String): Boolean = synchronized(lock) {
        val old = readState()?.takeIf { it.intent == intent } ?: return@synchronized false
        writeState(old.copy(base = revision, dirty = false))
        true
    }

    /**
     * A new sample and its state, as one change. Both are written in full next to their final names first; then the wav is
     * renamed and the json last. A process that dies before the json rename leaves the old state, or the new one once
     * [finishInterruptedCommit] has run: never a state that names a sample that is not there.
     */
    private fun commit(wav: ByteArray, state: OwnVoiceLocalState) {
        fs.createDirectories(directory)
        fs.write(pendingWav) { write(wav) }
        fs.write(pendingJson) { writeUtf8(stateJson(state)) }
        fs.atomicMove(pendingWav, wavFile)
        fs.atomicMove(pendingJson, jsonFile)
    }

    /** Called before every read. A commit that died after its wav was in place is completed; one that died earlier is dropped. */
    private fun finishInterruptedCommit() {
        if (!fs.exists(pendingJson)) {
            fs.delete(pendingWav, mustExist = false)
            return
        }
        val pending = parseState(runCatching { fs.read(pendingJson) { readUtf8() } }.getOrNull())
        val wavInPlace = pending != null && !pending.deleted && runCatching { sha256Hex(fs.read(wavFile) { readByteArray() }) == pending.sha256 }.getOrDefault(false)
        if (wavInPlace) fs.atomicMove(pendingJson, jsonFile) else fs.delete(pendingJson, mustExist = false)
        fs.delete(pendingWav, mustExist = false)
    }

    private fun readState(): OwnVoiceLocalState? {
        finishInterruptedCommit()
        if (!fs.exists(jsonFile)) return null
        return parseState(runCatching { fs.read(jsonFile) { readUtf8() } }.getOrNull())
    }

    private fun parseState(text: String?): OwnVoiceLocalState? {
        if (text == null || !text.endsWith("}")) return null
        val base = Regex("\"base\":(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val deleted = Regex("\"deleted\":(true|false)").find(text)?.groupValues?.get(1)?.toBooleanStrictOrNull() ?: return null
        val dirty = Regex("\"dirty\":(true|false)").find(text)?.groupValues?.get(1)?.toBooleanStrictOrNull() ?: return null
        val sha = Regex("\"sha256\":\"([0-9a-f]*)\"").find(text)?.groupValues?.get(1) ?: return null
        // A file written before round 4 has no intent: one is made from the file itself, the same on every read.
        val intent = Regex("\"intent\":\"([0-9a-f-]{36})\"").find(text)?.groupValues?.get(1) ?: uuidFromHex(sha256Hex(text.encodeToByteArray()))
        return OwnVoiceLocalState(base, sha, deleted, dirty, intent)
    }

    private fun stateJson(state: OwnVoiceLocalState) =
        """{"base":${state.base},"deleted":${state.deleted},"dirty":${state.dirty},"sha256":"${state.sha256}","intent":"${state.intent}"}"""

    private fun writeState(state: OwnVoiceLocalState) {
        fs.createDirectories(directory)
        writeAtomically(jsonFile) { writeUtf8(stateJson(state)) }
    }

    private fun writeAtomically(target: Path, write: okio.BufferedSink.() -> Unit) {
        val temp = target.parent!! / (target.name + ".tmp")
        fs.write(temp) { write() }
        fs.atomicMove(temp, target)
    }
}

fun sha256Hex(bytes: ByteArray): String = bytes.toByteString().sha256().hex()

@OptIn(ExperimentalUuidApi::class)
private fun newIntent(): String = Uuid.random().toString()

private fun uuidFromHex(hex: String): String =
    "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"

/** One [OwnVoiceSampleStore] per Parrot Cloud account (and one for "signed out"), so one account's voice is never another's. */
class OwnVoiceAccountStores(private val fs: FileSystem, private val root: Path) {
    private class Locks {
        val state = SynchronizedObject()
        val pass = Mutex()
    }

    private val guard = SynchronizedObject()
    private val locks = mutableMapOf<String, Locks>()

    private fun folder(account: String?) = account?.takeIf { SAFE_ID.matches(it) }?.lowercase() ?: LOCAL

    private fun locksFor(folder: String): Locks = synchronized(guard) { locks.getOrPut(folder) { Locks() } }

    fun forAccount(account: String?): OwnVoiceSampleStore =
        folder(account).let { folder -> OwnVoiceSampleStore(fs, root / "voice" / folder, locksFor(folder).state) }

    /** Held for a whole sync pass: one pass at a time per account, on this phone. */
    internal fun passLock(account: String): Mutex = locksFor(folder(account)).pass

    private companion object {
        const val LOCAL = "local"
        val SAFE_ID = Regex("[A-Za-z0-9-]{8,64}")
    }
}
