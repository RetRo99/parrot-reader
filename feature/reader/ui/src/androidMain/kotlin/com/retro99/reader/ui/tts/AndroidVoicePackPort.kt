package com.retro99.reader.ui.tts

import android.content.Context
import androidx.core.content.ContextCompat
import com.retro99.onboarding.domain.NetworkKind
import com.retro99.onboarding.domain.VoicePackPort
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** The pack download runs in the reader's foreground service, so it goes on while Parrot is in the background. */
@Single(binds = [VoicePackPort::class])
class AndroidVoicePackPort(
    @Provided private val context: Context,
    @Provided models: TtsModelManager,
    @Provided holder: TtsVoicePreparationStateHolder,
    @Provided terms: SupertonicTermsStore,
) : HolderVoicePackPort(models, holder, terms) {
    override fun network(): NetworkKind = networkKind(context)

    override fun beginTransfer(voiceId: String) {
        ContextCompat.startForegroundService(context, TtsVoicePreparationForegroundService.createStartIntent(context, voiceId))
    }
}
