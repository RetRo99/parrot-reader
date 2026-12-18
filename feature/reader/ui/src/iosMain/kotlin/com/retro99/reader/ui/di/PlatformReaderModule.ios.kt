package com.retro99.reader.ui.di

import com.retro99.reader.ui.bridge.EpubReaderBridge
import com.retro99.reader.ui.bridge.EpubReaderBridgeRegistry
import com.retro99.reader.ui.playback.IosNowPlayingProvider
import com.retro99.reader.ui.tts.EndpointSpeechSynthesizer
import com.retro99.reader.ui.tts.IosKokoroTtsSynthesizer
import com.retro99.reader.ui.tts.IosMemoryProbe
import com.retro99.reader.ui.tts.NeuralMemoryGuard
import com.retro99.reader.ui.tts.TtsChapterPreparationJob
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.IosReadAloudMediaSession
import com.retro99.reader.ui.tts.IosSupertonicTtsSynthesizer
import com.retro99.reader.ui.tts.IosSystemTtsSynthesizer
import com.retro99.reader.ui.tts.IosTtsEnginePlayerProvider
import com.retro99.reader.ui.tts.IosTtsSynthesizerRouter
import com.retro99.reader.ui.tts.ReadAloudMediaSession
import com.retro99.reader.ui.tts.SupertonicTermsStore
import com.retro99.reader.ui.tts.TtsEnginePlayerProvider
import com.retro99.reader.ui.tts.TtsModelManager
import com.retro99.reader.ui.tts.TtsSynthesizer
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

/**
 * iOS implementation of platform-specific Reader module.
 * Registers IosEpubPublicationService as the EpubPublicationService implementation.
 */
@Module
actual class PlatformReaderModule {

    @Single
    fun providesEpubReaderBridge(): EpubReaderBridge {
        return EpubReaderBridgeRegistry.getBridge() ?: error("EpubReaderBridge not registered")
    }

    // Read aloud (R5b): the shared TtsReadAloudEngine's iPhone parts.

    @Single
    fun providesSystemSynthesizer(): IosSystemTtsSynthesizer = IosSystemTtsSynthesizer()

    @Single
    fun providesKokoroSynthesizer(modelManager: TtsModelManager, guard: NeuralMemoryGuard): IosKokoroTtsSynthesizer =
        IosKokoroTtsSynthesizer(modelManager, guard = guard)

    @Single
    fun providesSupertonicSynthesizer(
        modelManager: TtsModelManager,
        termsStore: SupertonicTermsStore,
        guard: NeuralMemoryGuard,
    ): IosSupertonicTtsSynthesizer = IosSupertonicTtsSynthesizer(modelManager, termsStore, guard = guard)

    // Lazy: the engine and the preparation job reach the synthesizers, which reach this guard.
    @Single
    fun providesNeuralMemoryGuard(
        engine: Lazy<TtsReadAloudEngine>,
        preparation: Lazy<TtsChapterPreparationJob>,
    ): NeuralMemoryGuard = NeuralMemoryGuard(
        probe = IosMemoryProbe,
        isReading = { engine.value.isInUse }, isPreparing = { preparation.value.state.value is TtsChapterPreparationState.Running },
        isPlaying = { engine.value.isPlayingOrStarting },
    )

    @Single
    fun providesTtsSynthesizer(
        system: IosSystemTtsSynthesizer,
        kokoro: IosKokoroTtsSynthesizer,
        supertonic: IosSupertonicTtsSynthesizer,
        endpoint: EndpointSpeechSynthesizer,
    ): TtsSynthesizer = IosTtsSynthesizerRouter(system, kokoro, supertonic, endpoint)

    @Single
    fun providesIosReadAloudMediaSession(miniPlayer: IosNowPlayingProvider): IosReadAloudMediaSession =
        IosReadAloudMediaSession(miniPlayer)

    @Single
    fun providesReadAloudMediaSession(session: IosReadAloudMediaSession): ReadAloudMediaSession = session

    @Single
    fun providesTtsEnginePlayerProvider(session: IosReadAloudMediaSession): TtsEnginePlayerProvider =
        IosTtsEnginePlayerProvider(session)
}
