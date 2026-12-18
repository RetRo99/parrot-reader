import SwiftUI
import WidgetKit

/// The app reloads this widget's timeline whenever it writes a new snapshot, so one entry is enough.
struct ContinueReadingProvider: TimelineProvider {
    func placeholder(in context: Context) -> ContinueReadingEntry {
        ContinueReadingEntry(date: Date(), snapshot: .empty, cover: nil)
    }

    func getSnapshot(in context: Context, completion: @escaping (ContinueReadingEntry) -> Void) {
        completion(ContinueReadingEntry.current())
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ContinueReadingEntry>) -> Void) {
        completion(Timeline(entries: [ContinueReadingEntry.current()], policy: .never))
    }
}

struct ContinueReadingWidgetEntryView: View {
    let entry: ContinueReadingEntry
    @Environment(\.widgetFamily) private var family

    var body: some View {
        ContinueReadingWidgetView(snapshot: entry.snapshot, cover: entry.cover, family: family)
            // No URL in the empty state: a tap then opens the app as it is.
            .widgetURL(entry.snapshot.url.flatMap(URL.init(string:)))
            .modifier(WidgetBackground(theme: entry.snapshot.theme))
    }
}

private struct WidgetBackground: ViewModifier {
    let theme: String?
    @Environment(\.colorScheme) private var colorScheme
    func body(content: Content) -> some View {
        content.containerBackground(for: .widget) {
            ContinueReadingWidgetView.background(ContinueReadingWidgetMode(theme: theme, colorScheme: colorScheme))
        }
    }
}

struct ContinueReadingWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: ContinueReadingWidgetStore.widgetKind, provider: ContinueReadingProvider()) { entry in
            ContinueReadingWidgetEntryView(entry: entry)
        }
        .configurationDisplayName("Continue reading")
        .description("The book you are reading, with your progress and streak")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

@main
struct ParrotWidgetBundle: WidgetBundle {
    var body: some Widget {
        ContinueReadingWidget()
    }
}
