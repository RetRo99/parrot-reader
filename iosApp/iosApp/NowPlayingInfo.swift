import AVFoundation
import Foundation
import MediaPlayer
import UIKit
import ComposeApp

/// Manages the iOS Now Playing info center and remote command center.
/// Provides lock screen / Control Center playback controls and metadata display.
class NowPlayingInfo {

    static let shared = NowPlayingInfo()

    struct Media {
        let title: String
        let artist: String
        let artwork: UIImage?
    }

    struct Playback {
        let duration: Double?
        let elapsedTime: Double
        let rate: Double
        /// Audiobook track, from 0; nil for read aloud.
        var chapterIndex: Int? = nil
        var chapterCount: Int? = nil
    }

    var media: Media?
    var playback: Playback?

    private var hasRegisteredRemoteCommands = false

    private init() {
    }

    /// Callbacks invoked when the user interacts with lock screen / Control Center controls.
    var onPlay: (() -> Void)?
    var onPause: (() -> Void)?
    var onSkipForward: (() -> Void)?
    var onSkipBackward: (() -> Void)?
    var onNextChapter: (() -> Void)?
    var onPreviousChapter: (() -> Void)?
    /// A headset or Bluetooth Stop; nil leaves the command off (read aloud sets it, QA-BUG-1201).
    var onStop: (() -> Void)?
    /// The lock screen's scrubber, in seconds; nil leaves it off (read aloud sets it, RA-20).
    var onChangePosition: ((Double) -> Void)?

    func setMedia(_ media: Media, artwork: UIImage? = nil) {
        self.media = Media(
            title: media.title,
            artist: media.artist,
            artwork: artwork ?? media.artwork
        )
        updateNowPlayingInfoCenter()
        registerRemoteCommandsIfNeeded()
    }

    func setPlayback(_ playback: Playback) {
        self.playback = playback
        updateNowPlayingInfoCenter()
    }

    func clear() {
        media = nil
        playback = nil
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
        unregisterRemoteCommands()
    }

    // MARK: - Private

    private func updateNowPlayingInfoCenter() {
        var info: [String: Any] = [:]

        if let media = media {
            info[MPMediaItemPropertyTitle] = media.title
            info[MPMediaItemPropertyArtist] = media.artist
            if let artwork = media.artwork {
                info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: artwork.size) { _ in
                    artwork
                }
            }
            info[MPNowPlayingInfoPropertyMediaType] = MPNowPlayingInfoMediaType.audio.rawValue
        }

        if let playback = playback {
            if let duration = playback.duration, duration > 0 {
                info[MPMediaItemPropertyPlaybackDuration] = duration
            }
            info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = playback.elapsedTime
            info[MPNowPlayingInfoPropertyPlaybackRate] = playback.rate
            if let index = playback.chapterIndex, let count = playback.chapterCount, count > 0 {
                info[MPNowPlayingInfoPropertyChapterNumber] = index
                info[MPNowPlayingInfoPropertyChapterCount] = count
            }
        }

        MPNowPlayingInfoCenter.default().nowPlayingInfo = info.isEmpty ? nil : info
        MPRemoteCommandCenter.shared().changePlaybackPositionCommand.isEnabled = hasRegisteredRemoteCommands && onChangePosition != nil
        MPRemoteCommandCenter.shared().stopCommand.isEnabled = hasRegisteredRemoteCommands && onStop != nil
    }

    private func registerRemoteCommandsIfNeeded() {
        guard !hasRegisteredRemoteCommands else {
            return
        }
        hasRegisteredRemoteCommands = true

        let commandCenter = MPRemoteCommandCenter.shared()

        commandCenter.playCommand.isEnabled = true
        commandCenter.playCommand.addTarget { [weak self] _ in
            self?.onPlay?()
            return .success
        }

        commandCenter.pauseCommand.isEnabled = true
        commandCenter.pauseCommand.addTarget { [weak self] _ in
            self?.onPause?()
            return .success
        }

        commandCenter.skipForwardCommand.isEnabled = true
        commandCenter.skipForwardCommand.preferredIntervals = [NSNumber(value: Double(PlaybackSkip.shared.MS) / 1000)]
        commandCenter.skipForwardCommand.addTarget { [weak self] _ in
            self?.onSkipForward?()
            return .success
        }

        commandCenter.skipBackwardCommand.isEnabled = true
        commandCenter.skipBackwardCommand.preferredIntervals = [NSNumber(value: Double(PlaybackSkip.shared.MS) / 1000)]
        commandCenter.skipBackwardCommand.addTarget { [weak self] _ in
            self?.onSkipBackward?()
            return .success
        }

        commandCenter.nextTrackCommand.isEnabled = true
        commandCenter.nextTrackCommand.addTarget { [weak self] _ in
            self?.onNextChapter?()
            return .success
        }

        commandCenter.previousTrackCommand.isEnabled = true
        commandCenter.previousTrackCommand.addTarget { [weak self] _ in
            self?.onPreviousChapter?()
            return .success
        }

        commandCenter.stopCommand.isEnabled = onStop != nil
        commandCenter.stopCommand.addTarget { [weak self] _ in
            guard let stop = self?.onStop else { return .commandFailed }
            stop()
            return .success
        }

        commandCenter.changePlaybackPositionCommand.isEnabled = onChangePosition != nil
        commandCenter.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let event = event as? MPChangePlaybackPositionCommandEvent, let seek = self?.onChangePosition else {
                return .commandFailed
            }
            seek(event.positionTime)
            return .success
        }
    }

    private func unregisterRemoteCommands() {
        let commandCenter = MPRemoteCommandCenter.shared()

        commandCenter.playCommand.removeTarget(nil)
        commandCenter.pauseCommand.removeTarget(nil)
        commandCenter.skipForwardCommand.removeTarget(nil)
        commandCenter.skipBackwardCommand.removeTarget(nil)
        commandCenter.nextTrackCommand.removeTarget(nil)
        commandCenter.previousTrackCommand.removeTarget(nil)
        commandCenter.changePlaybackPositionCommand.removeTarget(nil)
        commandCenter.stopCommand.removeTarget(nil)

        commandCenter.playCommand.isEnabled = false
        commandCenter.pauseCommand.isEnabled = false
        commandCenter.skipForwardCommand.isEnabled = false
        commandCenter.skipBackwardCommand.isEnabled = false
        commandCenter.nextTrackCommand.isEnabled = false
        commandCenter.previousTrackCommand.isEnabled = false
        commandCenter.changePlaybackPositionCommand.isEnabled = false
        commandCenter.stopCommand.isEnabled = false

        hasRegisteredRemoteCommands = false
    }
}

/// The audiobook player's lock screen (Kotlin: AudiobookNowPlaying), on the shared NowPlayingInfo.
final class AudiobookNowPlayingBridge: AudiobookNowPlaying {
    /// The lock screen draws covers small; a full-size one only costs memory.
    static let artworkMaxSidePx = 600

    func show(title: String, author: String?, commands: AudiobookRemoteCommands) {
        // Without the playback category iOS keeps the default one: no lock screen player, and the
        // silent switch mutes the book.
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .spokenAudio)
        try? session.setActive(true)
        let nowPlaying = NowPlayingInfo.shared
        nowPlaying.onPlay = { commands.play() }
        nowPlaying.onPause = { commands.pause() }
        nowPlaying.onSkipForward = { commands.skipForward() }
        nowPlaying.onSkipBackward = { commands.skipBackward() }
        nowPlaying.onNextChapter = { commands.nextTrack() }
        nowPlaying.onPreviousChapter = { commands.previousTrack() }
        nowPlaying.onChangePosition = nil
        nowPlaying.onStop = nil
        nowPlaying.setMedia(NowPlayingInfo.Media(title: title, artist: author ?? "", artwork: nil))
    }

    func showArtwork(png: Data) {
        // Never the full image: no artwork when it cannot be made small.
        guard let small = ReadiumEpubMetadataBridge.downsampledPng(png, maxSidePx: Self.artworkMaxSidePx),
              let image = UIImage(data: small), let media = NowPlayingInfo.shared.media else { return }
        NowPlayingInfo.shared.setMedia(media, artwork: image)
    }

    func update(durationSeconds: Double, elapsedSeconds: Double, rate: Double, trackIndex: Int32, trackCount: Int32) {
        NowPlayingInfo.shared.setPlayback(
            NowPlayingInfo.Playback(
                duration: durationSeconds, elapsedTime: elapsedSeconds, rate: rate,
                chapterIndex: Int(trackIndex), chapterCount: Int(trackCount)
            )
        )
    }

    func clear() {
        NowPlayingInfo.shared.clear()
    }
}

/// Read aloud's lock screen (Kotlin: ReadAloudNowPlaying), on the shared NowPlayingInfo.
/// Skip and next/previous track all mean next/previous sentence, as on Android.
final class ReadAloudNowPlayingBridge: ReadAloudNowPlaying {
    func show(title: String, artist: String, commands: ReadAloudRemoteCommands) {
        let nowPlaying = NowPlayingInfo.shared
        nowPlaying.onPlay = { commands.play() }
        nowPlaying.onPause = { commands.pause() }
        nowPlaying.onSkipForward = { commands.skipForward() }
        nowPlaying.onSkipBackward = { commands.skipBackward() }
        nowPlaying.onNextChapter = { commands.nextTrack() }
        nowPlaying.onPreviousChapter = { commands.previousTrack() }
        // A place in the chapter: the engine seeks to the sentence holding it (RA-20).
        nowPlaying.onChangePosition = { seconds in commands.seekTo(positionSeconds: seconds) }
        nowPlaying.onStop = { commands.requestStop() }
        nowPlaying.setMedia(NowPlayingInfo.Media(title: title, artist: artist, artwork: nil))
    }

    func showArtwork(image: Data) {
        // Never the full image: no artwork when it cannot be made small.
        guard let small = ReadiumEpubMetadataBridge.downsampledPng(image, maxSidePx: AudiobookNowPlayingBridge.artworkMaxSidePx),
              let picture = UIImage(data: small), let media = NowPlayingInfo.shared.media else { return }
        NowPlayingInfo.shared.setMedia(media, artwork: picture)
    }

    func update(durationSeconds: Double, elapsedSeconds: Double, rate: Double) {
        NowPlayingInfo.shared.setPlayback(
            NowPlayingInfo.Playback(duration: durationSeconds, elapsedTime: elapsedSeconds, rate: rate)
        )
    }

    func clear() {
        NowPlayingInfo.shared.clear()
    }
}
