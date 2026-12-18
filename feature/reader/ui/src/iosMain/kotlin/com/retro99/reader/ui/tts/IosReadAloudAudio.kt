package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import com.retro99.base.IosNetworkPath
import com.retro99.reader.ui.navigator.ReadAloudPlatform
import com.retro99.reader.ui.navigator.TtsPreviewState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import okio.FileSystem
import okio.Path
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskInvalid

/**
 * Hands the engine R3's [AvTtsEnginePlayer]. The Now Playing one is a single instance for the
 * app, and [IosReadAloudMediaSession] drives it from the lock screen. A local player is the
 * engine's to release, so it gets a fresh one (release() ends a player for good).
 * Called on the main thread, as the player requires.
 */
class IosTtsEnginePlayerProvider(
    private val mediaSession: IosReadAloudMediaSession,
) : TtsEnginePlayerProvider {

    private val player by lazy { AvTtsEnginePlayer() }

    override suspend fun notificationPlayer(): TtsEnginePlayer = player.also { mediaSession.player = it }

    override fun createLocalPlayer(): TtsEnginePlayer = AvTtsEnginePlayer()
}

/** Plays one finished file on a player of its own, for the voice preview and spoken words. */
internal class AvClipPlayer : TtsPreviewAudioOutput {

    private var player: AvTtsEnginePlayer? = null

    override fun play(file: Path, speed: Float, onEnd: () -> Unit): Boolean {
        stop()
        val next = AvTtsEnginePlayer()
        next.setPlaybackParameters(speed, 1f)
        var ended = false
        val finish = {
            if (!ended) {
                ended = true
                onEnd()
            }
        }
        next.addListener(
            object : TtsEnginePlayerListener {
                override fun onItemTransition(mediaId: String?, isAutoAdvance: Boolean) = Unit
                override fun onSeeked(positionMs: Long) = Unit
                override fun onIsPlayingChanged(isPlaying: Boolean) = Unit
                override fun onEnded() = finish()
                override fun onReady() = Unit
                override fun onPlayerGone() = finish()
                override fun onError(error: Throwable) = finish()
            },
        )
        next.setItems(listOf(TtsEnginePlayerItem(file.name, file, "", "", "", null)))
        next.prepare()
        next.play()
        player = next
        return true
    }

    /** Plays [file] and returns when it ends or is stopped. */
    suspend fun playToEnd(file: Path, speed: Float) = suspendCancellableCoroutine { continuation ->
        play(file, speed) { if (continuation.isActive) continuation.resume(Unit) }
        continuation.invokeOnCancellation { stop() }
    }

    override fun stop() {
        player?.release()
        player = null
    }
}

/** R4's [IosVoicePreview] behind the shared [TtsPreviewPlayback], playing through R3's player. */
class IosPreviewPlayback(synthesizer: TtsSynthesizer) : TtsPreviewPlayback {

    private val preview = IosVoicePreview(synthesizer, output = AvClipPlayer())

    override val state: StateFlow<TtsPreviewState> = preview.state

    override suspend fun play(chunks: List<String>, voiceId: String?, rate: Float, pitch: Float): Boolean =
        preview.play(chunks.joinToString(" "), voiceId, rate, pitch)

    override fun stop() = preview.stop()

    override fun close() = preview.stop()
}

private class FileWordClip(val file: Path) : WordAudioClip

/** Spoken words through the shared audio cache, as Android's `TtsWordAudioSource`. */
class IosWordAudioSource(
    private val audioGenerator: TtsAudioGenerator,
    private val engine: TtsReadAloudEngine,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) : WordAudioSource {

    override suspend fun synthesize(text: String, voiceId: String, rate: Float): WordAudioClip? {
        audioGenerator.findCached(text = text, voiceId = voiceId, rate = rate, pitch = WORD_PITCH)
            ?.let { cached -> return FileWordClip(wordClip(cached)) }
        engine.holdPrefetchForWord()
        try {
            val result = audioGenerator.synthesize(text = text, voiceId = voiceId, rate = rate, pitch = WORD_PITCH, language = null)
            val file = result.file
            if (result.status != TtsSynthesisStatus.SUCCESS || file == null || !fileSystem.exists(file)) return null
            return FileWordClip(wordClip(file))
        } finally {
            engine.resumePrefetchAfterWord()
        }
    }

    /** A trimmed copy: the cached file may be the sentence read aloud is playing (TTS-F21). */
    private fun wordClip(cacheFile: Path): Path {
        val copy = cacheFile.parent!! / "${cacheFile.name.substringBeforeLast('.')}-word.wav"
        return try {
            fileSystem.copy(cacheFile, copy)
            trimWavSilence(copy)
        } catch (_: Exception) {
            fileSystem.delete(copy, mustExist = false)
            cacheFile
        }
    }

    private companion object {
        const val WORD_PITCH = 1f
    }
}

class IosWordPlayer : WordPlayer {
    private val clips = AvClipPlayer()

    override suspend fun play(clip: WordAudioClip, speed: Float) {
        clips.playToEnd((clip as FileWordClip).file, speed)
    }

    override fun stop() = clips.stop()

    override fun close() = clips.stop()
}

/**
 * iPhone's answers to [ReadAloudPlatform]: no notification permission, no battery saver gate.
 * A voice pack is prepared in the app's own scope and reported through [stateHolder], as
 * Android's foreground service does, so `prepareVoice` always hears back. Before a download it
 * checks free space (plan 3.3), and while one runs it holds a [keepAlive] so leaving Parrot for a
 * moment does not stop it; if iOS stops it anyway, Retry resumes from the `.part` files.
 * Any pack goes through here, so Supertonic (R10) needs nothing more.
 */
class IosReadAloudPlatform(
    private val synthesizer: TtsSynthesizer,
    private val stateHolder: TtsVoicePreparationStateHolder,
    private val freeBytes: () -> Long,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
    private val keepAlive: () -> () -> Unit = ::beginBackgroundTask,
) : ReadAloudPlatform {

    override suspend fun ensureNotificationPermission(): Boolean = true

    override fun isPowerSaveMode(): Boolean = false

    // The pack and chapter downloads ask first on mobile data, a hotspot or Low Data Mode (QA-BUG-0195, 0309).
    override fun isMeteredConnection(): Boolean = IosNetworkPath.metered

    private var preparation: Job? = null
    private var preparingPackage: NeuralVoicePackage? = null

    /** QA-BUG-0196: the sheet's Cancel; the download's cancellation marks the state Idle and the store drops its files. */
    override fun cancelVoicePreparation(voicePackage: NeuralVoicePackage) {
        if (preparingPackage == voicePackage) preparation?.cancel()
    }

    override fun startVoicePreparation(voiceId: String, updateToLatest: Boolean) {
        val voicePackage = voiceId.neuralVoicePackage() ?: return
        val voice = synthesizer.availableVoices().firstOrNull { candidate -> candidate.id == voiceId }
        val packBytes = if (updateToLatest) voice?.updateSizeBytes else voice?.downloadSizeBytes
        val neededBytes = freeBytesNeededFor(packBytes, freeBytes())
        if (neededBytes != null) {
            Logger.w(tag = "IosReadAloudPlatform") { "Not enough space for $voicePackage: $neededBytes bytes needed" }
            stateHolder.markFailed(voicePackage, neededBytes)
            return
        }
        val endKeepAlive = keepAlive()
        preparingPackage = voicePackage
        preparation = scope.launch {
            try {
                val prepared = synthesizer.prepareVoice(voiceId, updateToLatest) { progress ->
                    stateHolder.updateProgress(voicePackage, progress)
                }
                if (prepared) stateHolder.markComplete(voicePackage) else stateHolder.markFailed(voicePackage)
            } catch (_: CancellationException) {
                stateHolder.markIdle(voicePackage)
            } catch (error: Exception) {
                Logger.e(error, tag = "IosReadAloudPlatform") { "Voice preparation failed" }
                stateHolder.markFailed(voicePackage)
            } finally {
                endKeepAlive()
            }
        }
    }
}

/**
 * Asks iOS for the few minutes it grants an app that leaves mid-task; returns the call that ends
 * them. When the time runs out iOS suspends Parrot, and the download resumes from its `.part` files.
 */
internal fun beginBackgroundTask(): () -> Unit {
    val application = UIApplication.sharedApplication
    var taskId = UIBackgroundTaskInvalid
    val end = {
        if (taskId != UIBackgroundTaskInvalid) {
            application.endBackgroundTask(taskId)
            taskId = UIBackgroundTaskInvalid
        }
    }
    taskId = application.beginBackgroundTaskWithName("voice-pack-download", expirationHandler = end)
    return end
}
