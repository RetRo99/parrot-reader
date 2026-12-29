package com.retro99.reader.ui.tts

import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ownvoice.OwnVoiceAvailability
import com.retro99.base.ownvoice.OwnVoiceCloudStore
import com.retro99.base.ownvoice.OwnVoiceSampleStore
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OwnVoiceAvailabilityIoTest {
    private class CountingCloud : OwnVoiceCloudStore {
        var accountReads = 0
        override suspend fun accountId(): String? { accountReads++; return null }
        override fun knownAccountId(): String? { accountReads++; return null }
        override suspend fun readState(account: String): Nothing = error("unused")
        override suspend fun readSample(account: String, sha256: String): Nothing = error("unused")
        override suspend fun uploadSample(account: String, sha256: String, wav: ByteArray): Nothing = error("unused")
        override suspend fun setState(account: String, expectedRevision: Long, sha256: String, deleted: Boolean, intent: String): Nothing = error("unused")
        override suspend fun listSamples(account: String): Nothing = error("unused")
        override suspend fun deleteSamples(account: String, sha256s: List<String>): Nothing = error("unused")
    }

    private class CountingEnvironment(cloud: OwnVoiceCloudStore) : OwnVoiceEnvironment(RuntimeEnvironment.getApplication(), cloud) {
        var modelReads = 0
        var sampleReads = 0
        override fun modelInstalled(): Boolean { modelReads++; return false }
        override val samples: OwnVoiceSampleStore get() { sampleReads++; return super.samples }
    }

    @Test
    fun `flag off voice discovery and router readiness perform zero reads`() = runTest {
        val cloud = CountingCloud()
        val environment = CountingEnvironment(cloud)
        assertEquals(OwnVoiceAvailability.Hidden, environment.availability)
        val own = OwnVoiceSynthesizer(RecordingAnalytics(), environment)
        val unavailable = UnavailableNeuralSynthesizer
        val router = TtsSynthesizerRouter(unavailable, unavailable, unavailable, ownVoiceSynthesizer = own)

        assertEquals(emptyList(), own.availableVoices())
        assertEquals(emptyList(), router.availableVoices())
        assertEquals(false, router.awaitReady())
        assertEquals(listOf(0, 0, 0), listOf(environment.modelReads, environment.sampleReads, cloud.accountReads),
            "disabled own voice must not read the model or sample or cloud account")
    }
}
