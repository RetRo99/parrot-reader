package com.retro99.reader.ui.tts

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.test.core.app.ApplicationProvider
import com.retro99.analytics.testing.RecordingAnalytics
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toOkioPath
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Resetter
import org.robolectric.shadows.ShadowTextToSpeech
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class AndroidSystemVoiceInventoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val service = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
    private val engine = "test.voice.engine"

    @Implements(TextToSpeech::class)
    class VoiceLookupShadow : ShadowTextToSpeech() {
        @Implementation
        override fun getVoices(): Set<Voice> {
            onLookup()
            return setOf(offlineVoice)
        }

        @Implementation
        override fun synthesizeToFile(text: CharSequence, params: Bundle, file: File, utteranceId: String): Int {
            file.writeBytes(byteArrayOf(1))
            utteranceProgressListener.onDone(utteranceId)
            return TextToSpeech.SUCCESS
        }

        companion object {
            val offlineVoice = Voice("offline-en", Locale.US, 400, 200, false, emptySet())
            var onLookup: () -> Unit = {}

            @JvmStatic @Resetter
            fun resetLookups() {
                onLookup = {}
            }
        }
    }

    @Test
    @Config(shadows = [VoiceLookupShadow::class])
    fun `sentence voice lookup leaves the UI thread and still selects the offline voice`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val synth = AndroidSystemTtsSynthesizer(context, RecordingAnalytics())
        val file = File.createTempFile("parrot-system-voice", ".wav", context.cacheDir)
        val caller = Thread.currentThread()
        val lookup = CompletableDeferred<Thread>()
        VoiceLookupShadow.onLookup = { lookup.complete(Thread.currentThread()) }
        try {
            val ready = async(start = CoroutineStart.UNDISPATCHED) { synth.awaitReady() }
            val tts = ShadowTextToSpeech.getLastTextToSpeechInstance()
            shadowOf(tts).onInitListener.onInit(TextToSpeech.SUCCESS)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(ready.await())

            val result = synth.synthesize("Hello.", "offline-en", 1f, 1f, file.toOkioPath(), "en")
            assertNotSame(caller, lookup.await())
            assertEquals(VoiceLookupShadow.offlineVoice, shadowOf(tts).currentVoice)
            assertEquals(TtsSynthesisStatus.SUCCESS, result.status)
        } finally {
            synth.release()
            file.delete()
            Dispatchers.resetMain()
        }
    }

    @Test
    @Config(shadows = [VoiceLookupShadow::class])
    fun `stopping during a lookup does not enqueue its audio`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val synth = AndroidSystemTtsSynthesizer(context, RecordingAnalytics())
        val file = File.createTempFile("parrot-system-voice", ".wav", context.cacheDir)
        val entered = CompletableDeferred<Unit>()
        val finishLookup = CountDownLatch(1)
        VoiceLookupShadow.onLookup = {
            entered.complete(Unit)
            finishLookup.await(1, TimeUnit.SECONDS)
        }
        try {
            val ready = async(start = CoroutineStart.UNDISPATCHED) { synth.awaitReady() }
            val tts = ShadowTextToSpeech.getLastTextToSpeechInstance()
            shadowOf(tts).onInitListener.onInit(TextToSpeech.SUCCESS)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(ready.await())

            val synthesis = async(start = CoroutineStart.UNDISPATCHED) {
                synth.synthesize("Hello.", "offline-en", 1f, 1f, file.toOkioPath(), "en")
            }
            entered.await()
            synth.stop()
            finishLookup.countDown()
            assertEquals(TtsSynthesisStatus.CANCELLED, synthesis.await().status)
            assertEquals(0L, file.length())
        } finally {
            finishLookup.countDown()
            synth.release()
            file.delete()
            Dispatchers.resetMain()
        }
    }

    @Suppress("DEPRECATION")
    @Test
    fun `live car learns about engine installation removal and voice data only while connected`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val synth = AndroidSystemTtsSynthesizer(context, RecordingAnalytics())
        var changes = 0
        val watching = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            synth.voiceInventoryChanges.collect { changes++ }
        }
        try {
            runCurrent()
            val initial = changes
            fun broadcast(action: String, pkg: String? = null) {
                context.sendBroadcast(Intent(action).apply { if (pkg != null) data = Uri.parse("package:$pkg") })
                shadowOf(Looper.getMainLooper()).idle()
                runCurrent()
            }
            broadcast(Intent.ACTION_PACKAGE_CHANGED, "test.unrelated")
            assertEquals(initial, changes)
            val failed = async(start = CoroutineStart.UNDISPATCHED) { synth.awaitReady() }
            val old = ShadowTextToSpeech.getLastTextToSpeechInstance()
            shadowOf(old).onInitListener.onInit(TextToSpeech.ERROR)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(failed.await())
            shadowOf(context.packageManager).addResolveInfoForIntent(service, ResolveInfo().apply {
                serviceInfo = ServiceInfo().apply {
                    packageName = engine
                    name = "$engine.SpeechService"
                    applicationInfo = ApplicationInfo().apply { packageName = engine }
                }
            })
            broadcast(Intent.ACTION_PACKAGE_ADDED, engine)
            assertEquals(initial + 1, changes)
            val retry = async(start = CoroutineStart.UNDISPATCHED) { synth.awaitReady() }
            val fresh = ShadowTextToSpeech.getLastTextToSpeechInstance()
            assertNotSame(old, fresh)
            shadowOf(fresh).onInitListener.onInit(TextToSpeech.SUCCESS)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(retry.await())
            broadcast(TextToSpeech.Engine.ACTION_TTS_DATA_INSTALLED)
            assertEquals(initial + 2, changes)
            assertTrue(synth.isReady())
            shadowOf(context.packageManager).removeResolveInfosForIntent(service, engine)
            broadcast(Intent.ACTION_PACKAGE_CHANGED, engine)
            assertEquals(initial + 3, changes)
            assertFalse(synth.isReady())
            watching.cancel()
            runCurrent()
            broadcast(TextToSpeech.Engine.ACTION_TTS_DATA_INSTALLED)
            assertEquals(initial + 3, changes)
        } finally {
            watching.cancel()
            synth.release()
            Dispatchers.resetMain()
        }
    }
}
