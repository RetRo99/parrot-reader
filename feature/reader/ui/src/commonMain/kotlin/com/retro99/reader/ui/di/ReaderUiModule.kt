package com.retro99.reader.ui.di

import com.retro99.base.AppInitializer
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.reader.domain.queue.AudiobookQueue
import com.retro99.reader.ui.audiobook.AudiobookPlaybackHost
import com.retro99.reader.ui.audiobook.AudiobookQueueRunner
import com.retro99.reader.ui.audiobook.QueuedAudiobookStarter
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointEngine
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointSettings
import com.retro99.reader.ui.playback.NowPlayingProvider
import com.retro99.reader.ui.tts.EndpointSpeechSynthesizer
import com.retro99.reader.ui.playback.SleepTimer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

@Module(
    includes = [
        PlatformReaderModule::class,
    ],
)
@ComponentScan("com.retro99.reader.ui")
class ReaderUiModule {
    /** The reader's own speech server as a voice; the platform routers take it as their fifth engine. */
    @Single
    fun endpointSpeechSynthesizer(settings: SpeechEndpointSettings, engine: SpeechEndpointEngine) =
        EndpointSpeechSynthesizer(settings, engine, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    @Single
    fun sleepTimer(audio: NowPlayingProvider, preferences: Preferences) = SleepTimer(
        audio = audio,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        readLastCustomMinutes = {
            preferences.getLong(PreferencesKey.SleepTimerCustomMinutes, SleepTimer.DEFAULT_CUSTOM_MINUTES.toLong()).toInt()
        },
        saveLastCustomMinutes = { minutes -> preferences.putLong(PreferencesKey.SleepTimerCustomMinutes, minutes.toLong()) },
        readFadeOut = { preferences.getBoolean(PreferencesKey.SleepTimerFadeOut, defaultValue = true) },
        saveFadeOut = { preferences.putBoolean(PreferencesKey.SleepTimerFadeOut, it) },
    )

    // An initializer: the app creates it at start, so a book that ends with no player screen
    // (resumed from the notification or the mini player after a cold start) still advances.
    @Single(binds = [AudiobookQueueRunner::class, AppInitializer::class])
    fun audiobookQueueRunner(
        queue: AudiobookQueue,
        host: AudiobookPlaybackHost,
        starter: QueuedAudiobookStarter,
        sleepTimer: SleepTimer,
    ) = AudiobookQueueRunner(
        queue = queue,
        host = host,
        starter = starter,
        sleepTimerEndedPlayback = { sleepTimer.endedPlayback },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
    )
}

