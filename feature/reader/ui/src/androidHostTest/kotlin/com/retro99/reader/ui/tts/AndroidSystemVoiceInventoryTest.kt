package com.retro99.reader.ui.tts

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import com.retro99.analytics.testing.RecordingAnalytics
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech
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
