import Foundation
import AVFoundation
import ComposeApp
import ReadiumShared
import ReadiumNavigator
import MediaPlayer

/// Represents a single text-audio synchronization point from SMIL.
struct MediaOverlayClip {
    let textHref: RelativeURL
    let fragmentId: String?
    let audioHref: RelativeURL
    let startTime: Double
    let endTime: Double
    /// The shared Kotlin clip, for NarrationClock's timing rules.
    let raw: SmilClip
}

/// Playback state for the media overlay player.
struct MediaPlaybackState {
    let isPlaying: Bool
    let currentPositionMs: Int64
    let durationMs: Int64?
}

/// Player for EPUB Media Overlays (SMIL-based text-audio synchronization).
///
/// This player uses lazy loading to optimize initialization:
/// 1. Builds a lightweight SMIL→chapter index on init (fast regex scan)
/// 2. Parses SMIL files on-demand when a chapter is accessed
/// 3. Caches parsed clips for the session
/// 4. Prefetches next chapter in background
@MainActor
class MediaOverlayPlayer {

    private let publication: Publication
    private var player: AVPlayer?
    private var volume: Float = 1
    private var playerItem: AVPlayerItem?
    private var timeObserver: Any?
    private var itemEndObserver: NSObjectProtocol?

    // Lazy loading: chapter→clips cache (parsed on demand)
    private var chapterClipsCache: [String: [MediaOverlayClip]] = [:]

    // Lazy loading: chapter→SMIL files index (built on init)
    private var chapterToSmilIndex: [String: [RelativeURL]] = [:]

    // Set of SMIL files that have been scanned for indexing
    private var scannedSmilFiles: Set<String> = []

    // All SMIL resources in the publication
    private var allSmilResources: [Link] = []

    // Reading order for prefetching
    private var readingOrder: [String] = []

    // Shared parsers from Kotlin (accessed via Koin provider)
    private let smilParser: SmilParser
    private let quickScanner: SmilQuickScanner

    // Number of chapters ahead to scan during initial index build
    private let initialScanAhead = 3

    private var currentChapterClips: [MediaOverlayClip] = []
    private var chapterVisits: [NarrationFileVisit<RelativeURL>] = []
    private var currentVisitIndex: Int?
    private var hasReusedFiles = false
    private var visitClips: (clips: [MediaOverlayClip], raw: [SmilClip])?
    private var currentAudioHref: RelativeURL?
    /// The file the AVPlayer holds; currentAudioHref runs ahead of it while a file streams in.
    private var loadedAudioHref: RelativeURL?
    private var currentChapterHref: String?
    private var chapterLoads = 0
    private(set) var playbackTicket: IosNarrationTicket?
    private var wantsPlayback = false
    private var preparingChapter = false
    private var awaitingStartSeek = false
    private var pendingFileSeekMs: Int64?
    private var playbackSpeed: Float = 1
    private var seekRevision = 0
    private var positionObserverRevision = 0
    private var seekInFlight = false
    private var itemEndDuringSeek: Double?
    private var released = false

    private func mayLoad(_ load: Int) -> Bool {
        !released && load == chapterLoads && playbackTicket?.isCurrent() != false
    }

    /// The chapter's clips in the audio file playing now (Android's currentAudioFileClips).
    private var fileClipsCache: (key: String, clips: [MediaOverlayClip], raw: [SmilClip])?
    private var currentFileClips: (clips: [MediaOverlayClip], raw: [SmilClip]) {
        let key = "\(currentChapterHref ?? "")|\(currentAudioHref?.description ?? "")|\(currentChapterClips.count)"
        if let cache = fileClipsCache, cache.key == key { return (cache.clips, cache.raw) }
        let inFile = currentChapterClips.filter { $0.audioHref == currentAudioHref }
        let clips = (inFile.isEmpty ? currentChapterClips : inFile).sorted { $0.startTime < $1.startTime }
        let raw = clips.map { $0.raw }
        fileClipsCache = (key, clips, raw)
        return (clips, raw)
    }

    /// The chapter's first clip in the selected file. Persisted chapter time is relative to that file.
    var chapterStartInFileMs: Int64 {
        currentFileClips.clips.first.map { Int64($0.startTime * 1000) } ?? 0
    }

    private var chapterEndInFileMs: Int64? {
        guard let last = currentFileClips.clips.last else { return nil }
        if hasReusedFiles, last.endTime <= last.startTime { return nil }
        return Int64(last.endTime * 1000)
    }

    /// The player's place in chapter time, for the app.
    var chapterState: MediaPlaybackState {
        let start = chapterStartInFileMs
        let position = NarrationChapterTime.shared.toChapterMs(fileMs: currentPositionMs, chapterStartInFileMs: start)
        // The chapter's own length: the file's length can run into another chapter.
        let duration = (chapterEndInFileMs ?? durationMs).map { max(0, $0 - start) }
        return MediaPlaybackState(
            isPlaying: isPlaying,
            currentPositionMs: duration.map { min(position, $0) } ?? position,
            durationMs: duration
        )
    }

    private(set) var playbackStateRevision = 0
    private(set) var isPlaying: Bool = false {
        didSet { if isPlaying != oldValue { playbackStateRevision += 1 } }
    }
    private(set) var currentPositionMs: Int64 = 0
    private(set) var durationMs: Int64?

    /// Flag to prevent time observer from overwriting position immediately after seek
    /// The time observer should wait until AVPlayer's position catches up to our seeked position
    private var lastSeekTargetMs: Int64?

    /// Flag to prevent multiple chapter completion callbacks for the same chapter
    private var hasNotifiedChapterCompletion: Bool = false
    private var finishedAtMs: Int64?

    /// Cache of temp file URLs indexed by audio href for reuse
    private var tempFileCache: [String: URL] = [:]

    /// Background prefetch task
    private var prefetchTask: Task<Void, Never>?

    /// Cover image for Now Playing info
    private var coverImage: UIImage?

    /// Book title for Now Playing info
    private var bookTitle: String = "Reading Aloud"

    /// Calls and unplugged headphones (Kotlin IosAudioSessionEvents, shared with read aloud and audiobooks).
    private var sessionEvents: IosAudioSessionEvents?
    private var resumeAfterInterruption = false

    var onPlaybackStateChanged: ((MediaPlaybackState) -> Void)?
    /// Callback when the current locator changes. Includes the sentence duration in milliseconds.
    var onLocatorChanged: ((Locator, Int64) -> Void)?
    /// Callback when chapter audio playback completes. Provides the completed chapter href.
    var onChapterAudioCompleted: ((String) -> Void)?

    /// Callbacks for chapter navigation from lock screen / Control Center.
    var onSkipNextChapter: (() -> Void)?
    var onSkipPreviousChapter: (() -> Void)?

    init(publication: Publication) {
        self.publication = publication
        self.smilParser = SmilParserProvider.shared.smilParser
        self.quickScanner = SmilParserProvider.shared.quickScanner
        self.bookTitle = publication.metadata.title ?? "Reading Aloud"
        // The events arrive on the main queue.
        self.sessionEvents = IosAudioSessionEvents(
            onPause: { [weak self] resumeLater in
                MainActor.assumeIsolated {
                    guard let self else { return }
                    let wasPlaying = self.isPlaying
                    self.pause()
                    self.resumeAfterInterruption = resumeLater.boolValue && wasPlaying
                }
            },
            onResume: { [weak self] in
                MainActor.assumeIsolated {
                    guard let self, self.resumeAfterInterruption else { return }
                    self.resumeAfterInterruption = false
                    self.resume()
                }
            }
        )
    }

    /// Initializes the player with lazy SMIL loading.
    /// Builds a lightweight index without fully parsing all SMIL files.
    /// - Parameter initialChapterHref: The initial chapter to optimize index building for
    func initialize(initialChapterHref: String? = nil) async {
        // Collect all SMIL resources
        allSmilResources = publication.resources.filter { link in
            let hrefString: String = link.href.description
            return link.mediaType?.matches(.smil) == true || hrefString.hasSuffix(".smil")
        }

        // Build reading order
        readingOrder = publication.readingOrder.map {
            normalizeChapterHref($0.href.description)
        }

        // Load cover image for Now Playing info
        if let coverResult = try? await publication.cover().get() {
            coverImage = coverResult
        }

        // Build initial index for current chapter and nearby chapters
        let chapterHref = initialChapterHref ?? publication.readingOrder.first?.href.description ?? ""
        await buildInitialIndex(currentChapterHref: chapterHref)
    }

    /// Legacy initialize for backward compatibility
    func initialize() async {
        await initialize(initialChapterHref: nil)
    }

    /// Starts or resumes playback for the current chapter.
    /// - Parameters:
    ///   - chapterHref: The href of the chapter to play
    ///   - initialFragmentId: Optional fragment ID to start from (e.g., "chapter44.xhtml-sentence50")
    ///   - initialProgression: Optional text progression (0.0 to 1.0) to estimate audio position
    ///   - initialPositionMs: Optional initial position in milliseconds to seek to before playing
    ///                        (preferred over fragment/progression when provided, matching Android behavior)
    /// initialPositionMs is chapter time (QA-BUG-0108), stored or from the bar.
    func play(chapterHref: RelativeURL?, initialFragmentId: String? = nil, initialProgression: Double? = nil, initialPositionMs: Int64? = nil, clampInitialPositionToChapter: Bool = false, savedFile: (chapter: String, audio: String)? = nil, ticket: IosNarrationTicket) {
        guard !released, ticket.isCurrent() else { return }
        playbackTicket = ticket
        wantsPlayback = true
        if let chapterHref = chapterHref ?? currentChapterHref.flatMap({ RelativeURL(string: $0) }) {
            prepareChapter(chapterHref: chapterHref, initialFragmentId: initialFragmentId, initialProgression: initialProgression,
                           initialPositionMs: initialPositionMs, clampInitialPositionToChapter: clampInitialPositionToChapter,
                           savedFile: savedFile)
        } else {
            // No chapter is known yet. Keep the existing player fallback.
            let positionToSeek = initialPositionMs.map { NarrationChapterTime.shared.toFileMs(chapterMs: $0, chapterStartInFileMs: chapterStartInFileMs) }
                ?? clipIndex(for: initialFragmentId).map { Int64(currentChapterClips[$0].startTime * 1000) }
                ?? clipIndex(at: initialProgression).map { Int64(currentChapterClips[$0].startTime * 1000) }
            // Use helper to ensure seek completes before playback starts
            chapterLoads += 1
            preparingChapter = true
            awaitingStartSeek = false
            setupAndPlay(initialPositionMs: positionToSeek, load: chapterLoads)
        }
    }

    /// Only an attached, still-owned multi-file place can identify the offset being saved.
    func narrationFileAt(chapterHref: String, positionMs: Int64) -> String? {
        guard !preparingChapter, playbackTicket?.isCurrent() == true,
              let currentAudioHref, loadedAudioHref == currentAudioHref,
              currentChapterHref == normalizeChapterHref(chapterHref),
              chapterState.currentPositionMs == positionMs,
              currentChapterClips.contains(where: { $0.audioHref != currentAudioHref }) else { return nil }
        return currentAudioHref.description
    }

    /// A seek from the app (the seek bar): chapter time.
    func seekTo(chapterMs: Int64) {
        seekToCurrentFile(NarrationChapterTime.shared.toFileMs(
            chapterMs: chapterMs, chapterStartInFileMs: chapterStartInFileMs
        ))
        if hasReusedFiles, !isPlaying { notifyPlaybackStateChanged() }
    }

    private func seekToCurrentFile(_ fileMs: Int64) {
        var position = fileMs
        if hasReusedFiles, let currentAudioHref, let currentVisitIndex,
           let index = narrationVisitIndex(chapterVisits, file: currentAudioHref, fileMs: fileMs, preferred: currentVisitIndex) {
            if index != currentVisitIndex { selectVisit(index) }
            position = chapterVisits[index].clampedPosition(fileMs)
        }
        if preparingChapter, currentAudioHref != loadedAudioHref {
            pendingFileSeekMs = position
            currentPositionMs = position
        } else {
            seekTo(positionMs: position)
        }
    }

    private func clipIndex(for fragmentId: String?) -> Int? {
        guard let fragmentId, !fragmentId.isEmpty else { return nil }
        return currentChapterClips.firstIndex { $0.fragmentId == fragmentId }
    }

    func seekTo(fragmentId: String) {
        guard let clipIndex = clipIndex(for: fragmentId) else { return }
        let clip = currentChapterClips[clipIndex]
        if clip.audioHref == currentAudioHref, loadedAudioHref == currentAudioHref {
            if hasReusedFiles, let index = visitIndex(for: clipIndex), index != currentVisitIndex {
                selectVisit(index)
            }
            seekTo(positionMs: Int64(clip.startTime * 1000))
            notifyPlaybackStateChanged()
        } else if let href = currentChapterHref.flatMap({ RelativeURL(string: $0) }) {
            prepareChapter(chapterHref: href, initialFragmentId: fragmentId, autoPlay: false)
        }
    }

    /// When no exact saved sentence is available, estimate its file from text progression.
    private func clipIndex(at progression: Double?) -> Int? {
        NarrationClock.shared.clipIndexForProgression(
            progression: progression.map { KotlinDouble(value: $0) },
            clipCount: Int32(currentChapterClips.count)
        ).map { Int(truncating: $0) }
    }

    private func startPlayback() {
        guard !preparingChapter, wantsPlayback, playbackTicket?.isCurrent() == true, let player else { return }
        configureAudioSession()
        NowPlayingOwnership.companion.shared.claim(who: .mediaOverlay)
        updateNowPlayingInfo()
        setupRemoteCommandHandlers()
        player.play()
        player.rate = playbackSpeed
        // A paused seek can report a fragment before the reader accepts narration highlights.
        if hasReusedFiles, !isPlaying { lastFragmentId = nil }
        isPlaying = true
        notifyPlaybackStateChanged()
    }

    func setVolume(_ volume: Float) {
        self.volume = volume
        player?.volume = effectiveVolume
    }

    /// Debug builds only: `-ParrotReadAloudVolume 0` keeps narration silent too while a simulator check runs.
    private var effectiveVolume: Float {
        #if DEBUG
        if let override = UserDefaults.standard.string(forKey: "ParrotReadAloudVolume").flatMap(Float.init) { return override }
        #endif
        return volume
    }

    func pause() {
        wantsPlayback = false
        player?.pause()
        isPlaying = false
        notifyPlaybackStateChanged()
    }

    /// Resumes playback from the current position without seeking.
    func resume(ticket: IosNarrationTicket? = nil) {
        let start = ticket ?? playbackTicket
        guard !released, start?.isCurrent() == true else { return }
        playbackTicket = start
        if let finishedAtMs {
            // A new seek can replay the ending. Play at the exhausted position has no audio to resume.
            guard currentPositionMs < finishedAtMs else { return }
            self.finishedAtMs = nil
            hasNotifiedChapterCompletion = false
        }
        wantsPlayback = true
        startPlayback()
    }

    func owns(ticket: IosNarrationTicket) -> Bool {
        !released && playbackTicket === ticket
    }

    func cancel(ticket: IosNarrationTicket) {
        guard owns(ticket: ticket) else { return }
        chapterLoads += 1
        preparingChapter = false
        awaitingStartSeek = false
        seekInFlight = false
        itemEndDuringSeek = nil
        pendingFileSeekMs = nil
        playbackTicket = nil
        pause()
        releaseNowPlaying()
    }

    func seekTo(positionMs: Int64) {
        let time = CMTime(value: positionMs, timescale: 1000)
        // Update position immediately to avoid emitting stale position
        currentPositionMs = positionMs
        // Set the seek target so time observer knows to wait for AVPlayer to catch up
        lastSeekTargetMs = positionMs
        let load = chapterLoads
        seekRevision += 1
        let revision = seekRevision
        guard let selectedPlayer = player else {
            if awaitingStartSeek { finishPreparation(load: load) }
            return
        }
        let beforeSeek = CMTimeGetSeconds(selectedPlayer.currentTime())
        seekInFlight = true
        itemEndDuringSeek = nil
        observePlayerPosition()
        let tolerance = hasReusedFiles ? CMTime.zero : .positiveInfinity
        selectedPlayer.seek(to: time, toleranceBefore: tolerance, toleranceAfter: tolerance) { [weak self, weak selectedPlayer] finished in
            Task { @MainActor in
                guard let self, let selectedPlayer, self.player === selectedPlayer, self.mayLoad(load),
                      self.seekRevision == revision else { return }
                self.seekInFlight = false
                let deferredEnd = self.itemEndDuringSeek
                self.itemEndDuringSeek = nil
                self.observePlayerPosition()
                if finished {
                    // A scrub can replace the setup seek once the current chapter's player is attached.
                    if self.awaitingStartSeek {
                        self.lastFragmentId = nil
                        self.finishPreparation(load: load)
                    }
                    guard self.seekRevision == revision, self.mayLoad(load) else { return }
                    // The reader can follow this fragment once playback has been published.
                    self.updateCurrentLocator()
                }
                guard self.seekRevision == revision, self.mayLoad(load) else { return }
                let settled = selectedPlayer.currentTime()
                let settledSeconds = CMTimeGetSeconds(settled)
                // Rewinding invalidates a deferred end. If a seek stays at the exact native end,
                // the previous observer may already have received the only EOF notification.
                let matchedEnd = deferredEnd.map {
                    (!beforeSeek.isFinite || $0 >= beforeSeek) && settledSeconds >= $0
                } ?? false
                let nativeEnd = finished && self.playerItem.map {
                    let end = CMTimeGetSeconds($0.duration)
                    return end.isFinite && end > 0 && settledSeconds.isFinite && settledSeconds >= end
                } == true
                let visitEnd = finished && self.activeVisit?.endMs.map {
                    settledSeconds * 1000 >= Double($0)
                } == true
                if matchedEnd || nativeEnd || visitEnd { self.observePlaybackTime(settled, itemEnded: true) }
            }
        }
    }

    func setPlaybackSpeed(speed: Float) {
        playbackSpeed = speed
        if isPlaying && !preparingChapter { player?.rate = speed }
    }

    /// Seek increment in milliseconds (10 seconds)
    private static let seekIncrementMs: Int64 = PlaybackSkip.shared.MS

    /// Skips forward by 10 seconds from the current position.
    /// The position is clamped to the duration of the current media.
    func skipForward() {
        let maxPosition = durationMs ?? Int64.max
        let newPosition = min(currentPositionMs + Self.seekIncrementMs, maxPosition)
        seekToCurrentFile(newPosition)
        // Paused, no time observer reports the move: the bar must show it.
        notifyPlaybackStateChanged()
    }

    /// Skips backward by 10 seconds from the current position.
    /// The position is clamped to 0.
    func skipBackward() {
        let newPosition = max(currentPositionMs - Self.seekIncrementMs, 0)
        seekToCurrentFile(newPosition)
        notifyPlaybackStateChanged()
    }

    /// Prepares the duration for a specific chapter without starting playback.
    /// This allows the UI to show the chapter duration before the user presses play.
    /// - Parameter chapterHref: The href of the chapter to get duration for
    func prepareChapterDuration(chapterHref: RelativeURL) async {
        let normalizedHref = normalizeChapterHref(chapterHref.description)

        // Get clips using lazy loading
        let chapterClips = await getClipsForChapter(chapterHref: normalizedHref)

        // A chapter loaded meanwhile has its own duration.
        guard !chapterClips.isEmpty, currentChapterHref == nil || currentChapterHref == normalizedHref else {
            return
        }

        // The chapter's length (QA-BUG-0108: chapter time, its first clip to its last), shown before Play.
        let file = chapterClips.filter { $0.audioHref == (currentAudioHref ?? chapterClips.first?.audioHref) }
        if let maxEndTime = file.map({ $0.endTime }).max(), let minStartTime = file.map({ $0.startTime }).min() {
            let chapterDurationMs = Int64((maxEndTime - minStartTime) * 1000)
            if chapterDurationMs > 0 {
                self.durationMs = chapterDurationMs
                notifyPlaybackStateChanged()
            }
        }
    }

    /// "End of ch.": pauses and loads the next chapter with audio at its first sentence, so the bar,
    /// Now Playing, a skip and a lock-screen Play all have that chapter. Its end check runs only while playing.
    func cueChapterStart(chapterHref: RelativeURL) {
        pause()
        prepareChapter(chapterHref: chapterHref, autoPlay: false, skipSilent: true)
    }

    /// Paused, the reader turned to another chapter: loads it paused at the page's sentence, so the
    /// bar and Play follow the page instead of keeping the old chapter's time and length.
    /// False when it did nothing (playing, or already that chapter).
    @discardableResult
    func cueChapter(chapterHref: RelativeURL, fragmentId: String?) -> Bool {
        guard !isPlaying, normalizeChapterHref(chapterHref.description) != currentChapterHref else { return false }
        prepareChapter(chapterHref: chapterHref, initialFragmentId: fragmentId, autoPlay: false)
        return true
    }

    func release() {
        released = true
        chapterLoads += 1
        let ticket = playbackTicket
        playbackTicket = nil
        ticket?.release()
        sessionEvents?.release()
        sessionEvents = nil

        // Cancel any pending prefetch
        prefetchTask?.cancel()
        prefetchTask = nil

        removePlayerObservers()
        player?.pause()
        player = nil
        playerItem = nil
        loadedAudioHref = nil

        // Deactivate audio session, unless read aloud or an audiobook is still using it
        let ownership = NowPlayingOwnership.companion.shared
        ownership.endSessionUse(who: .mediaOverlay)
        if !ownership.sessionUsedByOther(who: .mediaOverlay) {
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }

        // Clean up all cached temp files
        for (_, tempURL) in tempFileCache {
            try? FileManager.default.removeItem(at: tempURL)
        }
        tempFileCache.removeAll()

        // Clear lazy loading caches
        chapterClipsCache.removeAll()
        chapterToSmilIndex.removeAll()
        scannedSmilFiles.removeAll()

        releaseNowPlaying()
    }

    private func releaseNowPlaying() {
        let ownership = NowPlayingOwnership.companion.shared
        if ownership.release(who: .mediaOverlay) {
            NowPlayingInfo.shared.clear()
            ownership.handBack(from: .mediaOverlay)
        }
    }

    // MARK: - Audio Session

    private func configureAudioSession() {
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(
                .playback,
                mode: .spokenAudio,
                options: [.duckOthers, .interruptSpokenAudioAndMixWithOthers]
            )
            try session.setActive(true, options: .notifyOthersOnDeactivation)
            // Read aloud and the audiobook player must not switch the shared session off under the overlay (QA-BUG-1206).
            NowPlayingOwnership.companion.shared.beginSessionUse(who: .mediaOverlay)
        } catch {
            // Audio session configuration failed - playback will continue but may not work in background
        }
    }

    // MARK: - Remote Command Handlers

    private func setupRemoteCommandHandlers() {
        let nowPlaying = NowPlayingInfo.shared
        nowPlaying.onChangePosition = nil
        nowPlaying.onPlay = { [weak self] in
            guard let self, let ticket = self.playbackTicket?.takeForUser() else { return }
            self.resume(ticket: ticket)
        }
        nowPlaying.onPause = { [weak self] in
            self?.pause()
        }
        nowPlaying.onSkipForward = { [weak self] in
            self?.skipForward()
        }
        nowPlaying.onSkipBackward = { [weak self] in
            self?.skipBackward()
        }
        nowPlaying.onNextChapter = { [weak self] in
            self?.onSkipNextChapter?()
        }
        nowPlaying.onPreviousChapter = { [weak self] in
            self?.onSkipPreviousChapter?()
        }
    }

    // MARK: - Private Methods

    /// autoPlay false (a cue): loads paused at initialFragmentId, else the chapter's first sentence, and
    /// lights it. skipSilent: a chapter without audio cues the next one instead of reporting its end.
    private func prepareChapter(chapterHref: RelativeURL, initialFragmentId: String? = nil, initialProgression: Double? = nil, initialPositionMs: Int64? = nil, clampInitialPositionToChapter: Bool = false, savedFile: (chapter: String, audio: String)? = nil, autoPlay: Bool = true, skipSilent: Bool = false) {
        let normalizedHref = normalizeChapterHref(chapterHref.description)

        chapterLoads += 1
        let load = chapterLoads
        preparingChapter = true
        awaitingStartSeek = false
        // Track current chapter and reset completion flag
        currentChapterHref = normalizedHref
        hasNotifiedChapterCompletion = false
        finishedAtMs = nil
        seekInFlight = false
        itemEndDuringSeek = nil
        // Drop the old chapter's clips now: the time observer must not judge the new chapter by them.
        currentChapterClips = []
        currentVisitIndex = nil
        visitClips = nil
        hasReusedFiles = false

        // Use Task to handle async clip loading
        Task {
            // Get clips using lazy loading
            let clips = await getClipsForChapter(chapterHref: normalizedHref)
            // A newer load (another chapter, or Play after a cue) was asked for while these clips loaded.
            guard mayLoad(load) else { return }
            currentChapterClips = clips

            guard !currentChapterClips.isEmpty else {
                preparingChapter = false
                if !autoPlay {
                    if skipSilent, let index = readingOrder.firstIndex(of: normalizedHref), index + 1 < readingOrder.count,
                       let next = RelativeURL(string: readingOrder[index + 1]) {
                        prepareChapter(chapterHref: next, autoPlay: false, skipSilent: true)
                    } else if normalizedHref == readingOrder.last {
                        // Moving to a silent last page while paused must not restart the old file.
                        settleBookEnd()
                    }
                    return
                }
                // No audio content for this chapter - emit completion to skip to next
                completeChapter(normalizedHref)
                return
            }

            chapterVisits = narrationFileVisits(clips.map { clip in
                (file: clip.audioHref, startMs: Int64(clip.startTime * 1000),
                 endMs: clip.endTime > clip.startTime ? Int64(clip.endTime * 1000) : nil)
            })
            hasReusedFiles = Set(chapterVisits.map { $0.file.description }).count < chapterVisits.count

            // Persisted time uses the first clip in the entire source file as its origin.
            let targetIndex = clipIndex(for: initialFragmentId) ?? clipIndex(at: initialProgression)
            let targetClip = targetIndex.map { clips[$0] }
            let targetVisit = targetIndex.flatMap { visitIndex(for: $0) }
            let savedHref: RelativeURL? = savedFile.flatMap { hint in
                guard normalizeChapterHref(hint.chapter) == normalizedHref else { return nil }
                return chapterVisits.first { $0.file.description == hint.audio }?.file
            }
            let audioHref = savedHref ?? targetClip?.audioHref ?? clips[0].audioHref
            guard let first = narrationVisitIndex(chapterVisits, file: audioHref, fileMs: nil, preferred: targetVisit) else { return }
            selectVisit(first)

            let requestedFileMs = (autoPlay ? initialPositionMs : nil).map {
                restoredFilePosition($0, fileClips: currentFileClips.clips, clamp: clampInitialPositionToChapter)
            }
            if let requestedFileMs, hasReusedFiles,
               let index = narrationVisitIndex(chapterVisits, file: audioHref, fileMs: requestedFileMs, preferred: targetVisit) {
                selectVisit(index)
            }
            let fileMs = requestedFileMs
                ?? targetClip.flatMap { $0.audioHref == audioHref ? Int64($0.startTime * 1000) : nil }
                ?? chapterVisits[currentVisitIndex ?? first].startMs
            let positionToSeek = activeVisit?.clampedPosition(fileMs) ?? fileMs
            currentPositionMs = positionToSeek
            durationMs = chapterEndInFileMs
            notifyPlaybackStateChanged()
            openAudioFile(audioHref, load: load, initialPositionMs: positionToSeek)

            // Prefetch next chapter in background
            prefetchNextChapter(currentChapterHref: normalizedHref)
        }
    }

    private func visitIndex(for clipIndex: Int) -> Int? {
        chapterVisits.firstIndex { $0.clipIndices.contains(clipIndex) }
    }

    private var activeVisit: NarrationFileVisit<RelativeURL>? {
        guard hasReusedFiles, let currentVisitIndex else { return nil }
        return chapterVisits[currentVisitIndex]
    }

    private func selectVisit(_ index: Int) {
        if currentVisitIndex != index, finishedAtMs != nil {
            finishedAtMs = nil
            hasNotifiedChapterCompletion = false
        }
        currentVisitIndex = index
        let visit = chapterVisits[index]
        currentAudioHref = visit.file
        if hasReusedFiles {
            let clips = visit.clipIndices.map { currentChapterClips[$0] }
            visitClips = (clips, clips.map { $0.raw })
        }
        if loadedAudioHref == visit.file { setVisitEnd() }
    }

    private func setVisitEnd() {
        playerItem?.forwardPlaybackEndTime = activeVisit?.endMs.map { CMTime(value: $0, timescale: 1000) } ?? .invalid
    }

    private func restoredFilePosition(_ chapterMs: Int64, fileClips: [MediaOverlayClip], clamp: Bool) -> Int64 {
        if clamp {
            let playable = fileClips.filter { $0.endTime > $0.startTime }
            if let first = playable.first, let last = playable.max(by: { $0.endTime < $1.endTime }) {
                let start = Int64(first.startTime * 1000)
                let end = Int64(last.endTime * 1000)
                if chapterMs >= end - start { return Int64(last.startTime * 1000) }
                return NarrationChapterTime.shared.toFileMs(chapterMs: chapterMs, chapterStartInFileMs: start)
            }
        }
        return NarrationChapterTime.shared.toFileMs(chapterMs: chapterMs, chapterStartInFileMs: chapterStartInFileMs)
    }

    private func openAudioFile(_ audioHref: RelativeURL, load: Int, initialPositionMs: Int64?) {
        guard mayLoad(load) else { return }
        if loadedAudioHref == audioHref {
            setupAndPlay(initialPositionMs: initialPositionMs, load: load)
            return
        }
        detachCurrentAudioFile()
        pendingFileSeekMs = initialPositionMs
        prepareAudio(audioHref: audioHref, load: load)
    }

    private func detachCurrentAudioFile() {
        removePlayerObservers()
        player?.pause()
        player = nil
        playerItem = nil
        loadedAudioHref = nil
        lastSeekTargetMs = nil
    }

    private func prepareAudio(audioHref: RelativeURL, load: Int) {
        let cacheKey = audioHref.description

        // Check if we already have this audio file cached
        if let cachedURL = tempFileCache[cacheKey], FileManager.default.fileExists(atPath: cachedURL.path) {
            setupPlayer(with: cachedURL)
            loadedAudioHref = audioHref
            finishFileLoad(load: load)
            return
        }

        // Get the resource from the publication
        guard let resource = publication.get(audioHref) else {
            failFileLoad(load: load)
            return
        }

        Task {
            do {
                // Determine file extension from href
                let hrefString: String = audioHref.description
                let pathExtension = (hrefString as NSString).pathExtension.isEmpty
                    ? "mp3"
                    : (hrefString as NSString).pathExtension

                // Create a temporary file URL
                let tempURL = FileManager.default.temporaryDirectory
                    .appendingPathComponent(UUID().uuidString)
                    .appendingPathExtension(pathExtension)

                // Create file handle for streaming write
                FileManager.default.createFile(atPath: tempURL.path, contents: nil)
                let fileHandle = try FileHandle(forWritingTo: tempURL)

                // Stream data directly to file in chunks instead of loading all into memory
                let result = await resource.stream { chunk in
                    try? fileHandle.write(contentsOf: chunk)
                }

                try fileHandle.close()

                // Check if streaming was successful
                guard case .success = result else {
                    try? FileManager.default.removeItem(at: tempURL)
                    failFileLoad(load: load)
                    return
                }

                guard mayLoad(load) else {
                    try? FileManager.default.removeItem(at: tempURL)
                    return
                }
                tempFileCache[cacheKey] = tempURL
                setupPlayer(with: tempURL)
                loadedAudioHref = audioHref
                finishFileLoad(load: load)
            } catch {
                failFileLoad(load: load)
            }
        }
    }

    private func finishFileLoad(load: Int) {
        guard mayLoad(load) else { return }
        let position = pendingFileSeekMs
        pendingFileSeekMs = nil
        setupAndPlay(initialPositionMs: position, load: load)
    }

    private func failFileLoad(load: Int) {
        guard mayLoad(load) else { return }
        pendingFileSeekMs = nil
        awaitingStartSeek = false
        preparingChapter = false
        pause()
    }

    /// Helper to seek to initial position and optionally start playback.
    /// Ensures playback only starts after seek completes to avoid emitting position 0.
    private func setupAndPlay(initialPositionMs: Int64?, load: Int) {
        if let positionMs = initialPositionMs {
            awaitingStartSeek = true
            seekTo(positionMs: positionMs)
        } else {
            finishPreparation(load: load)
        }
    }

    private func finishPreparation(load: Int) {
        guard mayLoad(load) else { return }
        awaitingStartSeek = false
        preparingChapter = false
        startPlayback()
    }

    private func setupPlayer(with url: URL) {
        removePlayerObservers()

        // Create new player item and player
        playerItem = AVPlayerItem(url: url)
        setVisitEnd()
        player = AVPlayer(playerItem: playerItem)
        player?.volume = effectiveVolume

        // Get duration when available
        let item = playerItem
        let load = chapterLoads
        Task {
            if let duration = try? await item?.asset.load(.duration), playerItem === item, mayLoad(load) {
                let durationSeconds = CMTimeGetSeconds(duration)
                if durationSeconds.isFinite {
                    self.durationMs = Int64(durationSeconds * 1000)
                }
            }
        }

        observePlayerPosition()
    }

    private func observePlayerPosition() {
        removePlayerObservers()
        guard let selectedPlayer = player, let item = playerItem else { return }
        // Fence callbacks queued before the seek and callbacks queued before it settled.
        positionObserverRevision += 1
        let revision = positionObserverRevision
        let interval = CMTime(seconds: 0.1, preferredTimescale: 600)
        timeObserver = selectedPlayer.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self, weak selectedPlayer] time in
            guard let self, self.positionObserverRevision == revision, self.player === selectedPlayer else { return }
            self.observePlaybackTime(time)
        }
        let itemID = ObjectIdentifier(item)
        itemEndObserver = NotificationCenter.default.addObserver(
            forName: AVPlayerItem.didPlayToEndTimeNotification, object: item, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self, self.positionObserverRevision == revision,
                      let currentItem = self.playerItem, ObjectIdentifier(currentItem) == itemID,
                      let player = self.player else { return }
                let time = player.currentTime()
                if self.seekInFlight {
                    let seconds = CMTimeGetSeconds(time)
                    if seconds.isFinite { self.itemEndDuringSeek = seconds }
                    return
                }
                self.observePlaybackTime(time, itemEnded: true)
            }
        }
    }

    private func removePlayerObservers() {
        if let observer = timeObserver { player?.removeTimeObserver(observer) }
        if let observer = itemEndObserver { NotificationCenter.default.removeObserver(observer) }
        timeObserver = nil
        itemEndObserver = nil
    }

    private func observePlaybackTime(_ time: CMTime, itemEnded: Bool = false) {
        guard !preparingChapter, !seekInFlight, isPlaying, !hasNotifiedChapterCompletion,
              let ticket = playbackTicket, ticket.isCurrent() else { return }
        let load = chapterLoads
        let revision = seekRevision
        let seconds = CMTimeGetSeconds(time)
        guard itemEnded || seconds.isFinite else { return }
        let observedMs = seconds.isFinite ? Int64(seconds * 1000) : currentPositionMs
        if let target = lastSeekTargetMs, observedMs < target - 500, !itemEnded { return }
        lastSeekTargetMs = nil
        currentPositionMs = observedMs
        updateCurrentLocator()
        guard isPlaying, mayLoad(load), seekRevision == revision, playbackTicket === ticket else { return }

        // The terminal pause publishes the bounded end once. A live intermediate
        // chapter still publishes its position while its handoff is requested.
        if !checkChapterCompletion(itemEnded: itemEnded), isPlaying, mayLoad(load),
           seekRevision == revision, playbackTicket === ticket {
            notifyPlaybackStateChanged()
        }
    }

    /// Returns true when completion changed the active file or published the final paused state.
    @discardableResult
    private func checkChapterCompletion(itemEnded: Bool = false) -> Bool {
        guard !currentChapterClips.isEmpty, !hasNotifiedChapterCompletion,
              let chapterHref = currentChapterHref else { return false }

        // Chapters can share an audio file. Use this chapter's last clip, or the
        // item's actual end if the file runs out before that clip boundary.
        let seconds = Double(currentPositionMs) / 1000.0
        let ended = activeVisit?.ended(fileMs: currentPositionMs, itemEnded: itemEnded)
            ?? (itemEnded || NarrationClock.shared.ended(fileClips: currentFileClips.raw, seconds: seconds))
        guard ended else { return false }
        if let index = currentVisitIndex, index + 1 < chapterVisits.count {
            let next = chapterVisits[index + 1]
            chapterLoads += 1
            preparingChapter = true
            awaitingStartSeek = false
            selectVisit(index + 1)
            currentPositionMs = next.startMs
            durationMs = chapterEndInFileMs
            openAudioFile(next.file, load: chapterLoads, initialPositionMs: currentPositionMs)
            return true
        }
        return completeChapter(chapterHref)
    }

    @discardableResult
    private func completeChapter(_ chapterHref: String) -> Bool {
        hasNotifiedChapterCompletion = true
        let terminal = chapterHref == readingOrder.last
        let load = chapterLoads
        let ticket = playbackTicket
        if terminal { settleBookEnd() }
        if mayLoad(load), playbackTicket === ticket {
            onChapterAudioCompleted?(chapterHref)
        }
        return terminal
    }

    private func settleBookEnd() {
        if currentChapterClips.isEmpty {
            // A silent final spine item must not resume the previous chapter's file.
            detachCurrentAudioFile()
            currentAudioHref = nil
            pendingFileSeekMs = nil
            lastFragmentId = nil
            currentPositionMs = 0
            // A known silent chapter replaces the previous duration. Nil means it is unknown.
            durationMs = 0
        } else if let end = activeVisit?.endMs ?? chapterEndInFileMs {
            currentPositionMs = min(currentPositionMs, end)
        }
        finishedAtMs = currentPositionMs
        pause()
    }

    private func notifyPlaybackStateChanged() {
        onPlaybackStateChanged?(chapterState)

        // Update Now Playing info with current playback state
        updateNowPlayingPlayback()
    }

    /// Updates the Now Playing info media metadata (title, artwork).
    /// Called once during initialization.
    private func updateNowPlayingInfo() {
        // The shared "Chapter / Book / Author" rule; this player knows the book only.
        let labels = NowPlayingProviderKt.nowPlayingLabels(bookTitle: bookTitle, chapterTitle: nil, author: publication.metadata.authors.first?.name)
        NowPlayingInfo.shared.media = NowPlayingInfo.Media(
            title: labels.title,
            artist: labels.artist,
            artwork: coverImage
        )
    }

    /// Updates the Now Playing info playback state (elapsed time, duration, rate).
    /// Called whenever playback state changes.
    private func updateNowPlayingPlayback() {
        guard playbackTicket?.isCurrent() == true, NowPlayingOwnership.companion.shared.owns(who: .mediaOverlay) else { return }
        let chapter = chapterState
        let elapsedSeconds = Double(chapter.currentPositionMs) / 1000.0
        let durationSeconds = chapter.durationMs.map {
            Double($0) / 1000.0
        }
        let rate = isPlaying ? 1.0 : 0.0

        NowPlayingInfo.shared.playback = NowPlayingInfo.Playback(
            duration: durationSeconds,
            elapsedTime: elapsedSeconds,
            rate: rate
        )
    }

    private var lastFragmentId: String?

    func replayCurrentLocator() {
        guard playbackTicket?.isCurrent() == true, lastFragmentId != nil, !preparingChapter, !seekInFlight else { return }
        updateCurrentLocator(replaying: true)
    }

    private func updateCurrentLocator(replaying: Bool = false) {
        let currentTimeSeconds = Double(currentPositionMs) / 1000.0

        // The clip at this time in the file playing now (NarrationClock, as Android)
        let file = visitClips ?? currentFileClips
        let index = Int(NarrationClock.shared.indexAt(fileClips: file.raw, seconds: currentTimeSeconds))
        let currentClip = index >= 0 ? file.clips[index] : nil

        guard let clip = currentClip, let fragmentId = clip.fragmentId else {
            return
        }

        // A reattached reader needs the current sentence even when the player has not moved.
        guard replaying || fragmentId != lastFragmentId else {
            return
        }

        // Create a locator for the current text fragment
        // Convert RelativeURL to AnyURL using its string representation
        guard let anyUrl = AnyURL(string: clip.textHref.description) else {
            return
        }
        lastFragmentId = fragmentId
        let locator = Locator(
            href: anyUrl,
            mediaType: .html,
            locations: Locator.Locations(
                fragments: [fragmentId]
            )
        )

        // Calculate sentence duration in milliseconds
        let sentenceDurationMs = Int64((clip.endTime - clip.startTime) * 1000)

        onLocatorChanged?(locator, sentenceDurationMs)
    }


    // MARK: - Lazy Loading

    /// Builds the initial SMIL→chapter index for the current chapter and nearby chapters.
    /// Uses fast regex scanning instead of full XML parsing.
    private func buildInitialIndex(currentChapterHref: String) async {
        let normalizedCurrent = normalizeChapterHref(currentChapterHref)

        // Find current chapter index in reading order
        let currentIndex = readingOrder.firstIndex(of: normalizedCurrent) ?? 0

        // Determine which chapters we need to find SMILs for
        let startIndex = max(0, currentIndex)
        let endIndex = min(readingOrder.count, currentIndex + initialScanAhead + 1)
        let chaptersToFind = Set(readingOrder[startIndex..<endIndex])

        var remainingChapters = chaptersToFind

        // Scan SMIL files until we find all needed chapters
        for smilLink in allSmilResources {
            // Early exit if we found all needed chapters
            if remainingChapters.isEmpty {
                break
            }

            let smilHref = smilLink.href.description

            // Skip if already scanned
            if scannedSmilFiles.contains(smilHref) {
                continue
            }

            // Quick scan to find chapter reference
            if let chapterHref = await scanSmilFile(smilHref: smilHref) {
                // Register in index
                if chapterToSmilIndex[chapterHref] == nil {
                    chapterToSmilIndex[chapterHref] = []
                }
                if let relativeUrl = RelativeURL(string: smilHref) {
                    chapterToSmilIndex[chapterHref]?.append(relativeUrl)
                }

                // Check if this was one of the chapters we needed
                if remainingChapters.contains(chapterHref) {
                    remainingChapters.remove(chapterHref)
                }
            }

            scannedSmilFiles.insert(smilHref)
        }
    }

    /// Quick scans a SMIL file to extract the chapter it references.
    /// Uses regex instead of full XML parsing for speed.
    private func scanSmilFile(smilHref: String) async -> String? {
        guard let relativeHref = RelativeURL(string: smilHref),
              let resource = publication.get(relativeHref)
        else {
            return nil
        }

        do {
            let data = try await resource.read().get()
            guard let content = String(data: data, encoding: .utf8) else {
                return nil
            }

            // Use shared Kotlin quick scanner
            guard let chapterHref = quickScanner.scanForChapterHref(
                content: content,
                smilHref: smilHref
            )
            else {
                return nil
            }

            return normalizeChapterHref(chapterHref)
        } catch {
            return nil
        }
    }

    /// Gets clips for a chapter, parsing on-demand if not cached.
    private func getClipsForChapter(chapterHref: String) async -> [MediaOverlayClip] {
        let normalizedHref = normalizeChapterHref(chapterHref)

        // Check cache first
        if let cached = chapterClipsCache[normalizedHref] {
            return cached
        }

        // Parse SMIL files for this chapter
        let clips = await parseChapterSmilFiles(chapterHref: normalizedHref)

        // Cache the result
        chapterClipsCache[normalizedHref] = clips

        return clips
    }

    /// Parses all SMIL files for a specific chapter.
    private func parseChapterSmilFiles(chapterHref: String) async -> [MediaOverlayClip] {
        // First, ensure we have the index for this chapter
        if chapterToSmilIndex[chapterHref] == nil {
            // Scan all remaining SMIL files to find this chapter
            for smilLink in allSmilResources {
                let smilHref = smilLink.href.description

                if scannedSmilFiles.contains(smilHref) {
                    continue
                }

                if let foundChapter = await scanSmilFile(smilHref: smilHref) {
                    if chapterToSmilIndex[foundChapter] == nil {
                        chapterToSmilIndex[foundChapter] = []
                    }
                    if let relativeUrl = RelativeURL(string: smilHref) {
                        chapterToSmilIndex[foundChapter]?.append(relativeUrl)
                    }
                }

                scannedSmilFiles.insert(smilHref)

                // Stop if we found the chapter we're looking for
                if chapterToSmilIndex[chapterHref] != nil {
                    break
                }
            }
        }

        // Get SMIL files for this chapter
        guard let smilFiles = chapterToSmilIndex[chapterHref], !smilFiles.isEmpty else {
            return []
        }

        // Parse all SMIL files for this chapter
        var allClips: [MediaOverlayClip] = []
        for smilHref in smilFiles {
            do {
                let clips = try await parseSmilFile(smilHref: smilHref)
                allClips.append(contentsOf: clips)
            } catch {
                // Failed to parse SMIL file - continue with others
            }
        }

        // Separate files restart their clocks. Keep their SMIL order here and sort only within a file.
        return allClips
    }

    /// Prefetches the next chapter's clips in the background.
    private func prefetchNextChapter(currentChapterHref: String) {
        let normalizedCurrent = normalizeChapterHref(currentChapterHref)

        // Find next chapter in reading order
        guard let currentIndex = readingOrder.firstIndex(of: normalizedCurrent),
              currentIndex + 1 < readingOrder.count
        else {
            return
        }

        let nextChapterHref = readingOrder[currentIndex + 1]

        // Skip if already cached
        if chapterClipsCache[nextChapterHref] != nil {
            return
        }

        // Cancel any existing prefetch
        prefetchTask?.cancel()

        // Start background prefetch
        prefetchTask = Task {
            _ = await getClipsForChapter(chapterHref: nextChapterHref)
        }
    }

    /// Normalizes a chapter href for consistent comparison.
    private func normalizeChapterHref(_ href: String) -> String {
        // Use shared Kotlin normalizer
        return quickScanner.normalizeChapterHref(href: href)
    }

    // MARK: - SMIL Parsing

    private func parseSmilFile(smilHref: RelativeURL) async throws -> [MediaOverlayClip] {
        guard let resource = publication.get(smilHref) else {
            return []
        }

        let data = try await resource.read().get()
        guard let content = String(data: data, encoding: .utf8) else {
            return []
        }

        // Parse XML using shared Kotlin SMIL parser
        let rawClips = smilParser.parseClips(content: content)
        var clips: [MediaOverlayClip] = []

        for item in rawClips {
            guard let raw = item as? SmilClip else {
                continue
            }
            guard let textUrl = RelativeURL(string: raw.textSrc),
                  let resolvedTextUrl = smilHref.resolve(textUrl)
            else {
                continue
            }
            let fragmentId = resolvedTextUrl.fragment

            guard let audioUrl = RelativeURL(string: raw.audioSrc),
                  let resolvedAudioUrl = smilHref.resolve(audioUrl)?.removingFragment()
            else {
                continue
            }

            clips.append(
                MediaOverlayClip(
                    textHref: resolvedTextUrl.removingFragment(),
                    fragmentId: fragmentId,
                    audioHref: resolvedAudioUrl,
                    startTime: raw.clipBegin,
                    endTime: raw.clipEnd,
                    raw: raw
                )
            )
        }

        return clips
    }
}
