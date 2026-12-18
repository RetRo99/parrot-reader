import Foundation
import ImageIO
import UniformTypeIdentifiers
import SwiftUI
import WidgetKit
import ComposeApp

/// Writes the "Continue reading" widget's snapshot and a small cover to the App Group whenever
/// the shared code (ContinueReadingWidgetBridge) sends one, then reloads the widget.
enum ContinueReadingWidgetWriter {
    private struct Request {
        let bookUuid: String?
        let title: String?
        let percent: Int
        let detail: String?
        let url: String?
        let coverUrl: String?
        let theme: String
    }

    // All on `queue`.
    private static let queue = DispatchQueue(label: "com.retro99.parrot.widget-writer")
    private static var lastCoverSource: String?
    private static var latest: Request?
    /// The remote cover asked for last; it is asked for once per book, so a failing server is not asked on every save.
    private static var requestedRemoteCover: String?

    static func start() {
        ContinueReadingWidgetBridge.shared.start { snapshot in
            let request = Request(
                bookUuid: snapshot.bookUuid, title: snapshot.title, percent: Int(snapshot.percent),
                detail: snapshot.detail, url: snapshot.url, coverUrl: snapshot.coverUrl, theme: snapshot.theme
            )
            queue.async { write(request, coverChanged: false) }
        }
    }

    private static func write(_ request: Request, coverChanged: Bool) {
        latest = request
        guard let snapshotURL = ContinueReadingWidgetStore.snapshotURL, let coverURL = ContinueReadingWidgetStore.coverURL else {
            NSLog("ContinueReadingWidget: no App Group container")
            return
        }
        var hasCover = false
        var coverChanged = coverChanged
        if let coverUrl = request.coverUrl, request.bookUuid != nil {
            // Progress saves come often; the cover is read again only when the book changes.
            if coverUrl == lastCoverSource, FileManager.default.fileExists(atPath: coverURL.path) {
                hasCover = true
            } else if let source = coverSourceURL(coverUrl), source.isFileURL {
                if let data = (try? Data(contentsOf: source)).flatMap(downsampledCover) {
                    hasCover = (try? data.write(to: coverURL, options: .atomic)) != nil
                    lastCoverSource = hasCover ? coverUrl : nil
                    coverChanged = hasCover
                } else {
                    NSLog("ContinueReadingWidget: cover not readable from %@", coverUrl)
                }
            } else if let source = coverSourceURL(coverUrl), requestedRemoteCover != coverUrl {
                requestedRemoteCover = coverUrl
                fetchRemoteCover(source, as: coverUrl)
            }
        }
        let snapshot = ContinueReadingWidgetSnapshot(
            bookUuid: request.bookUuid, title: request.title, percent: request.percent, detail: request.detail,
            url: request.url, hasCover: hasCover, theme: request.theme
        )
        let encoder = JSONEncoder()
        // Sorted, so an unchanged snapshot encodes to the same bytes (key order is random otherwise).
        encoder.outputFormatting = .sortedKeys
        guard let data = try? encoder.encode(snapshot) else { return }
        // The JSON alone does not show a new cover file, which also needs the widget reloaded.
        if !coverChanged, (try? Data(contentsOf: snapshotURL)) == data { return }
        do {
            try data.write(to: snapshotURL, options: .atomic)
        } catch {
            NSLog("ContinueReadingWidget: snapshot not written: %@", "\(error)")
            return
        }
        NSLog("ContinueReadingWidget: wrote %@ coverChanged=%@", String(decoding: data, as: UTF8.self), coverChanged ? "true" : "false")
        WidgetCenter.shared.reloadTimelines(ofKind: ContinueReadingWidgetStore.widgetKind)
        #if DEBUG
        if UserDefaults.standard.bool(forKey: "ParrotWidgetRender") {
            DispatchQueue.main.async { renderPreviews() }
        }
        #endif
    }

    /// Off the writer queue, so later snapshot writes never wait on a slow server. Through the app's
    /// image loader (ContinueReadingWidgetBridge.loadCover), which sends the server's sign-in: only the
    /// downsampled picture reaches the App Group, never a token.
    private static func fetchRemoteCover(_ source: URL, as coverUrl: String) {
        let bookUuid = latest?.bookUuid
        ContinueReadingWidgetBridge.shared.loadCover(url: source.absoluteString, bookUuid: bookUuid) { data in
            let jpeg = data.flatMap { downsampledCover($0 as Data) }
            queue.async {
                // The book may have changed while the cover loaded; its own write picks its cover.
                guard let latest, latest.coverUrl == coverUrl else { return }
                guard let jpeg, let coverURL = ContinueReadingWidgetStore.coverURL,
                      (try? jpeg.write(to: coverURL, options: .atomic)) != nil else {
                    NSLog("ContinueReadingWidget: remote cover not fetched from %@", coverUrl)
                    return
                }
                lastCoverSource = coverUrl
                write(latest, coverChanged: true)
            }
        }
    }

    private static func coverSourceURL(_ source: String) -> URL? {
        let url: URL? = source.hasPrefix("/") ? URL(fileURLWithPath: source) : URL(string: source)
        guard var url else { return nil }
        // A saved cover path names the app's container, whose folder changes when the app is updated.
        if url.isFileURL, !FileManager.default.fileExists(atPath: url.path),
           let range = url.path.range(of: #"^.*/Data/Application/[^/]+/"#, options: .regularExpression) {
            url = URL(fileURLWithPath: NSHomeDirectory() + "/" + url.path[range.upperBound...])
        }
        return url
    }

    /// The cover at most 300 px on its longer side, as JPEG.
    private static func downsampledCover(_ imageData: Data) -> Data? {
        guard let image = CGImageSourceCreateWithData(imageData as CFData, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: 300,
        ]
        guard let thumbnail = CGImageSourceCreateThumbnailAtIndex(image, 0, options as CFDictionary) else { return nil }
        let out = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(out, UTType.jpeg.identifier as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(destination, thumbnail, [kCGImageDestinationLossyCompressionQuality: 0.85] as CFDictionary)
        return CGImageDestinationFinalize(destination) ? out as Data : nil
    }

    #if DEBUG
    /// `-ParrotWidgetRender YES`: draws the widget from what the extension's provider reads from the
    /// App Group (ContinueReadingEntry.current()), small and medium in light and dark, to
    /// Documents/widget-previews/<empty|book>-<family>-<light|dark>-<app theme>.png.
    @MainActor
    private static func renderPreviews() {
        let dir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("widget-previews")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let entry = ContinueReadingEntry.current()
        let state = entry.snapshot.bookUuid == nil ? "empty" : "book"
        let theme = entry.snapshot.theme ?? "system"
        let families: [(String, WidgetFamily, CGSize)] = [
            ("small", .systemSmall, CGSize(width: 170, height: 170)),
            ("medium", .systemMedium, CGSize(width: 364, height: 170)),
        ]
        for (familyName, family, size) in families {
            for (schemeName, scheme) in [("light", ColorScheme.light), ("dark", ColorScheme.dark)] {
                let view = ContinueReadingWidgetView(snapshot: entry.snapshot, cover: entry.cover, family: family)
                    .padding(16)
                    .frame(width: size.width, height: size.height)
                    .background(ContinueReadingWidgetView.background(ContinueReadingWidgetMode(theme: entry.snapshot.theme, colorScheme: scheme)))
                    .clipShape(RoundedRectangle(cornerRadius: 22))
                    .containerShape(RoundedRectangle(cornerRadius: 22))
                    .environment(\.colorScheme, scheme)
                let renderer = ImageRenderer(content: view)
                renderer.scale = 3
                if let png = renderer.uiImage?.pngData() {
                    try? png.write(to: dir.appendingPathComponent("\(state)-\(familyName)-\(schemeName)-\(theme).png"))
                }
            }
        }
        NSLog("ContinueReadingWidget: previews of %@ (%@) in %@", state, theme, dir.path)
    }
    #endif
}
