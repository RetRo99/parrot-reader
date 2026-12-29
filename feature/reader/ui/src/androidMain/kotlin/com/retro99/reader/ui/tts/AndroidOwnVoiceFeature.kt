package com.retro99.reader.ui.tts

import android.util.Log
import com.retro99.base.ownvoice.OWN_VOICE
import com.retro99.base.ownvoice.OWN_VOICE_MAX_SECONDS
import com.retro99.base.ownvoice.OWN_VOICE_SAMPLE_RATE
import com.retro99.base.ownvoice.OwnVoiceCloudStore
import com.retro99.base.ownvoice.OwnVoiceSampleCheck
import com.retro99.base.ownvoice.checkOwnVoiceSample
import com.retro99.base.ownvoice.pcm16ToWav
import com.retro99.base.ownvoice.OwnVoiceSyncOutcome
import com.retro99.base.ownvoice.ownVoiceSyncFinished
import com.retro99.base.ownvoice.shouldScheduleOwnVoiceSync
import com.retro99.base.ownvoice.syncOwnVoicePass
import com.retro99.base.ownvoice.wavToPcm16
import com.retro99.packs.PackDownloader
import com.retro99.packs.PackFile
import com.retro99.reader.ui.reader.OwnVoiceFailure
import com.retro99.reader.ui.reader.OwnVoiceFeature
import com.retro99.reader.ui.reader.OwnVoiceModelState
import com.retro99.reader.ui.reader.OwnVoicePhase
import com.retro99.reader.ui.reader.OwnVoiceRecording
import com.retro99.reader.ui.reader.OwnVoiceUiState
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okio.FileSystem
import okio.IOException
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Everything behind the "Your own voice" card on Android: the model download, the recording, the saved sample, deleting it
 * (and everything made from it) and the Parrot Cloud sync of the recording.
 */
@Single(binds = [OwnVoiceFeature::class])
class AndroidOwnVoiceFeature(
    private val environment: OwnVoiceEnvironment,
    private val synthesizer: OwnVoiceSynthesizer,
    private val preparedAudio: TtsPreparedAudioStore,
    private val audioCache: TtsAudioCache,
    @Provided private val cloud: OwnVoiceCloudStore,
) : OwnVoiceFeature {

    private val fs = FileSystem.SYSTEM
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(OwnVoiceUiState())
    override val state: StateFlow<OwnVoiceUiState> = _state.asStateFlow()

    private var downloadJob: Job? = null
    private var recordJob: Job? = null
    private var playJob: Job? = null
    private var stopSignal: CompletableDeferred<Unit>? = null
    private var pendingPcm: ShortArray? = null

    init {
        recompute()
    }

    override fun refresh() {
        recompute()
        scope.launch { sync() }
    }

    private fun recompute() = _state.update { old ->
        old.copy(
            availability = environment.availability,
            model = when {
                old.model is OwnVoiceModelState.Installing -> old.model
                environment.modelInstalled() -> OwnVoiceModelState.Installed
                old.model is OwnVoiceModelState.Failed -> old.model
                else -> OwnVoiceModelState.NotInstalled
            },
            hasSample = environment.samples.info() != null,
        )
    }

    override fun tryLoadAgain() {
        environment.loadGuard.tryAgain()
        recompute()
    }

    // ---- model ----

    override fun downloadModel() {
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            val needed = OWN_VOICE_MODEL_ARCHIVE_BYTES + OWN_VOICE_MODEL_UNPACKED_BYTES + 64L * 1024 * 1024
            if (environment.freeDiskBytes() < needed) {
                _state.update { it.copy(model = OwnVoiceModelState.Failed(OwnVoiceFailure.NoSpace)) }
                return@launch
            }
            _state.update { it.copy(model = OwnVoiceModelState.Installing(OwnVoicePhase.Download, 0f)) }
            val client = HttpClient {
                followRedirects = false
                install(HttpTimeout) { connectTimeoutMillis = 30_000; socketTimeoutMillis = 60_000 }
            }.followingOnlyTrustedRedirects()
            try {
                fs.createDirectories(environment.root)
                val file = PackFile("pocket-model.tar.bz2", OWN_VOICE_MODEL_URL, OWN_VOICE_MODEL_ARCHIVE_BYTES, OWN_VOICE_MODEL_SHA256)
                PackDownloader(client, fs).download(file, environment.archive) { bytes ->
                    _state.update { it.copy(model = OwnVoiceModelState.Installing(OwnVoicePhase.Download, bytes.toFloat() / OWN_VOICE_MODEL_ARCHIVE_BYTES)) }
                }
                _state.update { it.copy(model = OwnVoiceModelState.Installing(OwnVoicePhase.Unpack, null)) }
                installOwnVoiceArchive(fs, environment.archive, environment.modelDirectory)
                fs.delete(environment.archive, mustExist = false)
                _state.update { it.copy(model = OwnVoiceModelState.Installed) }
            } catch (error: CancellationException) {
                discardPartialOwnVoiceInstall(fs, environment.archive, environment.modelDirectory)
                _state.update { it.copy(model = OwnVoiceModelState.NotInstalled) }
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "own voice model install failed: ${error.javaClass.simpleName}")
                // A full disk while unpacking is "not enough space", not a network failure; partial files never stay.
                discardPartialOwnVoiceInstall(fs, environment.archive, environment.modelDirectory)
                _state.update { it.copy(model = OwnVoiceModelState.Failed(classifyOwnVoiceInstallFailure(error))) }
            } finally {
                client.close()
            }
        }
    }

    override fun cancelDownload() {
        downloadJob?.cancel()
    }

    // ---- recording ----

    // The test microphone exists only in debug builds (OwnVoiceTestInput is bound there and nowhere else).
    private fun microphone(): OwnVoiceMicrophone =
        org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<OwnVoiceTestInput>()?.microphone() ?: AudioRecordMicrophone()

    override fun startRecording() {
        if (recordJob?.isActive == true) return
        playJob?.cancel()
        val stop = CompletableDeferred<Unit>().also { stopSignal = it }
        recordJob = scope.launch {
            _state.update { it.copy(recording = OwnVoiceRecording.Recording(0f, 0), samplePlaying = false) }
            try {
                val pcm = microphone().record(stop, maxMs = MAX_RECORD_MS) { level, elapsed ->
                    _state.update { it.copy(recording = OwnVoiceRecording.Recording(level, (elapsed / 1000).toInt())) }
                }
                pendingPcm = pcm
                _state.update { it.copy(recording = OwnVoiceRecording.Review(checkOwnVoiceSample(pcm), pcm.size / OWN_VOICE_SAMPLE_RATE, playing = false)) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "own voice recording failed: ${error.javaClass.simpleName}")
                _state.update { it.copy(recording = OwnVoiceRecording.MicrophoneFailed) }
            }
        }
    }

    override fun stopRecording() {
        stopSignal?.complete(Unit)
    }

    override fun discardRecording() {
        recordJob?.cancel()
        playJob?.cancel()
        pendingPcm = null
        _state.update { it.copy(recording = OwnVoiceRecording.Idle) }
    }

    override fun saveRecording() {
        val pcm = pendingPcm ?: return
        // Only a clip that passed the check is kept: the button is disabled otherwise, and this is the second lock.
        if (checkOwnVoiceSample(pcm) != OwnVoiceSampleCheck.Ok) return
        playJob?.cancel()
        pendingPcm = null
        scope.launch {
            // The account is resolved here, once: the save and the sync pass that follows are for this account.
            val store = environment.samples
            store.save(pcm16ToWav(pcm))
            _state.update { it.copy(recording = OwnVoiceRecording.Idle) }
            recompute()
            sync()
        }
    }

    // ---- playback of the review and of the saved sample ----

    override fun playReview() {
        val pcm = pendingPcm ?: return
        play(pcm, OWN_VOICE_SAMPLE_RATE, review = true)
    }

    override fun playSample() {
        val wav = environment.samples.loadWav()?.let(::wavToPcm16) ?: return
        play(wav.pcm, wav.sampleRate, review = false)
    }

    override fun stopPlayback() {
        playJob?.cancel()
    }

    private fun play(pcm: ShortArray, rate: Int, review: Boolean) {
        playJob?.cancel()
        playJob = scope.launch {
            setPlaying(true, review)
            try {
                playPcm(pcm, rate)
            } finally {
                setPlaying(false, review)
            }
        }
    }

    private fun setPlaying(playing: Boolean, review: Boolean) = _state.update { old ->
        if (review) {
            (old.recording as? OwnVoiceRecording.Review)?.let { old.copy(recording = it.copy(playing = playing)) } ?: old
        } else old.copy(samplePlaying = playing)
    }

    // ---- delete and sync ----

    override fun deleteVoice() {
        if (_state.value.deleting) return
        playJob?.cancel()
        scope.launch {
            _state.update { it.copy(deleting = true) }
            try {
                val store = environment.samples
                cleanup.run(deleteSample = store::delete)
                recompute()
                sync()
            } finally {
                _state.update { it.copy(deleting = false) }
            }
        }
    }

    // Looked up when needed: the queue is built from the synthesizer this class also holds.
    private fun preparationQueue() = org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<TtsChapterAudioQueue>()

    /** The one cleanup of a deleted voice, whoever deleted it: this phone's person, or another phone through the cloud. */
    private val cleanup = OwnVoiceCleanup(
        forgetVoice = synthesizer::forgetVoice,
        releaseEngine = synthesizer::release,
        removeFromQueue = { preparationQueue()?.removeVoice(OWN_VOICE_ID) },
        deleteDerived = ::deleteDerived,
    )

    /** Everything made from the sample: the chapters prepared in the voice, and the sentence cache (its keys cannot be told apart by voice). */
    private fun deleteDerived() {
        preparedAudio.store.deleteVoice(OWN_VOICE_ID)
        audioCache.store.clear()
    }

    /** One pass. True when it is finished; false when it must run again later (a busy server, a failed call). */
    private suspend fun sync(): Boolean {
        var outcome: OwnVoiceSyncOutcome? = null
        try {
            outcome = syncOwnVoicePass(environment.accounts, cloud) { cleanup.run() }
            if (outcome == OwnVoiceSyncOutcome.RejectedDownload) Log.w(TAG, "own voice: the cloud's sample was refused, the current voice is kept")
            _state.update { it.copy(syncFailed = outcome == OwnVoiceSyncOutcome.Busy) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "own voice sync failed: ${error.javaClass.simpleName}")
            _state.update { it.copy(syncFailed = true) }
        }
        recompute()
        // "Parrot will try again" is true: a change still waiting is retried by the app's background work, not only when this sheet opens.
        if (waitingForCloud()) OwnVoiceBackground.keepSyncing()
        return ownVoiceSyncFinished(outcome)
    }

    /** A change made on this phone is not in the cloud yet and the cloud can be reached for it (decides the background retry). */
    suspend fun waitingForCloud(): Boolean =
        shouldScheduleOwnVoiceSync(OWN_VOICE, signedIn = cloud.accountId() != null, local = environment.samples.state())

    /** The background retry's pass (SyncWorker): true when the work is done, false to run again with backoff. */
    suspend fun syncInBackground(): Boolean = if (!OWN_VOICE) true else sync()

    private companion object {
        const val TAG = "OwnVoice"
        const val MAX_RECORD_MS = (OWN_VOICE_MAX_SECONDS * 1000).toLong() - 1_000L
    }
}

/** Set by the app: starts the background retry of a sync that did not finish (the feature cannot see WorkManager). */
object OwnVoiceBackground {
    var keepSyncing: () -> Unit = {}
}
