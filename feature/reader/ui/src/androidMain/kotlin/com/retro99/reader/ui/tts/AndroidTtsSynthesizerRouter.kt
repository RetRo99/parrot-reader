package com.retro99.reader.ui.tts

import org.koin.core.annotation.Single

@Single(binds = [TtsSynthesizer::class])
class AndroidTtsSynthesizerRouter(
    systemSynthesizer: AndroidSystemTtsSynthesizer,
    kokoroSynthesizer: KokoroOnnxSynthesizer,
    supertonicSynthesizer: SupertonicOnnxSynthesizer,
    piperSynthesizer: PiperOnnxSynthesizer,
    ownVoiceSynthesizer: OwnVoiceSynthesizer,
    endpointSynthesizer: EndpointSpeechSynthesizer,
) : TtsSynthesizerRouter(systemSynthesizer, kokoroSynthesizer, supertonicSynthesizer, piperSynthesizer, endpointSynthesizer, ownVoiceSynthesizer)
