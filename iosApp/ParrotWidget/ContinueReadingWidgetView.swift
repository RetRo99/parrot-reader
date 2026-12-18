import SwiftUI
import WidgetKit

/// The widget's look, Android's ContinueReadingWidget in SwiftUI: label, cover, title,
/// progress bar and "42% read · 3-day streak", in Ember's Night, Day or E-ink colours (EmberTokens.kt).
/// Compiled into both the app (debug previews) and the widget extension.
struct ContinueReadingWidgetView: View {
    let snapshot: ContinueReadingWidgetSnapshot
    let cover: UIImage?
    let family: WidgetFamily
    @Environment(\.colorScheme) private var colorScheme

    private var mode: ContinueReadingWidgetMode { ContinueReadingWidgetMode(theme: snapshot.theme, colorScheme: colorScheme) }
    private var ink: Color { mode.pick(night: 0xF2E8DA, day: 0x221A13, eink: 0x000000) }
    private var ink2: Color { mode.pick(night: 0xB3A594, day: 0x5E5145, eink: 0x222222) }
    private var accent: Color { mode.pick(night: 0xD98A4E, day: 0xA9561F, eink: 0x000000) }
    private var track: Color { mode.pick(night: 0x3A2E23, day: 0xEADFCF, eink: 0xFFFFFF) }

    /// The widget's background; E-ink also gets Android's black border.
    @ViewBuilder static func background(_ mode: ContinueReadingWidgetMode) -> some View {
        let fill = mode.pick(night: 0x16110D, day: 0xF7F1E8, eink: 0xFFFFFF)
        if mode == .eink {
            ContainerRelativeShape().fill(fill).overlay(ContainerRelativeShape().strokeBorder(Color.black, lineWidth: 2))
        } else {
            fill
        }
    }

    var body: some View {
        if family == .systemSmall {
            VStack(alignment: .leading, spacing: 6) {
                coverView.frame(width: 40, height: 60)
                text
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        } else {
            HStack(alignment: .center, spacing: 12) {
                coverView.frame(width: 56, height: 84)
                text
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        }
    }

    private var isEmpty: Bool { snapshot.bookUuid == nil }

    @ViewBuilder private var coverView: some View {
        if let cover, !isEmpty {
            Image(uiImage: cover).resizable().aspectRatio(contentMode: .fill)
                .clipShape(RoundedRectangle(cornerRadius: 4))
        } else {
            RoundedRectangle(cornerRadius: 4).fill(track)
                .overlay(Image(systemName: "book.closed").foregroundStyle(ink2))
        }
    }

    private var text: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("Continue reading").font(.system(size: 12)).foregroundStyle(ink2).lineLimit(1)
            Text(isEmpty ? "Open a book in Parrot and it will appear here" : (snapshot.title ?? ""))
                .font(.system(size: family == .systemSmall ? 14 : 16, weight: .semibold))
                .foregroundStyle(ink)
                .lineLimit(2)
            if !isEmpty {
                // Drawn, not ProgressView: the debug previews' ImageRenderer cannot draw ProgressView.
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        // E-ink's track is white on white, so it is outlined.
                        Capsule().fill(track).overlay(Capsule().stroke(mode == .eink ? Color.black : Color.clear, lineWidth: 1))
                        Capsule().fill(accent).frame(width: geo.size.width * CGFloat(snapshot.percent) / 100)
                    }
                }
                .frame(height: 6)
                .padding(.top, 6)
            }
            if let detail = snapshot.detail {
                Text(detail).font(.system(size: 12)).foregroundStyle(ink2).lineLimit(1).padding(.top, 4)
            }
        }
    }
}

/// The app's theme from the snapshot; only "system" (or none) follows the system colour scheme.
enum ContinueReadingWidgetMode {
    case night, day, eink

    init(theme: String?, colorScheme: ColorScheme) {
        switch theme {
        case "night": self = .night
        case "day": self = .day
        case "eink": self = .eink
        default: self = colorScheme == .dark ? .night : .day
        }
    }

    func pick(night: UInt32, day: UInt32, eink: UInt32) -> Color {
        Color(hex: self == .night ? night : self == .day ? day : eink)
    }
}

private extension Color {
    init(hex: UInt32) {
        self.init(red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
    }
}
