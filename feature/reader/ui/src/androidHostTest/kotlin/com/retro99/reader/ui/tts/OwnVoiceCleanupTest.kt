package com.retro99.reader.ui.tts

import com.retro99.base.ownvoice.OwnVoiceAccountStores
import com.retro99.base.ownvoice.OwnVoiceCloudStore
import com.retro99.base.ownvoice.OwnVoiceRemoteState
import com.retro99.base.ownvoice.OwnVoiceSetResult
import com.retro99.base.ownvoice.OwnVoiceSyncOutcome
import com.retro99.base.ownvoice.pcm16ToWav
import com.retro99.base.ownvoice.syncOwnVoicePass
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class OwnVoiceCleanupTest {
    private val steps = mutableListOf<String>()
    private val cleanup = OwnVoiceCleanup(
        forgetVoice = { steps += "forget" },
        releaseEngine = { steps += "release" },
        removeFromQueue = { steps += "queue" },
        deleteDerived = { steps += "derived" },
    )
    private val everything = listOf("forget", "release", "queue", "sample", "derived")

    @Test
    fun `the person's delete forgets the voice stops the engine and the queue removes the sample and what was made from it`() = runTest {
        cleanup.run(deleteSample = { steps += "sample" })
        assertEquals(everything, steps)
    }

    /** A cloud whose voice another phone deleted at revision 9. */
    private class DeletedElsewhere : OwnVoiceCloudStore {
        override suspend fun accountId() = "aaaaaaaa-0000-0000-0000-00000000000a"
        override fun knownAccountId() = "aaaaaaaa-0000-0000-0000-00000000000a"
        override suspend fun readState(account: String) = OwnVoiceRemoteState(9, "", deleted = true)
        override suspend fun readSample(account: String, sha256: String): ByteArray? = null
        override suspend fun uploadSample(account: String, sha256: String, wav: ByteArray) = Unit
        override suspend fun setState(account: String, expectedRevision: Long, sha256: String, deleted: Boolean, intent: String): OwnVoiceSetResult =
            error("a phone with nothing waiting never writes")
        override suspend fun listSamples(account: String) = emptyList<String>()
        override suspend fun deleteSamples(account: String, sha256s: List<String>) = Unit
    }

    @Test
    fun `a delete that arrives from another phone runs the same cleanup`() = runTest {
        val stores = OwnVoiceAccountStores(FileSystem.SYSTEM, Files.createTempDirectory("ownvoice-cleanup").toFile().also { it.deleteOnExit() }.toOkioPath())
        val cloud = DeletedElsewhere()
        val wav = pcm16ToWav(ShortArray(16_000 * 5) { i -> (sin(i * 2 * PI * 200 / 16_000) * 8000).toInt().toShort() })
        stores.forAccount(cloud.accountId()).applyRemote(wav, revision = 3, expected = null)
        val outcome = syncOwnVoicePass(stores, cloud) { cleanup.run() }
        assertEquals(OwnVoiceSyncOutcome.Synced, outcome)
        assertEquals(everything - "sample", steps)
        assertEquals(null, stores.forAccount(cloud.accountId()).info())
    }
}
