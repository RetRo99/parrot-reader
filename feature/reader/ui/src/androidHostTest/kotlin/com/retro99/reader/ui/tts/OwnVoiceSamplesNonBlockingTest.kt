package com.retro99.reader.ui.tts

import com.retro99.base.ownvoice.OwnVoiceCloudStore
import kotlinx.coroutines.awaitCancellation
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertFalse

/** QA-BUG-3510: reading `samples` (UI-driven, synchronous) must never wait for the cloud client's start-up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OwnVoiceSamplesNonBlockingTest {
    /** A cloud whose client start-up never ends: accountId() suspends forever. */
    private class StartUpNeverEnds : OwnVoiceCloudStore {
        override suspend fun accountId(): String? = awaitCancellation()
        override fun knownAccountId(): String? = null
        override suspend fun readState(account: String): Nothing = error("unused")
        override suspend fun readSample(account: String, sha256: String): Nothing = error("unused")
        override suspend fun uploadSample(account: String, sha256: String, wav: ByteArray): Nothing = error("unused")
        override suspend fun setState(account: String, expectedRevision: Long, sha256: String, deleted: Boolean, intent: String): Nothing = error("unused")
        override suspend fun listSamples(account: String): Nothing = error("unused")
        override suspend fun deleteSamples(account: String, sha256s: List<String>): Nothing = error("unused")
    }

    @Test
    fun `reading samples while cloud start-up is suspended forever returns without waiting`() {
        val environment = OwnVoiceEnvironment(RuntimeEnvironment.getApplication(), StartUpNeverEnds())
        val reader = Thread { environment.samples }.apply { isDaemon = true; start() }
        reader.join(3_000)
        assertFalse(reader.isAlive, "samples blocked on the cloud client's start-up")
    }
}
