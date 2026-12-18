// Runs the Swift bridge's link delegate against small navigator/publication stubs, outside UIKit.
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const source = readFileSync(new URL("../iosApp/ReadiumEpubReaderBridge.swift", import.meta.url), "utf8");
const delegate = source.slice(source.indexOf("    func navigator(_ navigator: any VisualNavigator, shouldNavigateToLink"), source.indexOf("    func navigator(_ navigator: any Navigator, locationDidChange"));
const linkReturn = source.slice(source.indexOf("    private final class LinkReturn {"), source.indexOf("    // Cached table of contents"));
const carriesOrigin = delegate.includes("onLinkJumpCallback?(positionLocator(from:");
const fixture = `
import Foundation

struct AnyURL: Equatable {
    let string: String
    var fragment: String? { string.split(separator: "#", maxSplits: 1).dropFirst().first.map(String.init) }
    func removingFragment() -> Self { .init(string: String(string.split(separator: "#", maxSplits: 1)[0])) }
    func isEquivalentTo(_ other: Self) -> Bool { self == other }
}
struct Locator {
    struct Locations {
        var fragments: [String] = []
        var progression: Double?
        var position: Int?
    }
    let href: AnyURL
    let mediaType: String
    var title: String?
    var locations: Locations
}
struct Link {
    let href: AnyURL
    var mediaType: String? = "application/xhtml+xml"
    var title: String? = nil
    func url() -> AnyURL { href }
}
struct Publication {
    let readingOrder: [Link]
    let resources: [Link]
    func linkWithHREF(_ url: AnyURL) -> Link? { (readingOrder + resources).first { $0.href == url } }
}
extension Array where Element == Link {
    func firstWithHREF(_ file: AnyURL) -> Link? { first { $0.href == file } }
}
protocol Navigator {}
protocol VisualNavigator: Navigator {}
final class EPUBNavigatorViewController: VisualNavigator {
    var currentLocation: Locator?
    struct Viewport { let readingOrder: [AnyURL] }
    var viewport: Viewport?
    var go: (() -> Bool)?
    func go(to link: Link) async -> Bool { go?() ?? false }
}

@MainActor final class Bridge {
    var onLinkJumpCallback: (${carriesOrigin ? "(Locator)" : "()"} -> Void)?
    var returnedOrigin: Locator?
    var linkStartedAt: Date?
    var lastLocationHref: AnyURL?
    var lastReportedLocation: Locator?
    private var pendingLinkReturn: LinkReturn?
    var events: [String] = []
    var landAction: ((Locator) -> Void)?
    var linkTask: Task<Void, Never>?
    var jumpTask: Task<Void, Never>?
    var restoreTask: Task<Void, Never>?
    var publication: Publication?
    var navigatorViewController: EPUBNavigatorViewController?
    func positionLocator(from locator: Locator) -> Locator { locator }
    func markReaderMove() {}
    func land(on locator: Locator) async { landAction?(locator) }
    func reportPosition(_ locator: Locator, from navigator: any Navigator) {
        lastReportedLocation = locator
        events.append("position")
    }
    func visible(_ locator: Locator, in navigator: any Navigator) {
        receiveLinkPosition(locator, from: navigator)
    }
${linkReturn}
${delegate}
}

@MainActor func check() async {
    let chapter = Link(href: AnyURL(string: "chapter.xhtml"))
    let notes = Link(href: AnyURL(string: "non-spine.xhtml"))
    let nextChapter = Link(href: AnyURL(string: "next.xhtml"))
    let facingPage = Link(href: AnyURL(string: "facing.xhtml"))
    let anchor = Link(href: AnyURL(string: "chapter.xhtml#section"))
    let bridge = Bridge()
    let navigator = EPUBNavigatorViewController()
    let origin = Locator(href: chapter.href, mediaType: chapter.mediaType!, locations: .init(progression: 0.2))
    let sameFileDestination = Locator(href: chapter.href, mediaType: chapter.mediaType!, locations: .init(progression: 0.6))
    let nextFileDestination = Locator(href: nextChapter.href, mediaType: chapter.mediaType!, locations: .init(progression: 0))
    navigator.currentLocation = origin
    bridge.lastReportedLocation = origin
    bridge.navigatorViewController = navigator
    bridge.publication = Publication(readingOrder: [chapter, nextChapter, facingPage], resources: [notes])
    bridge.onLinkJumpCallback = { ${carriesOrigin ? "origin in bridge.returnedOrigin = origin" : ""}
        bridge.events.append("return")
    }

    precondition(bridge.navigator(navigator, shouldNavigateToLink: notes))
    precondition(bridge.events.isEmpty, "A non-spine XHTML link cannot leave a return point")

    navigator.go = { false }
    precondition(!bridge.navigator(navigator, shouldNavigateToLink: anchor))
    await bridge.linkTask?.value
    precondition(bridge.events.isEmpty, "A refused internal link cannot leave a return point")

    navigator.go = {
        bridge.navigator(navigator, didJumpTo: sameFileDestination)
        bridge.visible(origin, in: navigator)
        return true
    }
    precondition(!bridge.navigator(navigator, shouldNavigateToLink: anchor))
    await bridge.linkTask?.value
    precondition(bridge.events == ["position"], "An accepted link to the same visible place leaves no return point")
    bridge.events.removeAll()

    navigator.go = {
        bridge.visible(sameFileDestination, in: navigator)
        bridge.navigator(navigator, didJumpTo: sameFileDestination)
        return true
    }
    precondition(!bridge.navigator(navigator, shouldNavigateToLink: anchor))
    await bridge.linkTask?.value
    precondition(bridge.events == ["return", "position"], "Return must precede the new position")

    bridge.lastReportedLocation = origin
    bridge.events.removeAll()
    bridge.landAction = { _ in
        bridge.navigator(navigator, didJumpTo: nextFileDestination)
        bridge.visible(nextFileDestination, in: navigator)
    }
    precondition(!bridge.navigator(navigator, shouldNavigateToLink: nextChapter))
    await bridge.linkTask?.value
    precondition(bridge.events == ["return", "position"], "Cross-file acceptance also keeps its origin")

    if CommandLine.arguments.contains("--origin-only") {
        bridge.lastReportedLocation = origin
        bridge.events.removeAll()
        navigator.go = {
            // A later state update must not replace the origin captured at activation.
            bridge.lastReportedLocation = nextFileDestination
            bridge.navigator(navigator, didJumpTo: sameFileDestination)
            bridge.visible(sameFileDestination, in: navigator)
            return true
        }
        precondition(!bridge.navigator(navigator, shouldNavigateToLink: anchor))
        await bridge.linkTask?.value
        precondition(bridge.returnedOrigin?.href == origin.href &&
                     bridge.returnedOrigin?.locations.progression == origin.locations.progression,
                     "The callback must carry the captured origin despite a later state change")
        return
    }

    bridge.lastReportedLocation = origin
    bridge.events.removeAll()
    bridge.landAction = { _ in
        let target = Locator(href: facingPage.href, mediaType: facingPage.mediaType!, locations: .init())
        bridge.navigator(navigator, didJumpTo: target)
        navigator.viewport = .init(readingOrder: [nextChapter.href, facingPage.href])
        bridge.visible(nextFileDestination, in: navigator)
    }
    precondition(!bridge.navigator(navigator, shouldNavigateToLink: facingPage))
    await bridge.linkTask?.value
    precondition(bridge.events == ["return", "position"], "A moved spread can report the page facing the link target")
}
await check()
`;

const dir = mkdtempSync(join(tmpdir(), "parrot-ios-link-check-"));
try {
    const script = join(dir, "check.swift");
    writeFileSync(script, fixture);
    execFileSync("swift", ["-module-cache-path", join(dir, "cache"), script, ...process.argv.slice(2)], { stdio: "inherit" });
    console.log("iPhone link delegate check passed");
} finally {
    rmSync(dir, { recursive: true, force: true });
}
