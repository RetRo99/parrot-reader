package com.retro99.reader.ui.tts

import com.retro99.onboarding.domain.PackProgress
import com.retro99.onboarding.domain.SetupVoiceConfig
import com.retro99.onboarding.domain.VoiceEngine
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.VoicePackPort
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * First-run setup's view of the Kokoro pack (Ava, Theo and Mira are speakers of this one pack), on the repo's own pack
 * download: the transfer runs where the platform runs it ([beginTransfer]) and reports through [holder], like the reader's.
 */
abstract class HolderVoicePackPort(
    private val models: TtsModelManager,
    private val holder: TtsVoicePreparationStateHolder,
    private val terms: SupertonicTermsStore,
) : VoicePackPort {
    @Volatile
    private var voice: String = ONBOARDING_KOKORO_VOICE_ID

    /** The pack of the selected voice: Kokoro (Ava, Theo, Mira and the rest) or Supertonic. */
    protected val pack: NeuralVoicePackage
        get() = if (voice.isSupertonicVoice()) NeuralVoicePackage.SUPERTONIC else NeuralVoicePackage.KOKORO

    override fun setupConfig(): SetupVoiceConfig? = models.setupVoiceConfig()

    override fun termsAccepted(engine: VoiceEngine): Boolean = !engine.needsTerms || terms.hasAcceptedCurrentTerms()

    override fun acceptTerms(engine: VoiceEngine) {
        if (engine.needsTerms) terms.acceptCurrentTerms()
    }

    override fun select(voice: VoiceId) {
        this.voice = voice.readerId
    }

    /** Starts the platform's background transfer of the Kokoro pack; progress goes to the holder. */
    protected abstract fun beginTransfer(voiceId: String)

    override suspend fun totalBytes(): Long? = sizeBytes(pack.engine())

    override suspend fun sizeBytes(engine: VoiceEngine): Long? = withContext(Dispatchers.IO) {
        runCatching { models.refreshManifestIfStale() }
        if (engine == VoiceEngine.Supertonic) models.supertonicDownloadSizeBytes() else models.kokoroDownloadSizeBytes()
    }

    override suspend fun isInstalled(): Boolean = withContext(Dispatchers.IO) { if (pack == NeuralVoicePackage.SUPERTONIC) models.isSupertonicModelDownloaded() else models.isKokoroModelDownloaded() }

    override fun isInstalled(engine: VoiceEngine): Boolean =
        if (engine == VoiceEngine.Supertonic) models.isSupertonicModelDownloaded() else models.isKokoroModelDownloaded()

    private val progress = MutableStateFlow<PackProgress>(PackProgress.Idle)

    override val state: StateFlow<PackProgress> get() = progress

    init {
        // Unconfined: the holder's change shows here at once, so right after start() the state is Running and not the last result.
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch {
            val tracker = PackProgressTracker()
            holder.state.collect { progress.value = tracker.map(it, pack) }
        }
    }

    override fun start(): Boolean {
        val pack = pack
        if ((holder.state.value as? TtsVoicePreparationState.Running)?.voicePackage == pack) return true
        holder.clearFinishedState()
        if (!holder.begin(pack, TtsPreparationProgress.Downloading(0L, null))) return false // another pack is preparing
        beginTransfer(voice)
        return true
    }
}

private fun NeuralVoicePackage.engine() = if (this == NeuralVoicePackage.SUPERTONIC) VoiceEngine.Supertonic else VoiceEngine.Kokoro

/** Ava's speaker: the transfer is the whole pack whichever Kokoro voice is picked. */
private const val ONBOARDING_KOKORO_VOICE_ID = "${KOKORO_VOICE_PREFIX}3"

internal fun TtsVoicePreparationState.toPackProgress(lastBytes: Long, pack: NeuralVoicePackage = NeuralVoicePackage.KOKORO): PackProgress = when {
    this is TtsVoicePreparationState.Running && voicePackage == pack ->
        PackProgress.Running((progress as? TtsPreparationProgress.Downloading)?.downloadedBytes ?: lastBytes) // finalizing keeps the last count
    this is TtsVoicePreparationState.Complete && voicePackage == pack -> PackProgress.Done
    this is TtsVoicePreparationState.Failed && voicePackage == pack -> PackProgress.Failed
    else -> PackProgress.Idle
}

/** Maps holder states to pack progress, keeping the last byte count only for finalizing within one Running stretch. */
internal class PackProgressTracker {
    private var lastBytes = 0L

    fun map(state: TtsVoicePreparationState, pack: NeuralVoicePackage = NeuralVoicePackage.KOKORO): PackProgress {
        val next = state.toPackProgress(lastBytes, pack)
        lastBytes = (next as? PackProgress.Running)?.bytes ?: 0L // a later run starts from zero
        return next
    }
}
