import Foundation
import SafariServices
import UIKit
import UIKit.UIGestureRecognizerSubclass
import WebKit
import CoreText
import ComposeApp
import ReadiumShared
import ReadiumStreamer
import ReadiumNavigator
import ReadiumAdapterGCDWebServer
import SwiftSoup

/// A chapter's bytes with its own text direction put on its content (QA-BUG-0174). Readium's
/// ReadiumCSS removes the `dir` of html and body and writes the whole book's direction, so a Hebrew
/// chapter in an English book came out left to right: the shared Kotlin rule reads the chapter before
/// Readium does. The chapter is read in its own encoding (byte order mark, else the XML declaration,
/// `chapterEncoding`); one it cannot read comes back as it was. Readium reads UTF-8 only (a UTF-16
/// chapter stays blank without this), so a chapter in another encoding goes on as UTF-8 and says so.
private func chapterWithOwnDirection(_ data: Data) -> Data {
    let head = KotlinByteArray(size: Int32(min(data.count, 200)))
    for (index, byte) in data.prefix(200).enumerated() { head.set(index: Int32(index), value: Int8(bitPattern: byte)) }
    guard let encoding = ChapterEncodingKt.chapterEncoding(head: head),
          let swiftEncoding = stringEncoding(named: encoding.name) else { return data }
    let bom = Int(encoding.bomLength)
    guard let text = String(data: data.dropFirst(bom), encoding: swiftEncoding) else { return data }
    // A min-width wider than the page is capped too (QA-BUG-0725).
    let changed = EpubMinWidthCapKt.capFixedMinWidths(html: EpubChapterDirectionKt.withChapterDirection(text: text))
    if encoding.name == "utf-8" {
        return changed == text ? data : data.prefix(bom) + Data(changed.utf8)
    }
    return Data(ChapterEncodingKt.declareUtf8(text: changed).utf8)
}

/// A linked stylesheet's bytes with a fixed min-width wider than the page capped (QA-BUG-0725); as it was when it is not UTF-8.
private func cssWithCappedMinWidths(_ data: Data) -> Data {
    guard let text = String(data: data, encoding: .utf8) else { return data }
    let changed = EpubMinWidthCapKt.capFixedMinWidthsInCss(css: text)
    return changed == text ? data : Data(changed.utf8)
}

private func stringEncoding(named name: String) -> String.Encoding? {
    switch name {
    case "utf-8": return .utf8
    case "utf-16le": return .utf16LittleEndian
    case "utf-16be": return .utf16BigEndian
    case "iso-8859-1": return .isoLatin1
    case "windows-1252": return .windowsCP1252
    case "us-ascii": return .ascii
    default: return nil
    }
}

private func isChapterHref(_ href: AnyURL) -> Bool {
    let path = href.string.lowercased()
    return path.hasSuffix(".xhtml") || path.hasSuffix(".html") || path.hasSuffix(".htm")
}

/// Mirrors Readium's strict-XML extraction before its HTML-recovery fallback.
private final class SearchBoundaryXMLParser: NSObject, XMLParserDelegate {
    var text = ""
    var offsets: [String: Int] = [:]
    var hasXhtmlBody = false
    private var bodyDepth = 0
    func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?, qualifiedName: String?, attributes: [String: String]) {
        if elementName == "body" && namespaceURI == "http://www.w3.org/1999/xhtml" { hasXhtmlBody = true }
        if elementName.components(separatedBy: ":").last == "body" || bodyDepth > 0 { bodyDepth += 1 }
        if bodyDepth > 0, let id = attributes["id"] ?? attributes["xml:id"] { offsets[id] = text.utf16.count }
    }
    func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?, qualifiedName: String?) {
        if bodyDepth > 0 { bodyDepth -= 1 }
    }
    func parser(_ parser: XMLParser, foundCharacters string: String) {
        if bodyDepth > 0 { text += string }
    }
    func parser(_ parser: XMLParser, foundCDATA CDATABlock: Data) {
        if bodyDepth > 0 { text += String(decoding: CDATABlock, as: UTF8.self) }
    }
}

/// Available highlight styles for ReadAloud text highlighting.
enum HighlightStyle {
    /// Background highlight only
    case highlight
    /// Background highlight with underline
    case highlightUnderline
    /// Underline only (no background highlight)
    case underline
}

/// Keeps the native navigator sized to its Compose interop container.
class ReaderContainerViewController: UIViewController {
    private let childController: UIViewController

    init(childController: UIViewController) {
        self.childController = childController
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()

        // Add child view controller using proper containment API
        addChild(childController)
        view.addSubview(childController.view)
        childController.didMove(toParent: self)

        childController.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        childController.view.frame = view.bounds

        // Ensure content doesn't extend beyond bounds
        view.clipsToBounds = true
        childController.view.clipsToBounds = true
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()

        // The web view can push the interop layout wider than the window. The cap
        // follows the current window so rotation and split view can resize the reader.
        let windowWidth = view.window?.bounds.width ?? UIScreen.main.bounds.width
        var targetFrame = view.bounds
        if windowWidth > 0 {
            targetFrame.size.width = min(targetFrame.width, windowWidth)
        }

        if childController.view.frame != targetFrame {
            childController.view.frame = targetFrame
        }
    }
}

/// A spread's content controller owns this receiver, so its callback must capture the reader weakly.
@MainActor
private final class ReaderSentenceTapMessageHandler: NSObject, WKScriptMessageHandler {
    private let onTap: (WKScriptMessage, String) -> Void

    init(onTap: @escaping (WKScriptMessage, String) -> Void) {
        self.onTap = onTap
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let fragmentId = message.body as? String else { return }
        // An empty ID resets the shared double-tap recognizer after a tap away from text.
        onTap(message, fragmentId)
    }

    static func fixedResourceHref(_ message: WKScriptMessage, in navigator: EPUBNavigatorViewController) -> String? {
        // Readium's fixed-layout wrapper runs the detector in the visible publication resource iframe.
        guard !message.frameInfo.isMainFrame, navigator.publication.metadata.layout == .fixed,
              let wrapperURL = message.webView?.url, let base = HTTPURL(url: wrapperURL),
              let resourceURL = message.frameInfo.request.url, let resource = HTTPURL(url: resourceURL),
              base.origin == resource.origin else { return nil }
        return navigator.viewport?.readingOrder.first { href in
            base.resolve(href)?.anyURL.removingFragment().isEquivalentTo(resource.anyURL.removingFragment()) == true
        }?.removingFragment().string
    }
}

/// Readium delegates HTTP links from EPUBs. Contact links need to reach the same
/// confirmation as PDF links before WebKit can hand them to another app.
@MainActor
private final class ReaderContactLinkMessageHandler: NSObject, WKScriptMessageHandler {
    private static let name = "ParrotContactLink"
    private static let world = WKContentWorld.world(name: name)
    private static let script = """
        window.addEventListener("click", (event) => {
            if (!event.isTrusted || event.defaultPrevented || !(event.target instanceof Element)) return;
            const href = event.target.closest("a[href], area[href]")?.getAttribute("href")?.trim();
            if (!href || !/^(mailto|tel):/i.test(href)) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            window.webkit.messageHandlers.\(name).postMessage(href);
        }, true);
        """

    private let onLink: (URL) -> Void

    private init(onLink: @escaping (URL) -> Void) {
        self.onLink = onLink
    }

    static func install(in controller: WKUserContentController, onLink: @escaping (URL) -> Void) {
        // The publication's own scripts cannot post to a handler in this world.
        controller.add(ReaderContactLinkMessageHandler(onLink: onLink), contentWorld: world, name: name)
        controller.addUserScript(WKUserScript(
            source: script, injectionTime: .atDocumentStart, forMainFrameOnly: false, in: world
        ))
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let href = message.body as? String, let url = URL(string: href),
              ReaderLinkPresentationKt.readerExternalLinkPresentation(scheme: url.scheme) == .confirmOutsideApp
        else { return }
        onLink(url)
    }
}

/// Swift implementation of the EPUB reader bridge.
/// This class wraps Readium iOS SDK and exposes it to Kotlin.
@MainActor
class ReadiumEpubReaderBridge: EpubReaderBridge {

    private var publication: Publication?
    /// Bumped by every open and close: an open that finishes after a newer one (or a close) is dropped.
    private var openGeneration = 0
    private var navigatorViewController: EPUBNavigatorViewController?
    /// Set instead of `navigatorViewController` when the publication is a PDF.
    private var pdfNavigator: PDFNavigatorViewController?
    private var currentNavigator: (any VisualNavigator)? { navigatorViewController ?? pdfNavigator }
    private var onPositionChangedCallback: ((PositionLocator) -> Void)?
    private var onSentenceTapCallback: ((String, String?) -> Void)?
    private var fixedSentenceTapScript: String?
    private let fixedSentenceTapControllers = NSHashTable<WKUserContentController>.weakObjects()
    private var onSelectionChangedCallback: ((KotlinBoolean) -> Void)?
    private var onSavedDecorationTapCallback: ((String) -> Void)?
    private var onReaderTapCallback: ((NativeReaderTap) -> Void)?
    private var onPageTouchCallback: (() -> Void)?
    private var onRecordedPageTurnCallback: (() -> Void)?
    private var onLinkJumpCallback: ((PositionLocator?) -> Void)?
    private let pageTouchObserver = PageTouchObserver()
    private var savedDecorations: [SavedDecorationLocator] = []
    /// What [savedDecorations] was last handed to Readium as.
    private var savedHighlights: [Decoration] = []
    private var savedResyncTask: Task<Void, Never>?
    /// The running list jump; a newer jump, a page turn or a touch cancels it.
    private var jumpTask: Task<Void, Never>?
    private var recordedReturnTask: Task<Void, Never>?
    /// The open's restore to the saved place; only a newer jump, a new navigator or close cancels it.
    private var restoreTask: Task<Void, Never>?
    /// The page's size at the last place Readium reported, a page touch or a move Parrot made.
    /// Leaving the reader shrinks the page (the status bar comes back) and Readium reports the
    /// place the shrunk layout shows, pages early.
    private var readingPageSize: CGSize?
    /// The page changed size with no touch or Parrot move since: its places are not saved.
    private var relayoutPending = false
    /// The resource and list last redrawn by [resyncSavedDecorations], so one Readium cannot place is redrawn once.
    private var savedResyncedKey: String?
    /// The text alignment the reader chose, by name ("START", "CENTER", ...). Readium Swift draws Center and
    /// End as Start (QA-BUG-0166): the shared page script puts them on every page it shows.
    private var textAlignName = "START"
    private var hyphenateProse = false
    /// The resource the alignment was last put on: a page turn inside it needs nothing (the page keeps itself).
    private var alignedHref: String?
    /// The running jump of a tapped link; the tap itself does not cancel it.
    private var linkTask: Task<Void, Never>?
    private var linkStartedAt: Date?
    private var lastTouchBeganAt: Date?
    /// The place Readium last reported, for a link tapped before the navigator knows its current location.
    private var lastLocationHref: AnyURL?
    private var lastReportedLocation: Locator?
    private var pendingLinkReturn: LinkReturn?

    private final class LinkReturn {
        let origin: Locator
        let file: AnyURL
        var accepted = false
        var location: Locator?
        var visibleResources: [AnyURL] = []

        init(origin: Locator, file: AnyURL) {
            self.origin = origin
            self.file = file
        }

        var changedPlace: Bool {
            guard let location else { return false }
            let shown = location.href.removingFragment()
            // A fixed spread reports its first resource even when the link targets its facing page.
            guard shown.isEquivalentTo(file) ||
                visibleResources.contains(where: { $0.removingFragment().isEquivalentTo(file) }) else { return false }
            if !origin.href.removingFragment().isEquivalentTo(shown) { return true }
            if let before = origin.locations.progression, let after = location.locations.progression {
                return abs(after - before) > 0.000_001
            }
            return origin.locations.position != location.locations.position
        }
    }

    // Cached table of contents (populated when publication is opened)
    private var tableOfContentsCache: [TocItem] = []
    private var searchTasks: [String: Task<Void, Never>] = [:]
    private var searchIterators: [String: SearchIterator] = [:]
    private var publicationHasSearchText: Bool?

    // Media overlay support
    private var mediaOverlayPlayer: MediaOverlayPlayer?
    private var pendingNarrationStart: (ticket: IosNarrationTicket, positionMs: Int64?, paused: Bool, clampToChapter: Bool, savedFile: (chapter: String, audio: String)?)?
    private var totalProgressionRestoreID: UUID?
    private var onPlaybackStateChangedCallback: ((PlaybackState) -> Void)?
    private var onAudioLocatorChangedCallback: ((AudioLocator) -> Void)?
    private var onMediaPlayerReadyCallback: (() -> Void)?
    private var onChapterAudioCompletedCallback: ((String) -> Void)?
    private var currentHighlightId: String?
    private var currentHighlightedLocator: Locator?
    private var currentChapterHref: RelativeURL?
    private var currentHighlightColor: UIColor = .yellow
    private var currentUnderlineColor: UIColor = .blue
    private var currentHighlightStyle: HighlightStyle = .highlight

    // Readium 3.x infrastructure
    private lazy var httpClient: HTTPClient = DefaultHTTPClient()
    private lazy var assetRetriever = AssetRetriever(httpClient: httpClient)
    private lazy var httpServer: HTTPServer = GCDHTTPServer(assetRetriever: assetRetriever)
    private lazy var publicationOpener = PublicationOpener(
        parser: DefaultPublicationParser(
            httpClient: httpClient,
            assetRetriever: assetRetriever,
            pdfFactory: DefaultPDFDocumentFactory()
        ),
        contentProtections: [],
        onCreatePublication: { manifest, container, _ in
            // Only the chapters of the reading order (not the navigation document or other XHTML),
            // and not a fixed layout book, whose pages are pictures.
            guard manifest.metadata.layout != .fixed else { return }
            // Stylesheets are read as a whole too, so a min-width in one is capped like one in a chapter.
            container = container.map { href, resource in
                href.string.lowercased().hasSuffix(".css") ? resource.map { data in cssWithCappedMinWidths(data) } : resource
            }
            let readingOrder = manifest.readingOrder.map { $0.url() }
            container = container.map { href, resource in
                isChapterHref(href) && readingOrder.contains(where: { $0.isEquivalentTo(href) })
                    // Off the main thread: the transform (decode, the direction rule, encode) took 441 ms on a 6 MB
                    // chapter, and Readium asks for the resource there.
                    ? resource.map { data in await Task.detached(priority: .userInitiated) { chapterWithOwnDirection(data) }.value }
                    : resource
            }
        }
    )

    /// The bundled reader fonts, declared to Readium so its web pages load them: a font registered
    /// with CoreText reaches only this process, not the web content's.
    private static let bundledFontDeclarations: [AnyHTMLFontFamilyDeclaration] =
        EpubReaderBridgeModelsKt.epubBundledFonts.compactMap { font in
            guard let file = ReadiumEpubReaderBridge.bundledFontFile(font.file) else { return nil }
            let min = Int(font.minWeight), max = Int(font.maxWeight)
            var faces = [CSSFontFace(
                file: file, preload: true, style: .normal,
                weight: min < max ? .variable(min...max) : .standard(.normal)
            )]
            if let bold = font.boldFile.flatMap(ReadiumEpubReaderBridge.bundledFontFile) {
                faces.append(CSSFontFace(file: bold, preload: true, style: .normal, weight: .standard(.bold)))
            }
            return AnyHTMLFontFamilyDeclaration(
                CSSFontFamilyDeclaration(fontFamily: FontFamily(rawValue: font.cssFamily), fontFaces: faces)
            )
        }

    private static func bundledFontFile(_ name: String) -> FileURL? {
        let base = (name as NSString).deletingPathExtension, ext = (name as NSString).pathExtension
        return (Bundle.main.url(forResource: base, withExtension: ext, subdirectory: "reader-fonts")
            ?? Bundle.main.url(forResource: base, withExtension: ext))?.fileURL
    }

    func openPublication(
        filePath: String,
        onSuccess: @escaping () -> Void,
        onError: @escaping (String) -> Void
    ) {
        openGeneration += 1
        fixedSentenceTapScript = nil
        fixedSentenceTapControllers.removeAllObjects()
        cancelRecordedReturnHighlight()
        totalProgressionRestoreID = nil
        discardPendingNarrationStart()
        let generation = openGeneration
        Task { @MainActor in
            do {
                // Convert file path to Foundation URL, then to Readium's FileURL
                let foundationUrl = URL(fileURLWithPath: filePath)
                guard let fileUrl = FileURL(url: foundationUrl) else {
                    onError("Invalid file path: \(filePath)")
                    return
                }

                // Retrieve the asset
                let assetResult = await assetRetriever.retrieve(url: fileUrl)
                guard case .success(let asset) = assetResult else {
                    if case .failure(let error) = assetResult {
                        onError("Failed to retrieve asset: \(error)")
                    }
                    return
                }

                // Open the publication using PublicationOpener
                let publicationResult = await publicationOpener.open(
                    asset: asset,
                    allowUserInteraction: false
                )

                switch publicationResult {
                case .success(let publication):
                    let toc = await self.tableOfContents(of: publication)
                    if self.openGeneration != generation {
                        onError("Superseded by a later open")
                        return
                    }
                    self.publication = publication
                    self.tableOfContentsCache = toc
                    onSuccess()
                case .failure(let error):
                    onError("Failed to open publication: \(error)")
                }
            }
        }
    }

    func closePublication() {
        openGeneration += 1
        fixedSentenceTapScript = nil
        fixedSentenceTapControllers.removeAllObjects()
        cancelRecordedReturnHighlight()
        totalProgressionRestoreID = nil
        discardPendingNarrationStart()
        publicationHasSearchText = nil
        jumpTask?.cancel()
        linkTask?.cancel()
        pendingLinkReturn = nil
        lastLocationHref = nil
        lastReportedLocation = nil
        alignedHref = nil
        restoreTask?.cancel()
        savedResyncTask?.cancel()
        savedHighlights = []
        savedResyncedKey = nil
        for token in Array(searchTasks.keys) { cancelSearch(token: token) }
        mediaOverlayPlayer?.release()
        mediaOverlayPlayer = nil

        // Properly clean up the navigator view controller
        // Remove it from its parent view controller and view hierarchy
        if let navigator = navigatorViewController {
            navigator.willMove(toParent: nil)
            navigator.view.removeFromSuperview()
            navigator.removeFromParent()
        }
        navigatorViewController = nil
        if let pdf = pdfNavigator {
            pdf.willMove(toParent: nil)
            pdf.view.removeFromSuperview()
            pdf.removeFromParent()
        }
        pdfNavigator = nil
        publication = nil
        tableOfContentsCache = []
    }

    func createReaderViewController(settings: EpubReaderSettings) -> Any? {
        guard let publication = self.publication else {
            return nil
        }

        if let oldNavigator = navigatorViewController {
            oldNavigator.willMove(toParent: nil)
            oldNavigator.view.removeFromSuperview()
            oldNavigator.removeFromParent()
        }
        if publication.conforms(to: .pdf) {
            return createPdfViewController(publication: publication, settings: settings)
        }

        do {
            // Create initial preferences from settings
            textAlignName = settings.textAlign
            hyphenateProse = settings.phoneHyphenationEnabled
            alignedHref = nil
            let initialPreferences = settings.toEpubPreferences()
            registerCustomFonts(settings.customFonts)

            // Create initial locator from settings if available. Kotlin's openTarget empties the
            // href of a place this publication doesn't have (e.g. an Audiobookshelf CFI): it opens
            // at its total progression once the navigator is ready.
            var initialLocation: Locator? = nil
            var openAtProgression: Double? = nil
            if let position = settings.initialPosition, position.href.isEmpty {
                openAtProgression = position.totalProgression?.doubleValue
            } else if let position = settings.initialPosition,
               let href = AnyURL(legacyHREF: position.href) {
                initialLocation = Locator(
                    href: href,
                    mediaType: MediaType(position.type) ?? .html,
                    title: position.title,
                    locations: Locator.Locations(
                        progression: position.progression?.doubleValue,
                        totalProgression: position.totalProgression?.doubleValue,
                        position: position.position.map {
                            Int($0.int32Value)
                        }
                    )
                )
            }

            let navigator = try EPUBNavigatorViewController(
                publication: publication,
                initialLocation: initialLocation,
                config: EPUBNavigatorViewController.Configuration(
                    preferences: initialPreferences,
                    decorationTemplates: Self.decorationTemplates(),
                    fontFamilyDeclarations: Self.bundledFontDeclarations,
                    // Readium CSS 1 applies the column count only from a 960 pt page and keeps one
                    // 45em column below it; the web's two-page rule starts at 900 (TWO_PAGES_FROM).
                    // Two pages take the column count preference at every width; one page keeps
                    // Readium's own properties. Set at creation only, like Android's readiumCssFor.
                    readiumCSSRSProperties: settings.pagesPerScreen?.intValue == 2
                        ? CSSRSProperties(overrides: [
                            "--RS__colCount": "var(--USER__colCount, 1)",
                            "--RS__colWidth": "auto",
                        ])
                        : CSSRSProperties()
                ),
                httpServer: httpServer
            )
            self.navigatorViewController = navigator
            readingPageSize = nil
            relayoutPending = false
            // Readium lands its initial location a page early, like a jump into a resource not shown yet.
            restoreTask?.cancel()
            totalProgressionRestoreID = nil
            if let progression = openAtProgression {
                restoreTask = goToTotalProgression(progression)
            } else if let initialLocation {
                restoreTask = Task { @MainActor [weak self] in await self?.land(on: initialLocation) }
            }

            // Set delegate to receive location change callbacks
            navigator.delegate = self
            pageTouchObserver.onTouchBegan = { [weak self] in self?.lastTouchBeganAt = Date() }
            pageTouchObserver.onSwipe = { [weak self, weak navigator] dx, dy in
                guard let self, let navigator, self.navigatorViewController === navigator else { return false }
                let onAxis = navigator.presentation.axis == .horizontal ? abs(dx) > abs(dy) : abs(dy) > abs(dx)
                if onAxis { self.onRecordedPageTurnCallback?() }
                return onAxis
            }
            pageTouchObserver.onTouchEnded = { [weak self] in
                self?.markReaderMove()
                self?.jumpTask?.cancel()
                // A touch that began after the tapped link is the reader's own move (a swipe, another tap):
                // the jump to the link stops. The link's own touch began before it, and does not stop it.
                if let began = self?.lastTouchBeganAt, let started = self?.linkStartedAt, began > started {
                    self?.cancelLinkMove()
                }
                self?.onPageTouchCallback?()
            }
            pageTouchObserver.onLooseTap = { [weak self, weak navigator] point in
                guard let navigator else { return }
                self?.emitReaderTap(at: point, in: navigator)
            }
            navigator.view.addGestureRecognizer(pageTouchObserver)
            navigator.observeDecorationInteractions(inGroup: Self.savedGroup) { [weak self] event in
                self?.onSavedDecorationTapCallback?(event.decoration.id)
            }
            savedResyncedKey = nil
            if !savedDecorations.isEmpty {
                applySavedDecorations(decorations: savedDecorations)
            }

            // Reset the navigator's view to a standard size
            // This prevents any cached sizing from the previous session from affecting layout
            let screenBounds = UIScreen.main.bounds
            navigator.view.frame = CGRect(x: 0, y: 0, width: screenBounds.width, height: screenBounds.height)
            navigator.view.clipsToBounds = true

            // Wrap the navigator in a container that properly handles layout
            // This ensures the navigator's view always fills its parent bounds
            let containerVC = ReaderContainerViewController(childController: navigator)

            return containerVC
        } catch {
            return nil
        }
    }

    /// A touch or a move Parrot makes: the places after it are reading again, not a relayout.
    private func markReaderMove(cancelRecordedReturn: Bool = true) {
        if cancelRecordedReturn { cancelRecordedReturnHighlight() }
        readingPageSize = navigatorViewController?.view.bounds.size
        relayoutPending = false
    }

    func goToNextPage() {
        markReaderMove()
        jumpTask?.cancel()
        cancelLinkMove()
        Task { @MainActor in
            _ = await currentNavigator?.goForward(options: .animated)
        }
    }

    func goToPreviousPage() {
        markReaderMove()
        jumpTask?.cancel()
        cancelLinkMove()
        Task { @MainActor in
            _ = await currentNavigator?.goBackward(options: .animated)
        }
    }

    func goToChapter(href: String) {
        markReaderMove()
        jumpTask?.cancel()
        cancelLinkMove()
        cancelRestoreForNavigation()
        Task { @MainActor in
            guard self.publication != nil else {
                return
            }
            // A PDF outline entry names its page in the href (`#page=12`).
            if let pdf = pdfNavigator {
                _ = await pdf.go(to: Link(href: href), options: .init(animated: false))
                return
            }

            // A Contents href often names a fragment in its chapter (`ch5.html#id`): Readium
            // finds the resource without it and keeps the fragment, so the jump lands on the heading.
            _ = await navigatorViewController?.go(to: Link(href: href))
        }
    }

    func setSettings(settings: EpubReaderSettings) {
        Task { @MainActor in
            registerCustomFonts(settings.customFonts)
            let oldHighlightColor = currentHighlightColor
            let oldUnderlineColor = currentUnderlineColor
            let oldStyle = currentHighlightStyle

            currentHighlightColor = highlightColorFromArgb(settings.highlightColorArgb)
            currentUnderlineColor = highlightColorFromArgb(settings.underlineColorArgb)
            currentHighlightStyle = highlightStyleFromString(settings.highlightStyle)

            // A change that reflows the text goes back to its first words from Kotlin
            // (IosBookController.keepPlace), not to the fraction, which shows other text.
            let preferences = settings.toEpubPreferences()
            textAlignName = settings.textAlign
            hyphenateProse = settings.phoneHyphenationEnabled
            navigatorViewController?.submitPreferences(preferences)
            applyTextAlign(afterNanos: 0)
            applyTextAlign(afterNanos: 400_000_000) // Readium writes the preferences into the pages a moment later

            // Refresh current decoration if highlight color, underline color, or style changed
            if (oldHighlightColor != currentHighlightColor || oldUnderlineColor != currentUnderlineColor || oldStyle != currentHighlightStyle),
               let locator = currentHighlightedLocator {
                refreshCurrentDecoration(locator: locator)
            }
        }
    }

    private func registerCustomFonts(_ customFonts: [EpubReaderCustomFont]) {
        for font in customFonts {
            let url = URL(fileURLWithPath: font.filePath)
            CTFontManagerRegisterFontsForURL(url as CFURL, .process, nil)
        }
    }

    /// Puts the chosen alignment on every page the navigator has loaded (the page being read and the ones
    /// beside it). The pages made later get it from the user script in `setupUserScripts`.
    private func applyTextAlign(afterNanos: UInt64) {
        Task { @MainActor [weak self] in
            if afterNanos > 0 { try? await Task.sleep(nanoseconds: afterNanos) }
            guard let self, let navigator = self.navigatorViewController else { return }
            let script = self.pageTypographyScript(for: navigator)
            func visit(_ view: UIView) {
                if let webView = view as? WKWebView { webView.evaluateJavaScript(script, completionHandler: nil) }
                view.subviews.forEach(visit)
            }
            visit(navigator.view)
        }
    }

    private func pageTypographyScript(for navigator: EPUBNavigatorViewController) -> String {
        ReaderAlignKt.alignKeepScriptNamed(
            align: textAlignName,
            hyphenateProse: hyphenateProse && navigator.publication.metadata.layout != .fixed
        )
    }

    /// Refreshes the current decoration with updated highlight color/style.
    private func refreshCurrentDecoration(locator: Locator) {
        guard let navigator = navigatorViewController else { return }
        let decorations = createDecorations(for: locator)
        navigator.apply(decorations: decorations, in: "media-overlay")
    }

    /// Converts an ARGB Int32 value to UIColor
    private func highlightColorFromArgb(_ argb: Int32) -> UIColor {
        let alpha = CGFloat((argb >> 24) & 0xFF) / 255.0
        let red = CGFloat((argb >> 16) & 0xFF) / 255.0
        let green = CGFloat((argb >> 8) & 0xFF) / 255.0
        let blue = CGFloat(argb & 0xFF) / 255.0
        return UIColor(red: red, green: green, blue: blue, alpha: alpha)
    }

    private func highlightStyleFromString(_ styleName: String) -> HighlightStyle {
        switch styleName.uppercased() {
        case "HIGHLIGHT":
            return .highlight
        case "HIGHLIGHT_UNDERLINE":
            return .highlightUnderline
        case "UNDERLINE":
            return .underline
        default:
            return .highlight
        }
    }

    func goToPosition(
        href: String,
        type: String,
        progression: KotlinDouble?,
        position: KotlinInt?,
        totalProgression: KotlinDouble?,
        cssSelector _: String?
    ) {
        // Kotlin hands a PDF the page to open (PdfPosition); its href is a constant.
        if let pdf = pdfNavigator, let page = position?.intValue, let locator = pdfLocator(page: page) {
            Task { @MainActor in _ = await pdf.go(to: locator, options: .init(animated: false)) }
            return
        }
        discardLinkReturn()
        cancelRestoreForNavigation()
        // An empty href is Kotlin's openTarget asking for the share of the book.
        if href.isEmpty {
            if let totalProgression = totalProgression?.doubleValue {
                restoreTask = goToTotalProgression(totalProgression)
            }
            return
        }
        Task { @MainActor in
            guard let url = AnyURL(legacyHREF: href) else {
                return
            }

            let locator = Locator(
                href: url,
                mediaType: MediaType(type) ?? .html,
                locations: Locator.Locations(
                    progression: progression?.doubleValue,
                    position: position.map {
                        Int($0.int32Value)
                    }
                )
            )
            markReaderMove()
            _ = await navigatorViewController?.go(to: locator)
        }
    }

    /// Moves to `progression` of the whole book once the navigator has loaded.
    private func goToTotalProgression(_ progression: Double) -> Task<Void, Never>? {
        guard let publication = self.publication else {
            return nil
        }
        let restoreID = UUID()
        totalProgressionRestoreID = restoreID
        return Task { @MainActor [weak self] in
            defer { self?.finishTotalProgressionRestore(restoreID, cancelled: Task.isCancelled) }
            guard let target = await publication.locate(progression: progression), !Task.isCancelled,
                  let self, self.totalProgressionRestoreID == restoreID else {
                return
            }
            await self.land(on: target)
        }
    }

    private func finishTotalProgressionRestore(_ restoreID: UUID, cancelled: Bool) {
        guard totalProgressionRestoreID == restoreID else { return }
        totalProgressionRestoreID = nil
        if cancelled {
            discardPendingNarrationStart()
            return
        }
        startPendingNarration(at: navigatorViewController?.currentLocation)
    }

    private func cancelRestoreForNavigation() {
        restoreTask?.cancel()
        if totalProgressionRestoreID != nil {
            totalProgressionRestoreID = nil
            discardPendingNarrationStart()
        }
    }

    func setOnPositionChangedCallback(callback: ((PositionLocator) -> Void)?) {
        self.onPositionChangedCallback = callback
    }

    func setOnSentenceTapCallback(callback: ((String, String?) -> Void)?) {
        self.onSentenceTapCallback = callback
    }

    func getTableOfContents() -> [TocItem] {
        return tableOfContentsCache
    }

    func pdfPageCount() -> Int32 {
        guard let publication, publication.conforms(to: .pdf) else { return 0 }
        return Int32(max(publication.metadata.numberOfPages ?? 1, 1))
    }

    /// Readium's locator for 1-based `page` of the open PDF.
    private func pdfLocator(page: Int) -> Locator? {
        guard let link = publication?.readingOrder.first else { return nil }
        return Locator(href: link.url(), mediaType: .pdf, locations: .init(position: page))
    }

    /// The PDF in Readium's PDFKit navigator, as Android's reader shows it (plan P1): pages
    /// scrolled top to bottom, fit to the width, 8 points apart. Pinch zoom is PDFKit's own.
    private func createPdfViewController(publication: Publication, settings: EpubReaderSettings) -> UIViewController? {
        let initialLocation = settings.initialPosition?.position.flatMap { pdfLocator(page: Int($0.int32Value)) }
        guard let navigator = try? PDFNavigatorViewController(
            publication: publication,
            initialLocation: initialLocation,
            config: .init(preferences: PDFPreferences(fit: .width, pageSpacing: 8, scroll: true, scrollAxis: .vertical)),
            httpServer: httpServer
        ) else { return nil }
        navigator.delegate = self
        pdfNavigator = navigator
        return ReaderContainerViewController(childController: navigator)
    }

    func isSearchable() -> Bool { publication?.isSearchable == true && publicationHasSearchText != false }
    func searchReadingOrder() -> [String] { publication?.readingOrder.map { $0.href.description } ?? [] }

    // Same as AndroidBookController.chapterStartProgressions: first position of each chapter.
    func chapterStartProgressions(callback: @escaping ([KotlinDouble]) -> Void) {
        guard let publication = publication else { callback([]); return }
        Task { @MainActor in
            let positions = await publication.positionsByReadingOrder().getOrNil() ?? []
            callback(positions.map { KotlinDouble(value: $0.first?.locations.totalProgression ?? 0) })
        }
    }

    func searchChapterBoundaries(callback: @escaping ([SearchChapterBoundary]) -> Void) {
        guard let publication = publication else { callback([]); return }
        Task { @MainActor in
            var boundaries: [SearchChapterBoundary] = []
            let groups = Dictionary(grouping: tableOfContentsCache, by: { $0.href.components(separatedBy: "#")[0] })
            for (href, entries) in groups {
                for entry in entries where !entry.href.contains("#") {
                    boundaries.append(SearchChapterBoundary(href: entry.href, progression: KotlinDouble(value: 0)))
                }
                guard entries.contains(where: { $0.href.contains("#") }),
                      let link = publication.readingOrder.first(where: { $0.href == href }),
                      let resource = publication.get(link),
                      let html = try? await resource.readAsString().get() else { continue }
                let delegate = SearchBoundaryXMLParser()
                let parser = XMLParser(data: Data(html.utf8))
                parser.delegate = delegate
                parser.shouldProcessNamespaces = true
                let validXML = parser.parse() && delegate.hasXhtmlBody
                let document = validXML ? nil : try? SwiftSoup.parse(html)
                let parsedText = validXML ? delegate.text : (try? document?.body()?.text())
                let fullText = parsedText.flatMap { try? Entities.unescape($0) }
                guard let text = fullText, !text.isEmpty else { resource.close(); continue }
                for entry in entries where entry.href.contains("#") {
                    let fragment = String(entry.href.split(separator: "#", maxSplits: 1)[1]).removingPercentEncoding ?? ""
                    var offset: Int?
                    if validXML, let rawOffset = delegate.offsets[fragment] {
                        let prefix = String(decoding: delegate.text.utf16.prefix(rawOffset), as: UTF16.self)
                        offset = (try? Entities.unescape(prefix))?.utf16.count
                    } else if let clone = try? SwiftSoup.parse(html),
                              let target = try? clone.getElementById(fragment) {
                        let marker = "\u{E000}EMBERSEARCHBOUNDARY\u{E001}"
                        _ = try? target.prependText(marker)
                        if let parsed = try? clone.body()?.text(), let marked = try? Entities.unescape(parsed), let range = marked.range(of: marker) {
                            offset = range.lowerBound.utf16Offset(in: marked)
                        }
                    }
                    if let offset = offset {
                        boundaries.append(SearchChapterBoundary(href: entry.href,
                            progression: KotlinDouble(value: min(1, Double(offset) / Double(text.utf16.count)))))
                    }
                }
                resource.close()
            }
            callback(boundaries)
        }
    }

    func cancelSearch(token: String) {
        searchTasks.removeValue(forKey: token)?.cancel()
        searchIterators.removeValue(forKey: token)?.close()
    }

    func goToSearchLocator(locatorJson: String) {
        guard let locator = try? Locator(jsonString: locatorJson) else { return }
        jumpTask?.cancel()
        cancelLinkMove()
        cancelRestoreForNavigation()
        jumpTask = Task { @MainActor [weak self] in await self?.land(on: locator) }
    }

    /// Moves the reader to `locator`. Readium drops a jump made while it is still starting (no
    /// pagination view yet) or loading, which a jump from Notes & highlights and the open's restore
    /// are: retry until it lands. The calling task's cancel stops it.
    private func land(on locator: Locator) async {
        var target = locator
        // try? swallows the sleep's cancellation, so each step checks it before moving the reader.
        for _ in 0..<50 {
            guard !Task.isCancelled, let navigator = navigatorViewController else { return }
            markReaderMove()
            var went = await navigator.go(to: target)
            // A search that finds nothing while the page is still laying out is not yet "not there": once the
            // layout has settled, look again before the element it is scoped to is given up (QA-BUG-0165).
            var loaded = false
            if !went, target.locations.otherLocations["cssSelector"] != nil,
               navigator.currentLocation?.href.isEquivalentTo(target.href) == true {
                await waitForSettledLayout(in: navigator)
                guard !Task.isCancelled else { return }
                went = await navigator.go(to: target)
                loaded = true
            }
            // What the place is searched by (the element the page started in, QA-BUG-0165; the id of a link,
            // QA-BUG-0172) is dropped only when the loaded page shows it is not there: never because it is slow.
            if await adjustAnchor(of: &target, went: went, loaded: loaded, in: navigator) { continue }
            if went {
                // Into another resource Readium places the text before its pictures and fonts
                // have loaded and widened it (the sample's Chapter I gains a page), so it lands a
                // page early. Once the resource is shown and its size has held, go again.
                for _ in 0..<30 where navigator.currentLocation?.href.isEquivalentTo(target.href) != true {
                    try? await Task.sleep(nanoseconds: 100_000_000)
                    guard !Task.isCancelled else { return }
                }
                await waitForSettledLayout(in: navigator)
                guard !Task.isCancelled, navigatorViewController === navigator else { return }
                // The reader moved elsewhere meanwhile (a swipe into another chapter): not pulled back.
                guard navigator.currentLocation?.href.isEquivalentTo(target.href) == true else { return }
                markReaderMove()
                let again = await navigator.go(to: target)
                if await adjustAnchor(of: &target, went: again, loaded: true, in: navigator) {
                    _ = await navigator.go(to: target)
                }
                return
            }
            try? await Task.sleep(nanoseconds: 100_000_000)
        }
        // Every go failed (about five seconds): a link to an id ends at the chapter start, never at nothing.
        if !Task.isCancelled, let navigator = navigatorViewController,
           LandNextKt.landAfterRetries(hasId: !target.locations.fragments.isEmpty) == LandNext.chapterStart {
            markReaderMove()
            _ = await navigator.go(to: target.copy(locations: { $0.fragments = []; $0.progression = 0 }))
        }
    }

    /// Applies the shared `landNext` decision to `target`; true when it changed and the go is to be made again.
    private func adjustAnchor(of target: inout Locator, went: Bool, loaded: Bool, in navigator: EPUBNavigatorViewController) async -> Bool {
        let shown = loaded && navigator.currentLocation?.href.isEquivalentTo(target.href) == true
        let hasSelector = target.locations.otherLocations["cssSelector"] != nil
        let id = target.locations.fragments.first.flatMap { $0.isEmpty ? nil : $0 }
        var idPresent: KotlinBoolean?
        if shown, let id,
           let quoted = (try? JSONEncoder().encode(id)).flatMap({ String(data: $0, encoding: .utf8) }),
           case .success(let found) = await navigator.evaluateJavaScript("document.getElementById(\(quoted)) !== null"),
           let present = found as? Bool {
            idPresent = KotlinBoolean(bool: present)
        }
        let next = LandNextKt.landNext(resourceShown: shown, goSucceeded: went, hasSelector: hasSelector, hasId: id != nil, idPresent: idPresent)
        if next == LandNext.dropSelector {
            target = target.copy(locations: { $0.otherLocations["cssSelector"] = nil })
            return true
        }
        if next == LandNext.chapterStart {
            target = target.copy(locations: { $0.fragments = []; $0.progression = 0 })
            return true
        }
        return false
    }

    /// Waits until the shown resource's pictures and fonts have loaded and its size has held for
    /// 0.3 s (on the sample's Chapter I it grows about 0.3 s after the images report loaded).
    /// shortcut: gives up after 3 s, measure if a slow book still lands early.
    private func waitForSettledLayout(in navigator: EPUBNavigatorViewController) async {
        let script = "document.scrollingElement.scrollWidth + 'x' + document.scrollingElement.scrollHeight + ':' + Array.from(document.images).every(i => i.complete) + ':' + document.fonts.status"
        var previous = ""
        var steady = 0
        for _ in 0..<30 {
            try? await Task.sleep(nanoseconds: 100_000_000)
            guard !Task.isCancelled else { return }
            guard case .success(let value) = await navigator.evaluateJavaScript(script) else {
                try? await Task.sleep(nanoseconds: 300_000_000)
                return
            }
            let layout = "\(value)"
            steady = layout == previous && layout.hasSuffix(":true:loaded") ? steady + 1 : 0
            previous = layout
            if steady >= 3 { return }
        }
    }

    func decorateSearch(locators: [String], selectedIndex: Int32, accent: Int32, soft: Int32, eink: Bool) {
        let decorations = locators.enumerated().compactMap { index, json -> Decoration? in
            guard let locator = try? Locator(jsonString: json) else { return nil }
            let selected = index == Int(selectedIndex)
            let color = highlightColorFromArgb(eink ? Int32(bitPattern: 0xff000000) : selected ? accent : soft)
            return Decoration(id: "search-\(index)", locator: locator,
                style: eink && !selected ? .underline(tint: color) : .highlight(tint: color, isActive: selected))
        }
        navigatorViewController?.apply(decorations: decorations, in: "book-search")
    }

    func clearSearchDecorations() {
        navigatorViewController?.apply(decorations: [], in: "book-search")
    }

    // MARK: - Bookmarks and highlights

    private static let savedGroup = "saved"
    private static let savedHighlightStyleLight = Decoration.Style.Id(rawValue: "parrotHighlightLight")
    private static let savedHighlightStyleDark = Decoration.Style.Id(rawValue: "parrotHighlightDark")

    /// Readium's templates plus ours: a highlight that keeps the tint's own alpha and blends
    /// onto the page instead of covering the glyphs - multiplying on a light page leaves the
    /// dark glyphs under it dark, screening on a dark page leaves the light ones light. It is
    /// also what carries the taps on e-ink, where the fill is transparent and the rules and
    /// edge bars are drawn by the page script.
    private static func decorationTemplates() -> [Decoration.Style.Id: HTMLDecorationTemplate] {
        var templates = HTMLDecorationTemplate.defaultTemplates()
        templates[savedHighlightStyleLight] = savedHighlightTemplate(darkPage: false)
        templates[savedHighlightStyleDark] = savedHighlightTemplate(darkPage: true)
        return templates
    }

    private static func savedHighlightTemplate(darkPage: Bool) -> HTMLDecorationTemplate {
        HTMLDecorationTemplate(
            layout: .boxes,
            element: { decoration in
                let tint = (decoration.style.config as? Decoration.Style.HighlightConfig)?.tint ?? .yellow
                return SavedHighlightFill.shared.element(tint: argb(tint), darkPage: darkPage)
            },
            stylesheet: SavedHighlightFill.shared.STYLESHEET
        )
    }

    /// The ARGB int Kotlin stores, back from the UIColor Readium hands the template.
    private static func argb(_ color: UIColor) -> Int32 {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        color.getRed(&r, green: &g, blue: &b, alpha: &a)
        let byte = { (c: CGFloat) in UInt32((c * 255).rounded()) & 0xFF }
        return Int32(bitPattern: byte(a) << 24 | byte(r) << 16 | byte(g) << 8 | byte(b))
    }

    func setOnSelectionChangedCallback(callback: ((KotlinBoolean) -> Void)?) {
        onSelectionChangedCallback = callback
    }

    func clearSelection() {
        navigatorViewController?.clearSelection()
    }

    func setOnSavedDecorationTapCallback(callback: ((String) -> Void)?) {
        onSavedDecorationTapCallback = callback
    }

    func setOnReaderTapCallback(callback: ((NativeReaderTap) -> Void)?) {
        onReaderTapCallback = callback
    }

    func setOnPageTouchCallback(callback: (() -> Void)?) {
        onPageTouchCallback = callback
    }

    func setOnRecordedPageTurnCallback(callback: (() -> Void)?) {
        onRecordedPageTurnCallback = callback
    }

    func hasFacingRecordedResource(href: String) -> KotlinBoolean? {
        guard let navigator = navigatorViewController else { return nil }
        guard navigator.publication.metadata.layout == .fixed else { return KotlinBoolean(value: false) }
        guard let target = AnyURL(legacyHREF: href), let viewport = navigator.viewport else { return nil }
        return KotlinBoolean(value: viewport.readingOrder.contains { $0.removingFragment().isEquivalentTo(target.removingFragment()) })
    }

    func visibleResourceCount() -> Int32 {
        Int32(navigatorViewController?.viewport?.readingOrder.count ?? 0)
    }

    func setOnLinkJumpCallback(callback: ((PositionLocator?) -> Void)?) {
        onLinkJumpCallback = callback
    }

    func applySavedDecorations(decorations: [SavedDecorationLocator]) {
        savedDecorations = decorations
        guard let navigator = navigatorViewController else { return }
        var highlights: [Decoration] = []
        for saved in decorations {
            guard let href = AnyURL(legacyHREF: saved.href) else { continue }
            let mediaType = MediaType(saved.type) ?? .xhtml
            let locator = Locator(
                href: href,
                mediaType: mediaType,
                // The element holding the range, when the page said which: Readium then looks for the quote inside it,
                // so a repeated paragraph is marked at its own place (QA-BUG-0171).
                locations: Locator.Locations(
                    progression: saved.progression?.doubleValue,
                    otherLocations: saved.cssSelector.map { ["cssSelector": $0] } ?? [:]
                ),
                text: Locator.Text(after: saved.after, before: saved.before, highlight: saved.highlight)
            )
            highlights.append(Decoration(
                id: saved.id,
                locator: locator,
                style: Decoration.Style(
                    id: saved.darkPage ? Self.savedHighlightStyleDark : Self.savedHighlightStyleLight,
                    config: Decoration.Style.HighlightConfig(tint: highlightColorFromArgb(saved.fill))
                )
            ))
        }
        savedHighlights = highlights
        navigator.apply(decorations: highlights, in: Self.savedGroup)
        scheduleSavedResync()
    }

    /// Readium keeps its own record of what it drew and only sends the difference. At open the
    /// list comes empty and full within a millisecond; the empty one's clear() reaches the page
    /// after the page-load re-add, and from then on the page shows nothing while the record says
    /// all is drawn. And Readium keeps each highlight as a live DOM Range: when the sentence
    /// script wraps the page's sentences in spans the ranges shift, so the next relayout draws
    /// them over other words or lines. Once things settle, compare the page with the list (ids,
    /// and each range's text with its quote) and draw it again from the quotes if they differ.
    private func scheduleSavedResync() {
        savedResyncTask?.cancel()
        savedResyncTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 400_000_000)
            guard !Task.isCancelled else { return }
            await self?.resyncSavedDecorations()
        }
    }

    func redrawSavedDecorations() {
        scheduleSavedResync()
    }

    @MainActor
    private func resyncSavedDecorations() async {
        guard let navigator = navigatorViewController, let href = navigator.currentLocation?.href else { return }
        let expected = savedHighlights.filter { $0.locator.href.isEquivalentTo(href) }
        let quotes = Dictionary(expected.map { ($0.id, $0.locator.text.highlight ?? "") }, uniquingKeysWith: { a, _ in a })
        guard let quotesData = try? JSONEncoder().encode(quotes), let quotesJson = String(data: quotesData, encoding: .utf8) else { return }
        // The ids drawn, and those whose range no longer reads as its quote (spaces collapsed).
        let js = """
        (function(){var q=\(quotesJson);function c(t){return (t||'').replace(/\\s+/g,' ').trim();}
        var items=readium.getDecorations('\(Self.savedGroup)').items;
        return JSON.stringify({ids:items.map(function(i){return i.decoration.id;}),
        off:items.filter(function(i){return c(i.range.toString())!==c(q[i.decoration.id]);}).map(function(i){return i.decoration.id;})});})()
        """
        struct Drawn: Decodable { let ids: [String]; let off: [String] }
        guard case .success(let value) = await navigator.evaluateJavaScript(js),
              let json = value as? String,
              let drawn = try? JSONDecoder().decode(Drawn.self, from: Data(json.utf8))
        else { return }
        guard !Task.isCancelled else { return }
        if drawn.ids.sorted() == quotes.keys.sorted() && drawn.off.isEmpty {
            savedResyncedKey = nil
            return
        }
        // One that cannot be placed (or reads differently) stays so: redraw it once, not on every page settle.
        let key = "\(href)|\(expected.hashValue)|\(drawn.ids.sorted())|\(drawn.off.sorted())"
        guard key != savedResyncedKey else { return }
        savedResyncedKey = key
        let highlights = savedHighlights
        navigator.apply(decorations: [], in: Self.savedGroup)
        // Let the clear's animation frame pass before the list goes back.
        try? await Task.sleep(nanoseconds: 150_000_000)
        // A list handed over meanwhile (a colour change) was applied by applySavedDecorations itself.
        // A cancel skips the reapply: the newer resync then sees other drawn ids, so a new key, and redraws.
        guard !Task.isCancelled, highlights == savedHighlights, navigatorViewController === navigator else { return }
        navigator.apply(decorations: highlights, in: Self.savedGroup)
    }

    func search(query: String, token: String,
                onBatch: @escaping ([SearchResultLocator], KotlinInt, @escaping () -> KotlinUnit) -> Void,
                onComplete: @escaping (KotlinInt) -> Void,
                onError: @escaping (String, KotlinBoolean) -> Void) {
        guard let publication = self.publication else {
            onError("Publication is not open", KotlinBoolean(value: true))
            return
        }

        searchTasks[token] = Task { @MainActor in
            defer {
                searchIterators.removeValue(forKey: token)?.close()
                searchTasks.removeValue(forKey: token)
            }
            let searchResult = await publication.search(query: query)
            guard !Task.isCancelled else { return }
            switch searchResult {
            case .success(let iterator):
                searchIterators[token] = iterator
                var count = 0
                do {
                    while let page = try await iterator.next().get() {
                        try Task.checkCancellation()
                        var results: [SearchResultLocator] = []
                        for locator in page.locators {
                            try Task.checkCancellation()
                            results.append(
                                SearchResultLocator(
                                    href: locator.href.string,
                                    type: locator.mediaType.string,
                                    title: locator.title,
                                    progression: locator.locations.progression.map {
                                        KotlinDouble(value: $0)
                                    },
                                    position: locator.locations.position.map {
                                        KotlinInt(value: Int32($0))
                                    },
                                    totalProgression: locator.locations.totalProgression.map {
                                        KotlinDouble(value: $0)
                                    },
                                    before: locator.text.before,
                                    match: locator.text.highlight,
                                    after: locator.text.after,
                                    index: Int32(count),
                                    locatorJson: locator.jsonString ?? "{}"
                                )
                            )
                            count += 1
                        }
                        await withCheckedContinuation { continuation in
                            onBatch(results, KotlinInt(value: Int32(count))) {
                                continuation.resume()
                                return KotlinUnit.shared
                            }
                        }
                    }
                    try Task.checkCancellation()
                    if count == 0 {
                        let hasText = try await hasSearchText(publication)
                        try Task.checkCancellation()
                        if !hasText { onError("no-text-layer", KotlinBoolean(value: true)); return }
                    }
                    onComplete(KotlinInt(value: Int32(count)))
                } catch {
                    if !Task.isCancelled { onError(error.localizedDescription, KotlinBoolean(value: false)) }
                }
            case .failure(let error):
                if case .publicationNotSearchable = error {
                    onError(error.localizedDescription, KotlinBoolean(value: true))
                } else {
                    onError(error.localizedDescription, KotlinBoolean(value: false))
                }
            }
        }
    }

    private func hasSearchText(_ publication: Publication) async throws -> Bool {
        if let cached = publicationHasSearchText { return cached }
        let factory = _DefaultResourceContentExtractorFactory()
        for link in publication.readingOrder {
            try Task.checkCancellation()
            guard let resource = publication.get(link), let mediaType = link.mediaType else { continue }
            defer { resource.close() }
            guard let extractor = factory.makeExtractor(for: resource, mediaType: mediaType) else { continue }
            let text = try await extractor.extractText(of: resource).get()
            if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { publicationHasSearchText = true; return true }
        }
        publicationHasSearchText = false
        return false
    }

    private func tableOfContents(of publication: Publication) async -> [TocItem] {
        var result: [TocItem] = []
        let tocResult = await publication.tableOfContents()
        if case .success(let links) = tocResult {
            flattenToc(links: links, level: 0, into: &result)
        }
        return result
    }

    private func flattenToc(links: [Link], level: Int, into result: inout [TocItem]) {
        for link in links {
            let hrefString = link.href.description
            let item = TocItem(
                href: hrefString,
                title: link.title ?? hrefString,
                level: Int32(level)
            )
            result.append(item)
            flattenToc(links: link.children, level: level + 1, into: &result)
        }
    }

    // MARK: - Media Overlay Methods

    func hasMediaOverlays() -> Bool {
        guard let publication = self.publication else { return false }
        return ReadiumEpubMetadataBridge.detectMediaOverlays(publication: publication)
    }

    func initializeMediaOverlays(onReady: @escaping () -> Void) {
        guard let publication = self.publication else {
            onReady()
            return
        }

        if let existingPlayer = mediaOverlayPlayer {
            handlePlaybackStateChanged(existingPlayer.chapterState)
            existingPlayer.replayCurrentLocator()
            onReady()
            self.onMediaPlayerReadyCallback?()
            return
        }

        let player = MediaOverlayPlayer(publication: publication)
        self.mediaOverlayPlayer = player

        // Set up callbacks
        player.onPlaybackStateChanged = { [weak self] state in
            self?.handlePlaybackStateChanged(state)
        }

        player.onLocatorChanged = { [weak self] locator, sentenceDurationMs in
            self?.handleLocatorChanged(locator, sentenceDurationMs: sentenceDurationMs)
        }

        player.onChapterAudioCompleted = { [weak self] chapterHref in
            self?.onChapterAudioCompletedCallback?(chapterHref)
        }

        Task {
            // Get initial chapter href for optimized lazy loading
            let initialChapterHref: String?
            if let currentLocator = self.navigatorViewController?.currentLocation,
               let chapterHref = currentLocator.href.relativeURL {
                self.currentChapterHref = chapterHref
                initialChapterHref = chapterHref.description
            } else {
                initialChapterHref = nil
            }

            // Initialize with lazy loading, passing initial chapter for optimization
            await player.initialize(initialChapterHref: initialChapterHref)
            guard self.mediaOverlayPlayer === player else { return }

            // Prepare duration for the initial chapter
            if let chapterHref = self.currentChapterHref {
                await player.prepareChapterDuration(chapterHref: chapterHref)
            }

            guard self.mediaOverlayPlayer === player else { return }
            onReady()
            self.onMediaPlayerReadyCallback?()
        }
    }

    func playAudio(initialPositionMs: KotlinLong?, ticket: IosNarrationTicket?) {
        enqueueNarration(initialPositionMs: initialPositionMs, savedFile: nil, ticket: ticket)
    }

    func playAudioAtSavedFile(initialPositionMs: KotlinLong?, chapterHref: String, audioFile: String, ticket: IosNarrationTicket?) {
        enqueueNarration(initialPositionMs: initialPositionMs, savedFile: (chapterHref, audioFile), ticket: ticket)
    }

    func narrationFileAt(chapterHref: String, positionMs: Int64) -> String? {
        mediaOverlayPlayer?.narrationFileAt(chapterHref: chapterHref, positionMs: positionMs)
    }

    private func enqueueNarration(initialPositionMs: KotlinLong?, savedFile: (chapter: String, audio: String)?, ticket: IosNarrationTicket?) {
        guard mediaOverlayPlayer != nil, let ticket, ticket.isCurrent() else { return }
        pendingNarrationStart = (ticket, initialPositionMs?.int64Value, false, false, savedFile)
        startPendingNarration(at: navigatorViewController?.currentLocation)
    }

    private func startPendingNarration(at locator: Locator?) {
        guard let pending = pendingNarrationStart else { return }
        guard pending.ticket.isCurrent() else {
            pendingNarrationStart = nil
            return
        }
        // Before Readium reports its first page there is no loaded chapter for the player to resume.
        guard totalProgressionRestoreID == nil, !pending.paused, let player = mediaOverlayPlayer, let locator,
              let href = locator.href.relativeURL, !href.path.isEmpty else { return }
        pendingNarrationStart = nil
        player.play(chapterHref: href, initialFragmentId: locator.locations.fragments.first,
                    initialProgression: locator.locations.progression, initialPositionMs: pending.positionMs,
                    clampInitialPositionToChapter: pending.clampToChapter,
                    savedFile: pending.savedFile, ticket: pending.ticket)
    }

    private func discardPendingNarrationStart() {
        let ticket = pendingNarrationStart?.ticket
        pendingNarrationStart = nil
        ticket?.release()
    }

    func resumeAudio(ticket: IosNarrationTicket?) {
        guard let ticket, ticket.isCurrent() else { return }
        if pendingNarrationStart != nil {
            pendingNarrationStart?.ticket = ticket
            pendingNarrationStart?.paused = false
            startPendingNarration(at: navigatorViewController?.currentLocation)
            return
        }
        mediaOverlayPlayer?.resume(ticket: ticket)
    }

    func cancelNarration(ticket: IosNarrationTicket) {
        if pendingNarrationStart?.ticket === ticket { pendingNarrationStart = nil }
        mediaOverlayPlayer?.cancel(ticket: ticket)
    }

    func ownsNarration(ticket: IosNarrationTicket) -> Bool {
        pendingNarrationStart?.ticket === ticket || mediaOverlayPlayer?.owns(ticket: ticket) == true
    }

    func pauseAudio() {
        pendingNarrationStart?.paused = true
        mediaOverlayPlayer?.pause()
    }

    func setAudioVolume(volume: Float) {
        mediaOverlayPlayer?.setVolume(volume)
    }

    func seekToAudioPosition(timestampMs: Int64) {
        if pendingNarrationStart?.ticket.isCurrent() == true {
            pendingNarrationStart?.positionMs = timestampMs
            pendingNarrationStart?.clampToChapter = true
            return
        }
        mediaOverlayPlayer?.seekTo(chapterMs: timestampMs)
    }

    func setPlaybackSpeed(speed: Float) {
        mediaOverlayPlayer?.setPlaybackSpeed(speed: speed)
    }

    func skipForward() {
        if !skipPendingNarration(by: PlaybackSkip.shared.MS) { mediaOverlayPlayer?.skipForward() }
    }

    func skipBackward() {
        if !skipPendingNarration(by: -PlaybackSkip.shared.MS) { mediaOverlayPlayer?.skipBackward() }
    }

    private func skipPendingNarration(by deltaMs: Int64) -> Bool {
        guard let pending = pendingNarrationStart, pending.ticket.isCurrent() else { return false }
        let position = max(0, pending.positionMs ?? 0)
        let increment = min(deltaMs, Int64.max - position)
        // A whole-book restore may still be showing a different chapter's duration.
        let duration = totalProgressionRestoreID == nil ? mediaOverlayPlayer?.chapterState.durationMs : nil
        pendingNarrationStart?.positionMs = min(max(0, position + increment), duration ?? Int64.max)
        pendingNarrationStart?.clampToChapter = true
        return true
    }

    func playFromFragment(fragmentId: String, chapterHref: String?, ticket: IosNarrationTicket?) {
        guard let player = mediaOverlayPlayer, let ticket, ticket.isCurrent() else {
            return
        }

        pendingNarrationStart = nil
        let relativeHref: RelativeURL?
        if let href = chapterHref {
            relativeHref = RelativeURL(string: href)
        } else if let currentHref = navigatorViewController?.currentLocation?.href.relativeURL {
            relativeHref = currentHref
        } else {
            relativeHref = nil
        }

        player.play(
            chapterHref: relativeHref,
            initialFragmentId: fragmentId,
            initialProgression: nil,
            initialPositionMs: nil,
            ticket: ticket
        )
    }

    func updatePositionForFragment(fragmentId: String) {
        guard let player = mediaOverlayPlayer else {
            return
        }

        // The page is in another chapter than the player's: load that one. Decided by the page, as a
        // sentence read just after a jump can still be the old page's.
        if let pageHref = navigatorViewController?.currentLocation?.href.relativeURL,
           player.cueChapter(chapterHref: pageHref, fragmentId: fragmentId) {
            return
        }
        player.seekTo(fragmentId: fragmentId)
    }

    func cueChapterStart(chapterHref: String) -> Bool {
        guard let player = mediaOverlayPlayer, let href = RelativeURL(string: chapterHref) else { return false }
        player.cueChapterStart(chapterHref: href)
        return true
    }

    func setOnPlaybackStateChangedCallback(callback: ((PlaybackState) -> Void)?) {
        self.onPlaybackStateChangedCallback = callback
    }

    func setOnAudioLocatorChangedCallback(callback: ((AudioLocator) -> Void)?) {
        self.onAudioLocatorChangedCallback = callback
    }

    func setOnMediaPlayerReadyCallback(callback: (() -> Void)?) {
        self.onMediaPlayerReadyCallback = callback
    }

    func setOnChapterAudioCompletedCallback(callback: ((String) -> Void)?) {
        self.onChapterAudioCompletedCallback = callback
    }

    func clearAudioHighlight() {
        currentHighlightId = nil
        currentHighlightedLocator = nil
        navigatorViewController?.apply(decorations: [], in: "media-overlay")
    }

    func applyAudioHighlight(locator: AudioLocator) {
        guard let readiumLocator = readiumLocator(for: locator) else {
            return
        }
        applyHighlightDecoration(locator: readiumLocator)
    }

    /// The highlight without the page move: the reader turned the page by hand (RA-13). Not
    /// remembered as shown, so the next followed highlight of the same sentence still goes to it.
    func markAudioHighlight(locator: AudioLocator) {
        guard let navigator = navigatorViewController, let readiumLocator = readiumLocator(for: locator) else {
            return
        }
        currentHighlightId = nil
        currentHighlightedLocator = readiumLocator
        navigator.apply(decorations: createDecorations(for: readiumLocator), in: "media-overlay")
    }

    func goToAudioHighlight(locator: AudioLocator) {
        guard
            let navigator = navigatorViewController,
            let readiumLocator = readiumLocator(for: locator),
            let fragmentId = readiumLocator.locations.fragments.first
        else {
            return
        }
        currentHighlightId = Self.highlightId(fragmentId, readiumLocator)
        currentHighlightedLocator = readiumLocator
        navigator.apply(decorations: createDecorations(for: readiumLocator), in: "media-overlay")
        Task { @MainActor in
            discardLinkReturn()
            markReaderMove()
            _ = await navigator.go(to: readiumLocator, options: .init(animated: false))
            // Readium goes to the element's first rect; a sentence that starts a page can begin
            // with an empty rect at the end of the page before, which is where go(to:) stops.
            if case .success(let side) = await navigator.evaluateJavaScript(Self.sentencePageSideScript(fragmentId)),
               (side as? String) == "next" {
                _ = await navigator.goForward(options: .init(animated: false))
            }
        }
    }

    func returnToRecordedHighlight(locator: AudioLocator, allowPaused: Bool, onComplete: @escaping () -> Void) {
        cancelRecordedReturnHighlight()
        guard let navigator = navigatorViewController, let player = mediaOverlayPlayer,
              let ticket = player.playbackTicket, ticket.isCurrent(), allowPaused || player.isPlaying,
              let target = readiumLocator(for: locator), let fragment = target.locations.fragments.first else {
            onComplete()
            return
        }
        let playbackStateRevision = player.playbackStateRevision

        recordedReturnTask = Task { @MainActor [weak self, weak navigator, weak player] in
            defer { onComplete() }
            guard let self, let navigator, let player else { return }
            @MainActor func isCurrent() -> Bool {
                !Task.isCancelled && self.navigatorViewController === navigator &&
                    self.mediaOverlayPlayer === player && player.owns(ticket: ticket) && ticket.isCurrent() &&
                    player.playbackStateRevision == playbackStateRevision
            }
            guard isCurrent() else { return }
            self.discardLinkReturn()
            self.markReaderMove(cancelRecordedReturn: false)
            self.currentHighlightId = Self.highlightId(fragment, target)
            self.currentHighlightedLocator = target
            navigator.apply(decorations: self.createDecorations(for: target), in: "media-overlay")
            @MainActor func targetIsShown() -> Bool {
                navigator.currentLocation?.href.removingFragment().isEquivalentTo(target.href.removingFragment()) == true
            }
            guard await navigator.go(to: target, options: .init(animated: false)), isCurrent(), targetIsShown() else {
                return
            }
            if case .success(let side) = await navigator.evaluateJavaScript(Self.sentencePageSideScript(fragment)),
               (side as? String) == "next", isCurrent(), targetIsShown() {
                _ = await navigator.goForward(options: .init(animated: false))
            }
        }
    }

    func cancelRecordedReturnHighlight() {
        recordedReturnTask?.cancel()
        recordedReturnTask = nil
    }

    /// The sentence element and, for a sentence read in parts, the part shown (RA-59).
    private static func highlightId(_ fragmentId: String, _ locator: Locator) -> String {
        locator.text.highlight.map { fragmentId + "\u{1F}" + $0 } ?? fragmentId
    }

    /// "shown" when a non-empty line of the element is on the page, "next" when it starts after it.
    private static func sentencePageSideScript(_ id: String) -> String {
        let quoted = id.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "'", with: "\\'")
        return """
        (function() {
          var el = document.getElementById('\(quoted)');
          if (!el) return 'none';
          var w = window.innerWidth;
          var rects = Array.prototype.filter.call(el.getClientRects(), function(r) { return r.width > 1 && r.height > 1; });
          if (rects.length === 0) return 'none';
          if (rects.some(function(r) { return r.right > 1 && r.left < w - 1; })) return 'shown';
          return rects[0].left >= w - 1 ? 'next' : 'none';
        })()
        """
    }

    private func readiumLocator(for locator: AudioLocator) -> Locator? {
        guard let href = AnyURL(legacyHREF: locator.href) else {
            return nil
        }

        let fragmentId = locator.fragment
        let fragments = fragmentId.map {
            [$0]
        } ?? []
        // RA-59: a part of a split sentence is found by its text inside the element, as on Android.
        let quote = locator.textHighlight.flatMap { text in fragmentId.map { (text, $0) } }
        let readiumLocator = Locator(
            href: href,
            mediaType: MediaType(locator.type) ?? .html,
            title: locator.title,
            locations: Locator.Locations(
                fragments: fragments,
                progression: locator.progression?.doubleValue,
                totalProgression: locator.totalProgression?.doubleValue,
                position: locator.position.map {
                    Int($0.int32Value)
                },
                otherLocations: quote.map { ["cssSelector": "#\($0.1)"] } ?? [:]
                ),
            text: Locator.Text(after: quote == nil ? nil : locator.textAfter, before: quote == nil ? nil : locator.textBefore, highlight: quote?.0)
        )
        return readiumLocator
    }

    func enableSentenceTapDetection(script: String) {
        if navigatorViewController?.publication.metadata.layout == .fixed, fixedSentenceTapScript == nil {
            fixedSentenceTapScript = script
            for controller in fixedSentenceTapControllers.allObjects {
                addFixedSentenceTapScript(script, to: controller)
            }
        }
        evaluateJavaScript(script: script) { _ in }
    }

    private func addFixedSentenceTapScript(_ script: String, to controller: WKUserContentController) {
        let inResource = "if (window.top !== window) { \(script) }"
        controller.addUserScript(WKUserScript(source: inResource, injectionTime: .atDocumentEnd, forMainFrameOnly: false))
    }

    func evaluateJavaScript(script: String, callback: @escaping (String?) -> Void) {
        guard let navigator = navigatorViewController else {
            callback(nil)
            return
        }

        // EPUBNavigatorViewController provides evaluateJavaScript which returns Result<Any, Error>
        Task { @MainActor in
            let result = await navigator.evaluateJavaScript(script)
            switch result {
            case .success(let value):
                // Convert the result to a string
                if let stringValue = value as? String {
                    callback(stringValue)
                } else {
                    // For other types, convert to string representation
                    callback(String(describing: value))
                }
            case .failure(let error):
                print("JavaScript evaluation failed: \(error)")
                callback(nil)
            }
        }
    }

    /// Runs the script in the page the navigator keeps loaded for `href` beside the one shown (Readium reaches only the
    /// shown one); nil when that chapter is not loaded. Found by its URL among the navigator's web views, by the chapter's
    /// whole path below the publication's base (the same rule as `pickLoadedPage` in Kotlin), the visible one first.
    func evaluateJavaScriptIn(href: String, script: String, callback: @escaping (String?) -> Void) {
        Task { @MainActor in
            guard let navigator = navigatorViewController else {
                callback(nil)
                return
            }
            // A path as a list of names: fragment and query dropped, `.` and `..` resolved.
            func chapterKey(_ value: String, decode: Bool) -> String {
                let file = value.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
                let path = file.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
                var names: [String] = []
                for name in (decode ? (path.removingPercentEncoding ?? path) : path).split(separator: "/") {
                    if name == "." { continue }
                    if name == ".." { _ = names.popLast() } else { names.append(String(name)) }
                }
                return names.joined(separator: "/")
            }
            func collect(_ view: UIView) -> [WKWebView] {
                (view as? WKWebView).map { [$0] } ?? view.subviews.flatMap(collect)
            }
            func isVisible(_ webView: WKWebView) -> Bool {
                webView.window != nil && !webView.isHidden && webView.alpha > 0
                    && webView.convert(webView.bounds, to: navigator.view).intersects(navigator.view.bounds)
            }
            // Only a resource in view goes through the spread; any other (a preloaded chapter) falls to the lookup below.
            if navigator.publication.metadata.layout == .fixed,
               let target = AnyURL(legacyHREF: href),
               let resources = navigator.viewport?.readingOrder,
               let visible = resources.first(where: { $0.removingFragment().isEquivalentTo(target.removingFragment()) }),
               let arguments = try? JSONEncoder().encode([visible.string, script]) {
                let expression = "typeof spread === 'undefined' ? null : spread.eval(...\(String(decoding: arguments, as: UTF8.self)))"
                for wrapper in collect(navigator.view) where isVisible(wrapper) {
                    let result = try? await wrapper.evaluateJavaScript(expression)
                    guard self.navigatorViewController === navigator,
                          navigator.viewport?.readingOrder.map(\.string) == resources.map(\.string) else {
                        callback(nil)
                        return
                    }
                    if isVisible(wrapper), let text = result as? String {
                        callback(text)
                        return
                    }
                }
                // Nothing came back through the spread: try the lookup below rather than fail the page script.
            }
            let wanted = chapterKey(href, decode: true)
            let pages = collect(navigator.view).compactMap { webView -> (WKWebView, String, Bool)? in
                guard let path = webView.url?.path else { return nil }
                return (webView, chapterKey(path, decode: false), isVisible(webView))
            }
            // The base is what the shown page's path has before the shown chapter's own path.
            let shownKey = navigator.currentLocation.map { chapterKey($0.href.string, decode: true) } ?? ""
            let base = pages.first(where: { $0.2 && !shownKey.isEmpty && $0.1.hasSuffix(shownKey) })
                .map { String($0.1.dropLast(shownKey.count)) }
            let matching = pages.filter { page in
                guard !wanted.isEmpty else { return false }
                if let base = base { return page.1.hasPrefix(base) ? String(page.1.dropFirst(base.count)) == wanted : page.1 == wanted }
                return page.1 == wanted
            }
            guard let webView = (matching.first(where: { $0.2 }) ?? matching.first)?.0 else {
                callback(nil)
                return
            }
            webView.evaluateJavaScript(script) { value, _ in
                if let text = value as? String { callback(text) } else { callback(nil) }
            }
        }
    }

    // MARK: - Selection toolbar geometry

    /// Frame of the navigator's visible WebView relative to the navigator root, plus the root
    /// size, all in points. Kotlin maps rects measured inside the WebView onto the Compose
    /// space the selection toolbar is anchored in (mirrors the Android implementation).
    func webViewGeometry(callback: @escaping (EpubWebViewGeometry?) -> Void) {
        Task { @MainActor in
            guard let navigator = navigatorViewController else {
                callback(nil)
                return
            }

            // Readium pools two same-sized WebViews for page turns, so the largest one
            // carries the geometry both need; fall back to the first if none has area.
            var largest: WKWebView?
            var largestArea: CGFloat = 0
            var first: WKWebView?
            func visit(_ view: UIView) {
                if let webview = view as? WKWebView {
                    let area = webview.bounds.width * webview.bounds.height
                    if first == nil { first = webview }
                    if area > largestArea { largestArea = area; largest = webview }
                }
                view.subviews.forEach(visit)
            }
            visit(navigator.view)
            guard let webview = (largest ?? first) else {
                callback(nil)
                return
            }

            let frame = webview.convert(webview.bounds, to: navigator.view)
            callback(EpubWebViewGeometry(
                x: Double(frame.minX),
                y: Double(frame.minY),
                width: Double(frame.width),
                height: Double(frame.height),
                rootWidth: Double(navigator.view.bounds.width),
                rootHeight: Double(navigator.view.bounds.height)
            ))
        }
    }

    // MARK: - Private Media Overlay Helpers

    private func handlePlaybackStateChanged(_ state: MediaPlaybackState) {
        let playbackState = PlaybackState(
            isPlaying: state.isPlaying,
            currentPositionMs: state.currentPositionMs,
            durationMs: state.durationMs.map {
                KotlinLong(value: $0)
            }
        )
        onPlaybackStateChangedCallback?(playbackState)
    }

    // Kotlin lights the sentence and decides whether the page moves (IosBookController.showHighlight):
    // lit here too, a seek to a sentence begun on the page before went back to that page.
    private func handleLocatorChanged(_ locator: Locator, sentenceDurationMs: Int64) {
        notifyAudioLocatorChanged(locator, sentenceDurationMs: sentenceDurationMs)
    }

    private func notifyAudioLocatorChanged(_ locator: Locator, sentenceDurationMs: Int64) {
        guard let callback = onAudioLocatorChangedCallback else {
            return
        }

        let audioLocator = AudioLocator(
            href: locator.href.string,
            type: locator.mediaType.string,
            title: locator.title,
            progression: locator.locations.progression.map {
                KotlinDouble(value: $0)
            },
            position: locator.locations.position.map {
                KotlinInt(value: Int32($0))
            },
            totalProgression: locator.locations.totalProgression.map {
                KotlinDouble(value: $0)
            },
            fragment: locator.locations.fragments.first,
            sentenceDurationMs: sentenceDurationMs,
            textHighlight: nil,
            textBefore: nil,
            textAfter: nil
        )
        callback(audioLocator)
    }

    private func applyHighlightDecoration(locator: Locator) {
        guard let navigator = navigatorViewController else {
            return
        }

        guard let fragmentId = locator.locations.fragments.first else {
            return
        }

        // Skip if same fragment, and the same part of it (RA-59)
        let highlightId = Self.highlightId(fragmentId, locator)
        guard highlightId != currentHighlightId else {
            return
        }
        currentHighlightId = highlightId
        currentHighlightedLocator = locator

        // Create decorations based on the current highlight style
        let decorations = createDecorations(for: locator)

        // Apply decoration using Readium's Decoration API
        // EPUBNavigatorViewController conforms to DecorableNavigator
        navigator.apply(decorations: decorations, in: "media-overlay")

        // Navigate to the locator to ensure the highlighted text is visible on screen
        // This is especially important when seeking audio - the text should follow
        Task { @MainActor in
            self.discardLinkReturn()
            self.markReaderMove()
            _ = await navigator.go(to: locator, options: .init(animated: false))
        }
    }

    /// Creates decorations based on the current highlight style setting.
    /// Uses currentHighlightColor for highlight decorations and currentUnderlineColor for underline decorations.
    private func createDecorations(for locator: Locator) -> [Decoration] {
        switch currentHighlightStyle {
        case .highlight:
            return [
                Decoration(
                    id: "media-overlay-highlight",
                    locator: locator,
                    style: .highlight(tint: currentHighlightColor, isActive: false)
                )
            ]
        case .underline:
            return [
                Decoration(
                    id: "media-overlay-underline",
                    locator: locator,
                    style: .underline(tint: currentUnderlineColor, isActive: false)
                )
            ]
        case .highlightUnderline:
            return [
                Decoration(
                    id: "media-overlay-highlight",
                    locator: locator,
                    style: .highlight(tint: currentHighlightColor, isActive: false)
                ),
                Decoration(
                    id: "media-overlay-underline",
                    locator: locator,
                    style: .underline(tint: currentUnderlineColor, isActive: false)
                )
            ]
        }
    }
}

// MARK: - EPUBNavigatorDelegate

/// Sees every touch on the page and lets it through: a page move right after one is the reader's
/// hand (a swipe, a link), not a layout pass. Read aloud's reopen landing ends on it (round 4, finding 1).
final class PageTouchObserver: UIGestureRecognizer, UIGestureRecognizerDelegate {
    var onTouchEnded: (() -> Void)?
    var onTouchBegan: (() -> Void)?
    var onSwipe: ((CGFloat, CGFloat) -> Bool)?
    private var singleTouch = false
    private var swipeOrigin = CGPoint.zero
    /// A tap Readium drops: its tap recogniser fails a touch that moves more than 1 pt between two
    /// events, which a finger often does. UIKit's own taps allow 10 pt and about half a second.
    var onLooseTap: ((CGPoint) -> Void)?
    private var start: (point: CGPoint, time: TimeInterval)?
    private var last = CGPoint.zero
    private var readiumDrops = false
    private var tooFar = false

    init() {
        super.init(target: nil, action: nil)
        cancelsTouchesInView = false
        delaysTouchesBegan = false
        delaysTouchesEnded = false
        delegate = self
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        super.touchesBegan(touches, with: event)
        onTouchBegan?()
        guard start == nil, touches.count == 1, let touch = touches.first, (event.allTouches?.count ?? 1) == 1 else {
            tooFar = true
            singleTouch = false
            return
        }
        singleTouch = true
        last = touch.location(in: view)
        swipeOrigin = last
        start = (last, touch.timestamp)
        readiumDrops = false
        tooFar = false
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent) {
        super.touchesMoved(touches, with: event)
        guard let start, let point = touches.first?.location(in: view) else { return }
        readiumDrops = readiumDrops || abs(point.x - last.x) > 1 || abs(point.y - last.y) > 1
        let dx = point.x - start.point.x
        let dy = point.y - start.point.y
        tooFar = tooFar || hypot(dx, dy) > 10
        let swipeX = point.x - swipeOrigin.x
        let swipeY = point.y - swipeOrigin.y
        if singleTouch, (event.allTouches?.count ?? 1) == 1, max(abs(swipeX), abs(swipeY)) >= 24,
           onSwipe?(swipeX, swipeY) == true {
            swipeOrigin = point
        }
        last = point
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent) {
        if let start, readiumDrops, !tooFar, let touch = touches.first, touch.timestamp - start.time < 0.5 {
            onLooseTap?(touch.location(in: view))
        }
        onTouchEnded?()
        state = .failed
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent) {
        onTouchEnded?()
        state = .failed
    }

    override func reset() {
        super.reset()
        start = nil
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool {
        true
    }
}

extension ReadiumEpubReaderBridge: EPUBNavigatorDelegate {
    /// Our own toolbar replaces the system edit menu; Kotlin asks the page for the selection.
    func navigator(_ navigator: SelectableNavigator, shouldShowMenuForSelection selection: Selection) -> Bool {
        onSelectionChangedCallback?(KotlinBoolean(value: true))
        return false
    }

    /// Clean taps on the reader content, seen with the full native touch sequence (unlike
    /// Compose, which only observes the first ~150 ms of interop touches). Long presses that
    /// start text selection arrive as touch cancellations natively, so they never emit a tap.
    func navigator(_ navigator: any VisualNavigator, didTapAt point: CGPoint) {
        emitReaderTap(at: point, in: navigator)
    }

    fileprivate func emitReaderTap(at point: CGPoint, in navigator: any VisualNavigator) {
        guard
            let root = (navigator as? UIViewController)?.view,
            root.bounds.width > 0,
            root.bounds.height > 0
        else { return }
        onReaderTapCallback?(NativeReaderTap(
            xFraction: Double(point.x / root.bounds.width),
            yFraction: Double(point.y / root.bounds.height),
            mouse: false
        ))
    }

    func navigator(_ navigator: any Navigator, presentExternalURL url: URL) {
        guard let source = navigator as? UIViewController,
              source === navigatorViewController || source === pdfNavigator,
              source.viewIfLoaded?.window != nil,
              source.presentedViewController == nil
        else { return }

        let presentation = ReaderLinkPresentationKt.readerExternalLinkPresentation(scheme: url.scheme)
        if presentation == .inAppBrowser {
            source.present(SFSafariViewController(url: url), animated: true)
        } else if presentation == .confirmOutsideApp {
            ReaderLinkPresentationKt.readerExternalLinkPrompt { [weak self, weak source] prompt, _ in
                Task { @MainActor in
                    guard let self, let source, let prompt,
                          source === self.navigatorViewController || source === self.pdfNavigator,
                          source.viewIfLoaded?.window != nil,
                          source.presentedViewController == nil
                    else { return }

                    let alert = UIAlertController(title: prompt.title, message: nil, preferredStyle: .alert)
                    alert.addAction(UIAlertAction(title: prompt.cancelLabel, style: .cancel))
                    alert.addAction(UIAlertAction(title: prompt.openLabel, style: .default) { _ in
                        UIApplication.shared.open(url)
                    })
                    source.present(alert, animated: true)
                }
            }
        }
    }

    func navigator(_ navigator: any Navigator, presentError error: NavigatorError) {
        print("Navigator error: \(error)")
    }

    func navigator(_ navigator: any Navigator, didFailToLoadResourceAt href: RelativeURL, withError error: ReadError) {
        print("Failed to load resource at \(href): \(error)")
    }

    /// Every page the navigator makes gets the chosen alignment as it finishes loading (QA-BUG-0166).
    func navigator(_ navigator: EPUBNavigatorViewController, setupUserScripts userContentController: WKUserContentController) {
        let script = pageTypographyScript(for: navigator)
        userContentController.addUserScript(WKUserScript(source: script, injectionTime: .atDocumentEnd, forMainFrameOnly: true))
        if navigator.publication.metadata.layout == .fixed {
            fixedSentenceTapControllers.add(userContentController)
            if let fixedSentenceTapScript {
                addFixedSentenceTapScript(fixedSentenceTapScript, to: userContentController)
            }
        }
        let generation = openGeneration
        ReaderContactLinkMessageHandler.install(in: userContentController) { [weak self, weak navigator] url in
            guard let self, let navigator, self.openGeneration == generation else { return }
            self.navigator(navigator, presentExternalURL: url)
        }
        userContentController.add(ReaderSentenceTapMessageHandler { [weak self, weak navigator] message, fragmentId in
            guard let self, let navigator, self.navigatorViewController === navigator, self.openGeneration == generation else { return }
            let resourceHref = ReaderSentenceTapMessageHandler.fixedResourceHref(message, in: navigator)
            guard message.frameInfo.isMainFrame || resourceHref != nil else { return }
            self.onSentenceTapCallback?(fragmentId, resourceHref)
        }, name: "SentenceTap")
    }

    /// Cross-resource jumps still land twice so the fragment is positioned after layout (QA-BUG-0172).
    func navigator(_ navigator: any VisualNavigator, shouldNavigateToLink link: Link) -> Bool {
        let target = link.url()
        let file = target.removingFragment()
        // Readium cannot go() to a resource outside the reading order, even if the manifest knows it.
        guard let epub = navigator as? EPUBNavigatorViewController, navigatorViewController === epub,
              let resource = publication?.readingOrder.firstWithHREF(file), let type = resource.mediaType else { return true }
        let shown = epub.currentLocation?.href ?? lastLocationHref
        let inCurrentFile = shown?.removingFragment().isEquivalentTo(file) == true
        let fragment = target.fragment
        let place = Locator(
            href: file, mediaType: type, title: resource.title ?? link.title,
            locations: Locator.Locations(fragments: fragment.map { [$0] } ?? [], progression: fragment == nil ? 0.0 : nil)
        )
        cancelLinkMove()
        jumpTask?.cancel()
        cancelRestoreForNavigation()
        markReaderMove()
        linkStartedAt = Date()
        let pending = lastReportedLocation.map { LinkReturn(origin: $0, file: file) }
        linkTask = Task { @MainActor [weak self, weak epub] in
            guard let self, let epub, !Task.isCancelled, self.navigatorViewController === epub else { return }
            self.pendingLinkReturn = pending
            defer {
                if let pending { self.finishLinkReturn(pending, in: epub) }
            }
            if inCurrentFile {
                _ = await epub.go(to: link)
            } else {
                await self.land(on: place)
            }
            // Readium publishes its actual viewport asynchronously after the accepted jump.
            if let pending, pending.accepted, self.pendingLinkReturn === pending {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
            }
        }
        return false
    }

    func navigator(_ navigator: any Navigator, didJumpTo locator: Locator) {
        guard let pending = pendingLinkReturn, let epub = navigator as? EPUBNavigatorViewController,
              navigatorViewController === epub, locator.href.removingFragment().isEquivalentTo(pending.file) else { return }
        pending.accepted = true
        if pending.changedPlace { finishLinkReturn(pending, in: epub) }
    }

    private func cancelLinkMove() {
        linkTask?.cancel()
        discardLinkReturn()
    }

    private func discardLinkReturn() {
        if let pending = pendingLinkReturn, let navigator = navigatorViewController {
            pending.accepted = false
            finishLinkReturn(pending, in: navigator)
        }
    }

    private func finishLinkReturn(_ pending: LinkReturn, in navigator: EPUBNavigatorViewController) {
        guard pendingLinkReturn === pending else { return }
        pendingLinkReturn = nil
        guard let location = pending.location else { return }
        if pending.accepted && pending.changedPlace { onLinkJumpCallback?(positionLocator(from: pending.origin)) }
        reportPosition(location, from: navigator)
    }

    private func receiveLinkPosition(_ locator: Locator, from navigator: any Navigator) {
        if let pending = pendingLinkReturn, let epub = navigator as? EPUBNavigatorViewController,
           navigatorViewController === epub {
            pending.location = locator
            pending.visibleResources = epub.viewport?.readingOrder ?? []
            if pending.accepted && pending.changedPlace { finishLinkReturn(pending, in: epub) }
            return
        }
        reportPosition(locator, from: navigator)
    }

    func navigator(_ navigator: any Navigator, locationDidChange locator: Locator) {
        if let epub = navigator as? EPUBNavigatorViewController, navigatorViewController === epub {
            startPendingNarration(at: locator)
        }
        lastLocationHref = locator.href
        // A page turn inside the resource needs nothing (the page keeps its alignment itself); scrolling reports often.
        if alignedHref != locator.href.string {
            alignedHref = locator.href.string
            applyTextAlign(afterNanos: 0)
        }
        scheduleSavedResync()
        // Update chapter duration if chapter changed
        if let chapterHref = locator.href.relativeURL,
           chapterHref.removingFragment() != currentChapterHref?.removingFragment() {
            currentChapterHref = chapterHref
            Task {
                await mediaOverlayPlayer?.prepareChapterDuration(chapterHref: chapterHref)
            }
        }

        // Places reported after the page changed size, until a touch or a Parrot move, are a
        // relayout, not reading: not saved. shortcut: after a rotation too, the place shown is
        // saved only from the next touch or Parrot move (a page turn, a jump, read aloud).
        let pageSize = (navigator as? UIViewController)?.view.bounds.size
        if let readingPageSize, readingPageSize != pageSize { relayoutPending = true }
        readingPageSize = pageSize
        if relayoutPending { return }
        receiveLinkPosition(locator, from: navigator)
    }

    private func positionLocator(from locator: Locator, cssSelector: String? = nil) -> PositionLocator {
        PositionLocator(
            href: locator.href.string,
            type: locator.mediaType.string,
            title: locator.title,
            progression: locator.locations.progression.map {
                KotlinDouble(value: $0)
            },
            position: locator.locations.position.map {
                KotlinInt(value: Int32($0))
            },
            totalProgression: locator.locations.totalProgression.map {
                KotlinDouble(value: $0)
            },
            cssSelector: cssSelector ?? locator.locations.otherLocations["cssSelector"] as? String
        )
    }

    private func reportPosition(_ locator: Locator, from navigator: any Navigator) {
        guard let callback = onPositionChangedCallback else { return }
        lastReportedLocation = locator
        callback(positionLocator(from: locator))

        Task { [weak self] in
            guard let self = self,
                  let epubNavigator = navigator as? EPUBNavigatorViewController else {
                return
            }

            let enrichedLocator = await epubNavigator.firstVisibleElementLocator()

            if self.navigatorViewController === epubNavigator, self.lastReportedLocation == locator,
               let cssSelector = enrichedLocator?.locations.otherLocations["cssSelector"] as? String {
                callback(self.positionLocator(from: locator, cssSelector: cssSelector))
            }
        }
    }
}

// The PDF navigator reports taps and places through the same delegate methods as EPUB's.
extension ReadiumEpubReaderBridge: PDFNavigatorDelegate {}

// MARK: - EpubReaderSettings Extension

extension EpubReaderSettings {
    /// Converts reader settings to Readium EPUBPreferences.
    /// This is used both for initial preferences and dynamic updates.
    /// The choices themselves are made in Kotlin (ReadiumChoices); this only names them in Readium's types.
    func toEpubPreferences() -> EPUBPreferences {
        return EPUBPreferences(
            backgroundColor: matchAppBackgroundArgb.map { ReadiumNavigator.Color(rawValue: Int($0.intValue) & 0xFFFFFF) },
            columnCount: columnCountToReadium(),
            fontFamily: readiumFontFamily.map { FontFamily(rawValue: $0) },
            fontSize: fontSize,
            fontWeight: readiumFontWeight?.doubleValue,
            hyphens: phoneHyphenationEnabled ? true : nil,
            lineHeight: Double(lineHeight),
            pageMargins: pageMargins,
            paragraphSpacing: paragraphSpacing,
            publisherStyles: publisherStyles,
            scroll: scrollMode?.boolValue,
            textAlign: textAlignToReadium(),
            textNormalization: textNormalization,
            theme: themeToReadium()
        )
    }

    var phoneHyphenationEnabled: Bool {
        ReadiumChoicesKt.readerPrefersHyphensOnPhone(
            textAlign: textAlign,
            phone: UIDevice.current.userInterfaceIdiom == .phone,
            publisherStyles: publisherStyles
        )
    }

    /// Pages side by side for a reflowable book, resolved in Kotlin (IosBookController.setPagesShown);
    /// nil leaves Readium's own rule. Fixed-layout books and PDFs ignore it.
    private func columnCountToReadium() -> ColumnCount? {
        switch pagesPerScreen?.intValue {
        case 1: return .one
        case 2: return .two
        default: return nil
        }
    }

    /// Converts theme string to Readium's Theme enum.
    /// Kotlin resolves SYSTEM (Match app) to LIGHT or DARK from the app theme before it gets here.
    private func themeToReadium() -> Theme? {
        switch theme {
        case "LIGHT":
            return .light
        case "DARK":
            return .dark
        case "SEPIA":
            return .sepia
        case "SYSTEM":
            return nil // not sent by Kotlin any more
        default:
            return nil
        }
    }

    /// Converts textAlign string to Readium's TextAlignment enum.
    private func textAlignToReadium() -> TextAlignment {
        switch textAlign {
        case "START":
            return .start
        case "END":
            return .end
        case "CENTER":
            return .center
        case "JUSTIFY":
            return .justify
        default:
            return .start
        }
    }
}
