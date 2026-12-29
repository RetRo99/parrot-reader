@file:OptIn(ExperimentalForeignApi::class)

package com.retro99.reader.ui.tts

import com.retro99.reader.ui.playback.IosAudioSessionEvents
import co.touchlab.kermit.Logger
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioEngineManualRenderingModeOffline
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioFile
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPlayerNode
import platform.AVFAudio.AVAudioPlayerNodeCompletionDataPlayedBack
import platform.AVFAudio.AVAudioPlayerNodeCompletionDataRendered
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeSpokenAudio
import platform.AVFAudio.AVAudioUnitTimePitch
import platform.AVFAudio.setActive
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSURL
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.math.log2

/**
 * [TtsEnginePlayer] on AVAudioEngine: the queued sentence files go back to back on one
 * AVAudioPlayerNode, through AVAudioUnitTimePitch so pitch changes without tempo.
 * Callbacks reach listeners on the main queue, in ExoPlayer's order: a new playlist or a seek
 * reports a non-automatic item and onReady, an item playing out reports the next one as an
 * automatic advance, and the last one onEnded.
 * Call it from the main thread.
 */
class AvTtsEnginePlayer internal constructor(
    notificationCenter: NSNotificationCenter,
    /** Tests only: a test process has no audio output, so they pull the audio with [renderOffline]. */
    private val offline: Boolean,
    /** Debug builds only; tests pass their own. Wins over every volume asked for. */
    private val volumeOverride: () -> Float? = ::debugReadAloudVolume,
) : TtsEnginePlayer {

    constructor(notificationCenter: NSNotificationCenter = NSNotificationCenter.defaultCenter) :
        this(notificationCenter, offline = false)

    private var engine = AVAudioEngine()
    private var node = AVAudioPlayerNode()
    private var volume = 1f
    private var timePitch = AVAudioUnitTimePitch()
    private var format: AVAudioFormat? = null

    private val listeners = mutableListOf<TtsEnginePlayerListener>()
    private val items = mutableListOf<TtsEnginePlayerItem>()
    private val files = mutableMapOf<TtsEnginePlayerItem, AVAudioFile>()
    private var index = 0

    /** Bumped on every reschedule, so the completions AVAudioPlayerNode.stop() fires are ignored. */
    private var generation = 0
    private var scheduledThrough = -1

    /** Frame of the current item its segment started at, and the node's sample time at that point. */
    private var startFrame = 0L
    private var itemStartSample = 0L
    private var pausedFrame: Long? = null

    private var prepared = false
    private var ended = false
    private var playWhenReady = false
    var isPlaying = false
        private set
    var speed = 1f
        private set
    private var resumeAfterInterruption = false

    private val sessionEvents = IosAudioSessionEvents(
        onPause = { resumeLater ->
            val wasPlaying = playWhenReady
            pause()
            resumeAfterInterruption = resumeLater && wasPlaying
        },
        onResume = {
            if (resumeAfterInterruption) {
                // An interrupted engine has stopped by itself: start again from the saved place.
                if (prepared && !ended) reschedule(index, currentFrame())
                play()
            }
        },
        onMediaServicesReset = ::rebuild,
        center = notificationCenter,
    )

    init {
        buildGraph()
        applyVolume()
    }

    override val durationMs: Long
        get() = currentFile()?.let { it.length * 1000 / it.processingFormat.sampleRate.toLong() } ?: 0L

    /** Position in the current item; the lock screen's elapsed time is built from it. */
    val currentPositionMs: Long
        get() = currentFile()?.let { currentFrame() * 1000 / it.processingFormat.sampleRate.toLong() } ?: 0L

    /** The raw speech before the current item when it is a later part of a sentence (see [TtsEnginePlayerItem.partStartMs]). */
    val currentPartStartMs: Long? get() = items.getOrNull(index)?.partStartMs

    override val currentMediaId: String? get() = items.getOrNull(index)?.mediaId

    override val itemCount: Int get() = items.size

    override fun hasNextItem(): Boolean = index < items.lastIndex

    override fun addListener(listener: TtsEnginePlayerListener) {
        if (listener !in listeners) listeners += listener
    }

    override fun removeListener(listener: TtsEnginePlayerListener) {
        listeners -= listener
    }

    override fun setVolume(volume: Float) {
        this.volume = volume
        applyVolume()
    }

    /** The volume in force on the mixer: the override when there is one, else what was asked for. Not node.volume: AVAudioMixing does not reach through timePitch to the mixer. */
    private fun applyVolume() {
        val effective = volumeOverride() ?: volume
        engine.mainMixerNode.outputVolume = effective
        Logger.d(tag = "ReadAloudVolume") { "mixer volume=$effective (asked $volume, override=${volumeOverride()})" }
    }

    internal val mixerVolume: Float get() = engine.mainMixerNode.outputVolume

    override fun setPlaybackParameters(speed: Float, pitch: Float) {
        this.speed = speed
        timePitch.rate = speed
        timePitch.pitch = (CENTS_PER_OCTAVE * log2(pitch.toDouble())).toFloat()
    }

    override fun setItems(items: List<TtsEnginePlayerItem>) {
        this.items.clear()
        this.items += items
        files.clear()
        index = 0
        startFrame = 0L
        pausedFrame = null
        ended = false
        notify { it.onItemTransition(currentMediaId, isAutoAdvance = false) }
        if (prepared) {
            reschedule(0, 0L)
            notifyReady()
        }
    }

    override fun addItem(item: TtsEnginePlayerItem) {
        items += item
        if (prepared && !ended) scheduleRemaining()
    }

    override fun clearItems() {
        halt()
        items.clear()
        files.clear()
        index = 0
        notify { it.onItemTransition(null, isAutoAdvance = false) }
    }

    override fun prepare() {
        prepared = true
        ended = false
        if (items.isEmpty()) return
        reschedule(index, pausedFrame ?: 0L)
        notifyReady()
    }

    override fun play() {
        resumeAfterInterruption = false
        if (!playWhenReady) {
            playWhenReady = true
            notify { it.onPlayWhenReadyChanged(true) }
        }
        if (prepared && !ended && items.isNotEmpty()) startNode()
    }

    override fun pause() {
        if (playWhenReady) {
            playWhenReady = false
            notify { it.onPlayWhenReadyChanged(false) }
        }
        if (isPlaying) pausedFrame = currentFrame()
        node.pause()
        setPlaying(false)
    }

    override fun stop() {
        pausedFrame = currentFrame()
        halt()
        prepared = false
    }

    override fun seekTo(positionMs: Long) {
        val file = currentFile() ?: return
        val frame = (positionMs.coerceAtLeast(0L) * file.processingFormat.sampleRate / 1000).toLong()
        ended = false
        reschedule(index, frame)
        notify { it.onSeeked(positionMs) }
        notifyReady()
    }

    override fun release() {
        halt()
        engine.stop()
        sessionEvents.release()
        listeners.clear()
        items.clear()
        files.clear()
    }

    private fun buildGraph() {
        engine.attachNode(node)
        engine.attachNode(timePitch)
        format = null
        if (offline) {
            val outputFormat = AVAudioFormat(standardFormatWithSampleRate = OFFLINE_SAMPLE_RATE, channels = 2u)
            engine.enableManualRenderingMode(
                AVAudioEngineManualRenderingModeOffline,
                format = outputFormat,
                maximumFrameCount = OFFLINE_CHUNK,
                error = null,
            )
        }
    }

    /** Tests only: renders [frames] frames of output, as the speaker would have played them. */
    internal fun renderOffline(frames: Int) {
        if (!engine.running) return
        val buffer = AVAudioPCMBuffer(engine.manualRenderingFormat, OFFLINE_CHUNK)
        var left = frames
        while (left > 0) {
            val chunk = minOf(left, OFFLINE_CHUNK.toInt())
            engine.renderOffline(chunk.toUInt(), toBuffer = buffer, error = null)
            left -= chunk
        }
    }

    /** After a media-services reset the old engine is dead: build a new one and carry on. */
    private fun rebuild() {
        val frame = currentFrame()
        generation++
        engine = AVAudioEngine()
        node = AVAudioPlayerNode()
        applyVolume()
        timePitch = AVAudioUnitTimePitch().also {
            it.rate = timePitch.rate
            it.pitch = timePitch.pitch
        }
        buildGraph()
        setPlaying(false)
        if (prepared && !ended && items.isNotEmpty()) {
            reschedule(index, frame)
            if (playWhenReady) startNode()
        }
    }

    /** Stops the node and schedules the queue again from [fromIndex], [fromFrame] frames in. */
    private fun reschedule(fromIndex: Int, fromFrame: Long) {
        generation++
        node.stop()
        index = fromIndex
        val file = currentFile() ?: return
        startFrame = fromFrame.coerceIn(0L, (file.length - 1).coerceAtLeast(0L))
        pausedFrame = startFrame
        itemStartSample = 0L
        scheduledThrough = fromIndex - 1
        connectFor(file.processingFormat)
        scheduleRemaining()
        if (playWhenReady) startNode() else setPlaying(false)
    }

    private fun scheduleRemaining() {
        val token = generation
        while (scheduledThrough < items.lastIndex) {
            val itemIndex = scheduledThrough + 1
            val file = fileAt(itemIndex) ?: return
            val from = if (itemIndex == index) startFrame else 0L
            scheduledThrough = itemIndex
            if (file.length <= from) {
                // Nothing to play (an empty file): the node would never call back, so move on now.
                dispatch_async(dispatch_get_main_queue()) { onItemPlayedOut(token, itemIndex) }
                continue
            }
            node.scheduleSegment(
                file,
                startingFrame = from,
                frameCount = (file.length - from).toUInt(),
                atTime = null,
                // Offline there is no speaker to play back to: rendered is the end of the item.
                completionCallbackType = if (offline) AVAudioPlayerNodeCompletionDataRendered else AVAudioPlayerNodeCompletionDataPlayedBack,
            ) { _ ->
                dispatch_async(dispatch_get_main_queue()) { onItemPlayedOut(token, itemIndex) }
            }
        }
    }

    private fun onItemPlayedOut(token: Int, itemIndex: Int) {
        if (token != generation || itemIndex != index) return
        val file = currentFile() ?: return
        itemStartSample += file.length - startFrame
        startFrame = 0L
        if (index < items.lastIndex) {
            index++
            notify { it.onItemTransition(currentMediaId, isAutoAdvance = true) }
        } else {
            ended = true
            pausedFrame = file.length
            setPlaying(false)
            notify { it.onEnded() }
        }
    }

    // shortcut: the node is reconnected only when a reschedule starts on a file of another
    // format; a later queued file of a third format plays at the wrong rate. Sentences of one
    // voice share a format, so upgrade only if prepared and live audio get mixed in one queue.
    private fun connectFor(fileFormat: AVAudioFormat) {
        if (format?.isEqual(fileFormat) == true) return
        val wasRunning = engine.running
        if (wasRunning) engine.stop()
        // The time-pitch unit cannot change the sample rate: both sides take the file's format,
        // and the mixer converts to the output.
        engine.connect(node, timePitch, fileFormat)
        engine.connect(timePitch, engine.mainMixerNode, fileFormat)
        format = fileFormat
    }

    private fun startNode() {
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayback, mode = AVAudioSessionModeSpokenAudio, options = 0uL, error = null)
        session.setActive(true, error = null)
        if (!engine.running) {
            val error = memScoped {
                val errorRef = alloc<ObjCObjectVar<NSError?>>()
                engine.startAndReturnError(errorRef.ptr)
                errorRef.value
            }
            if (error != null) {
                notify { it.onError(IllegalStateException("AVAudioEngine did not start: ${error.localizedDescription}")) }
                return
            }
        }
        node.play()
        pausedFrame = null
        setPlaying(true)
    }

    private fun halt() {
        generation++
        node.stop()
        setPlaying(false)
    }

    private fun currentFrame(): Long {
        pausedFrame?.let { return it }
        val nodeTime = node.lastRenderTime?.takeIf { it.sampleTimeValid } ?: return startFrame
        val playerTime = node.playerTimeForNodeTime(nodeTime) ?: return startFrame
        return startFrame + (playerTime.sampleTime - itemStartSample).coerceAtLeast(0L)
    }

    private fun currentFile(): AVAudioFile? = fileAt(index)

    private fun fileAt(itemIndex: Int): AVAudioFile? {
        val item = items.getOrNull(itemIndex) ?: return null
        files[item]?.let { return it }
        val url = NSURL.fileURLWithPath(item.file.toString())
        val (file, error) = memScoped {
            val errorRef = alloc<ObjCObjectVar<NSError?>>()
            AVAudioFile(forReading = url, error = errorRef.ptr) to errorRef.value
        }
        if (error != null) {
            notify { it.onError(IllegalStateException("Cannot open ${item.file}: ${error.localizedDescription}")) }
            return null
        }
        files[item] = file
        return file
    }

    private fun setPlaying(playing: Boolean) {
        if (isPlaying == playing) return
        isPlaying = playing
        notify { it.onIsPlayingChanged(playing) }
    }

    private fun notifyReady() = notify { it.onReady() }

    private inline fun notify(event: (TtsEnginePlayerListener) -> Unit) = listeners.toList().forEach(event)

    private companion object {
        const val CENTS_PER_OCTAVE = 1200.0
        const val OFFLINE_SAMPLE_RATE = 48_000.0
        const val OFFLINE_CHUNK = 4_800u
    }
}

/** Debug builds only: `-ParrotReadAloudVolume 0` keeps read-aloud silent while a simulator check runs (the Mac's sound is never touched). */
@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
internal fun debugReadAloudVolume(): Float? =
    if (!Platform.isDebugBinary) null else platform.Foundation.NSUserDefaults.standardUserDefaults.stringForKey("ParrotReadAloudVolume")?.toFloatOrNull()
