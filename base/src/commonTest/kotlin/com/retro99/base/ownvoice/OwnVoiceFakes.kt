package com.retro99.base.ownvoice

import kotlinx.coroutines.CompletableDeferred
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.Source
import okio.fakefilesystem.FakeFileSystem
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.assertTrue

/** A recording the sample check accepts; another [seed] is another recording. */
internal fun speech(seed: Int = 0) = pcm16ToWav(ShortArray(16_000 * 5) { i -> (sin(i * 2 * PI * (200 + seed) / 16_000) * 8000).toInt().toShort() })

/**
 * Parrot Cloud as the server behaves (migration 20261114130000, proved by supabase/tests/own_voice_test.sql): it assigns
 * revisions, answers a stale write with a conflict, writes one change only once, refuses a state whose sample is not
 * stored, keeps samples by hash and never deletes the one the state names. Every call is one atomic step.
 */
internal class FakeCloud(var signedIn: String? = A) : OwnVoiceCloudStore {
    data class Row(var revision: Long = 0, var sha: String = "", var deleted: Boolean = false)

    val rows = mutableMapOf<String, Row>()
    val objects = mutableMapOf<String, ByteArray>() // "<account>/<sha>"
    private val applied = mutableSetOf<String>() // "<account>/<intent>"
    val log = mutableListOf<String>()
    /** Deletes of the current sample that the server refused: a phone should never have asked. */
    var refusedDeletes = 0
    var failSetState = false
    var failUpload = false
    var failCleanup = false
    /** The next state change is written, and its answer never reaches the phone. */
    var loseNextSetStateAnswer = false
    /** The next upload stops half-way: nothing is stored. */
    var breakNextUpload = false
    /** Runs once, before the named call reaches the server: read, download, upload, setState, list, delete. */
    val before = mutableMapOf<String, suspend () -> Unit>()
    /** An upload waits here: "a slow upload". */
    var uploadGate: CompletableDeferred<Unit>? = null
    var switchAccountAfterRead: String? = null

    private suspend fun step(name: String) {
        before.remove(name)?.invoke()
    }

    private fun current(account: String) = rows[account]?.let { OwnVoiceRemoteState(it.revision, it.sha, it.deleted) }

    override suspend fun accountId() = signedIn
    override fun knownAccountId() = signedIn

    private suspend fun requireSession(account: String) = check(signedIn == account) { "The session is not $account any more" }

    override suspend fun readState(account: String): OwnVoiceRemoteState? {
        step("read")
        log += "read"
        val row = current(account)
        switchAccountAfterRead?.let { signedIn = it; switchAccountAfterRead = null }
        return row
    }

    override suspend fun readSample(account: String, sha256: String): ByteArray? {
        step("download")
        log += "download"
        return objects["$account/$sha256"]
    }

    override suspend fun uploadSample(account: String, sha256: String, wav: ByteArray) {
        requireSession(account)
        step("upload")
        if (failUpload) error("offline")
        uploadGate?.await()
        if (breakNextUpload) {
            breakNextUpload = false
            error("the connection dropped during the upload")
        }
        check(sha256Hex(wav) == sha256) { "The object ${sha256.take(8)} does not hold the bytes of its name" }
        log += "upload"
        objects["$account/$sha256"] = wav
    }

    override suspend fun setState(account: String, expectedRevision: Long, sha256: String, deleted: Boolean, intent: String): OwnVoiceSetResult {
        requireSession(account)
        step("setState")
        if (failSetState) error("offline")
        log += "setState"
        val result = write(account, expectedRevision, sha256, deleted, intent)
        if (loseNextSetStateAnswer) {
            loseNextSetStateAnswer = false
            error("the answer was lost")
        }
        return result
    }

    private fun write(account: String, expectedRevision: Long, sha256: String, deleted: Boolean, intent: String): OwnVoiceSetResult {
        val now = current(account) ?: OwnVoiceRemoteState(0, "", false)
        if ("$account/$intent" in applied) return OwnVoiceSetResult.AlreadyApplied(now)
        if (now.revision != expectedRevision) return OwnVoiceSetResult.Conflict(now)
        if (!deleted && "$account/$sha256" !in objects) return OwnVoiceSetResult.MissingSample
        applied += "$account/$intent"
        val row = rows.getOrPut(account) { Row() }
        row.revision++; row.sha = sha256; row.deleted = deleted
        return OwnVoiceSetResult.Ok(OwnVoiceRemoteState(row.revision, row.sha, row.deleted))
    }

    override suspend fun listSamples(account: String): List<String> {
        requireSession(account)
        step("list")
        if (failCleanup) error("storage down")
        return objects.keys.filter { it.startsWith("$account/") }.map { it.substringAfter('/') }
    }

    override suspend fun deleteSamples(account: String, sha256s: List<String>) {
        requireSession(account)
        step("delete")
        log += "delete"
        val keep = rows[account]?.takeIf { !it.deleted }?.sha
        for (sha in sha256s) if (sha == keep) refusedDeletes++ else objects.remove("$account/$sha")
    }

    /** What must hold at every moment: a state that says "this sample" names a sample that is stored. */
    fun assertSound() = rows.forEach { (account, row) ->
        assertTrue(row.deleted || "$account/${row.sha}" in objects, "the state names a sample that is not stored (${objects.size} stored)")
    }

    companion object {
        const val A = "aaaaaaaa-0000-0000-0000-00000000000a"
        const val B = "bbbbbbbb-0000-0000-0000-00000000000b"
    }
}

/** A one-account phone: its own file system, the same cloud. */
internal class Phone(val cloud: FakeCloud, val fs: FileSystem = FakeFileSystem()) {
    var stores = OwnVoiceAccountStores(fs, "/o".toPath())
        private set
    var deletedDerived = 0
    fun store(account: String? = FakeCloud.A) = stores.forAccount(account)
    suspend fun sync() = syncOwnVoicePass(stores, cloud) { deletedDerived++ }

    /** The app was closed and opened again: only the files are left. */
    fun restart() {
        stores = OwnVoiceAccountStores(fs, "/o".toPath())
    }

    val sample: String? get() = store().info()?.sha256
}

/** Runs [onRead] before the [countdown]-th file read: the person did something at the worst moment of a pass. */
internal class ReadHookFileSystem(delegate: FileSystem) : ForwardingFileSystem(delegate) {
    var countdown = 0
    var onRead: (() -> Unit)? = null

    override fun source(file: Path): Source {
        val hook = onRead
        if (hook != null && --countdown == 0) {
            onRead = null
            hook()
        }
        return super.source(file)
    }
}

/** A file system that fails one operation, the way a process death between two steps looks to the files left behind. */
internal class FailingFileSystem(delegate: FileSystem) : ForwardingFileSystem(delegate) {
    /** Called before every write, move and delete with the operation and the file name; true: it fails (nothing happens). */
    var failWhen: (op: String, name: String) -> Boolean = { _, _ -> false }

    private fun check(op: String, path: Path) {
        if (failWhen(op, path.name)) throw okio.IOException("injected failure: $op ${path.name}")
    }

    override fun sink(file: Path, mustCreate: Boolean): okio.Sink {
        check("write", file)
        return super.sink(file, mustCreate)
    }
    override fun atomicMove(source: Path, target: Path) {
        check("move", target)
        super.atomicMove(source, target)
    }
    override fun delete(path: Path, mustExist: Boolean) {
        check("delete", path)
        super.delete(path, mustExist)
    }
}
