import Foundation
import UIKit
import WidgetKit

/// The snapshot the app writes to the App Group for the "Continue reading" widget
/// (ContinueReadingWidgetWriter.swift); the widget never opens the app's database.
/// Compiled into both the app and the widget extension.
struct ContinueReadingWidgetSnapshot: Codable, Equatable {
    /// Nil for the empty state.
    var bookUuid: String?
    var title: String?
    var percent: Int
    var detail: String?
    var url: String?
    var hasCover: Bool
    /// The app's Ember mode: "night", "day", "eink", or "system" (nil in older files) to follow the system.
    var theme: String?

    static let empty = ContinueReadingWidgetSnapshot(bookUuid: nil, title: nil, percent: 0, detail: nil, url: nil, hasCover: false, theme: nil)
}

struct ContinueReadingEntry: TimelineEntry {
    let date: Date
    let snapshot: ContinueReadingWidgetSnapshot
    let cover: UIImage?

    /// What the widget shows now, read from the App Group files: the provider's timeline and the app's debug previews.
    static func current() -> ContinueReadingEntry {
        let snapshot = ContinueReadingWidgetStore.load()
        let cover = ContinueReadingWidgetStore.loadCoverData(for: snapshot).flatMap(UIImage.init(data:))
        return ContinueReadingEntry(date: Date(), snapshot: snapshot, cover: cover)
    }
}

enum ContinueReadingWidgetStore {
    static let widgetKind = "ContinueReadingWidget"

    /// `group.com.retro99.parrot$(TEAM_ID)`, from the `ParrotAppGroup` key in each target's Info.plist.
    static var container: URL? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "ParrotAppGroup") as? String else { return nil }
        return FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)
    }

    static var snapshotURL: URL? { container?.appendingPathComponent("continue-reading.json") }
    static var coverURL: URL? { container?.appendingPathComponent("continue-reading-cover.jpg") }

    static func load() -> ContinueReadingWidgetSnapshot {
        guard let url = snapshotURL, let data = try? Data(contentsOf: url),
              let snapshot = try? JSONDecoder().decode(ContinueReadingWidgetSnapshot.self, from: data) else { return .empty }
        return snapshot
    }

    static func loadCoverData(for snapshot: ContinueReadingWidgetSnapshot) -> Data? {
        guard snapshot.hasCover, let url = coverURL else { return nil }
        return try? Data(contentsOf: url)
    }
}
