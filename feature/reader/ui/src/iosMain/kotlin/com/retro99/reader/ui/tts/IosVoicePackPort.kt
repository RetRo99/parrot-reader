package com.retro99.reader.ui.tts

import com.retro99.base.IosNetworkPath
import com.retro99.onboarding.domain.NetworkKind
import com.retro99.onboarding.domain.VoicePackPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Written, not built or run (no iPhone build in this run). The pack goes through the router's background URLSession bridge. */
@Single(binds = [VoicePackPort::class])
class IosVoicePackPort(
    @Provided private val synthesizer: TtsSynthesizer,
    @Provided models: TtsModelManager,
    @Provided private val holder: TtsVoicePreparationStateHolder,
    @Provided terms: SupertonicTermsStore,
) : HolderVoicePackPort(models, holder, terms) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun network(): NetworkKind {
        val path = IosNetworkPath.snapshot.value ?: return NetworkKind.Metered // unknown: ask first
        return when {
            !path.satisfied -> NetworkKind.Offline
            path.costly -> NetworkKind.Metered
            else -> NetworkKind.Unmetered
        }
    }

    override fun beginTransfer(voiceId: String) {
        scope.launch {
            try {
                val prepared = synthesizer.prepareVoice(voiceId, false) { progress -> holder.updateProgress(pack, progress) }
                if (prepared) holder.markComplete(pack) else holder.markFailed(pack)
            } catch (_: CancellationException) {
                holder.markIdle(pack)
            } catch (_: Exception) {
                holder.markFailed(pack)
            }
        }
    }
}
