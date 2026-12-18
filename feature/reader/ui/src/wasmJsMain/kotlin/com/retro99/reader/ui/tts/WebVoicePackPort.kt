package com.retro99.reader.ui.tts

import com.retro99.onboarding.domain.NetworkKind
import com.retro99.onboarding.domain.PackProgress
import com.retro99.onboarding.domain.VoiceEngine
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.VoicePackPort
import com.retro99.onboarding.domain.webNetworkKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.koin.core.annotation.Single

private fun jsOnline(): Boolean = js("navigator.onLine !== false")
private fun jsConnection(): JsAny? =
    js("navigator.connection || navigator.mozConnection || navigator.webkitConnection || null")
private fun jsSaveData(c: JsAny): Boolean = js("c.saveData === true")
private fun jsConnectionType(c: JsAny): String? = js("typeof c.type === 'string' ? c.type : null")
private fun jsEffectiveType(c: JsAny): String? = js("typeof c.effectiveType === 'string' ? c.effectiveType : null")

/** The browser has no background transfer: the pack downloads while the page is open and the pack's own partial files resume it. */
@Single(binds = [VoicePackPort::class])
class WebVoicePackPort(private val terms: SupertonicTermsStore) : VoicePackPort {
    private val kokoro = WebVoicePack(TtsModelStore.KOKORO_MANIFEST_ID)
    private val supertonic = WebVoicePack(TtsModelStore.SUPERTONIC_MODEL_ID, isSupertonic = true)
    private var pack = kokoro

    override fun select(voice: VoiceId) {
        if (job?.isActive == true) return
        pack = if (voice.readerId.isSupertonicVoice()) supertonic else kokoro
    }
    private val scope = CoroutineScope(SupervisorJob())
    private var job: Job? = null
    private val _state = MutableStateFlow<PackProgress>(PackProgress.Idle)
    override val state: StateFlow<PackProgress> get() = _state

    override fun network(): NetworkKind {
        val c = jsConnection()
        return webNetworkKind(jsOnline(), c != null, c?.let(::jsSaveData) == true, c?.let(::jsConnectionType), c?.let(::jsEffectiveType))
    }

    override fun termsAccepted(engine: VoiceEngine): Boolean = !engine.needsTerms || terms.hasAcceptedCurrentTerms()

    override fun acceptTerms(engine: VoiceEngine) {
        if (engine.needsTerms) terms.acceptCurrentTerms()
    }

    override suspend fun totalBytes(): Long? = pack.sizeBytes()

    override suspend fun sizeBytes(engine: VoiceEngine): Long? = (if (engine == VoiceEngine.Supertonic) supertonic else kokoro).sizeBytes()

    override suspend fun isInstalled(): Boolean = pack.isDownloaded()

    override fun start(): Boolean {
        if (job?.isActive == true) return true
        _state.value = PackProgress.Running(0)
        job = scope.launch {
            val result = pack.download { progress ->
                (progress as? TtsPreparationProgress.Downloading)?.let { _state.value = PackProgress.Running(it.downloadedBytes) }
            }
            _state.value = if (result == WebVoiceDownload.DONE) PackProgress.Done else PackProgress.Failed
        }
        return true
    }
}
