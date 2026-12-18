import UIKit
import SwiftUI
import ComposeApp
import Network

private final class SyncConnectivityObserver {
    private let monitor = NWPathMonitor()
    private let queue = DispatchQueue(label: "com.retro99.parrot.connectivity")
    private var previousStatus: NWPath.Status?
    private var isStarted = false

    init() {
        monitor.pathUpdateHandler = { [weak self] path in
            let wasDisconnected = self?.previousStatus.map { $0 != .satisfied } ?? false
            self?.previousStatus = path.status
            if wasDisconnected && path.status == .satisfied {
                DispatchQueue.main.async {
                    SyncTriggerBridge.shared.onConnectivityRestored()
                }
            }
        }
    }

    func start() {
        guard !isStarted else { return }
        isStarted = true
        monitor.start(queue: queue)
    }

    deinit {
        monitor.cancel()
    }
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

struct ContentView: View {
    @Environment(\.scenePhase) private var scenePhase
    @State private var connectivityObserver = SyncConnectivityObserver()
    @State private var didRequestStartupSync = false
    @State private var didRequestBackgroundSync = false

    var body: some View {
        ComposeView()
            .ignoresSafeArea()
            .onAppear {
                connectivityObserver.start()
                if !didRequestStartupSync {
                    didRequestStartupSync = true
                    SyncTriggerBridge.shared.onStartup()
                }
                ContinueReadingWidgetWriter.start()
                #if DEBUG
                // `-ParrotOpenURL parrot://reader?...`: a URL through the same handler as onOpenURL,
                // without the "Open in Parrot?" prompt `simctl openurl` shows.
                if let uri = UserDefaults.standard.string(forKey: "ParrotOpenURL"), let url = URL(string: uri) {
                    NSLog("ParrotOpenURL: %@", uri)
                    Self.handleOpenURL(url)
                }
                #endif
            }
            .onOpenURL(perform: Self.handleOpenURL)
            .onChange(of: scenePhase) { oldPhase, newPhase in
                if newPhase == .active && oldPhase != .active {
                    didRequestBackgroundSync = false
                    SyncTriggerBridge.shared.onForeground()
                }
                if newPhase == .background && !didRequestBackgroundSync {
                    didRequestBackgroundSync = true
                    SyncTriggerBridge.shared.onBackground()
                    ContinueReadingWidgetBridge.shared.refresh()
                }
            }
    }

    /** Every URL the app is opened with: a book file ("Open in Parrot"), Dropbox and other OAuth redirects, then the Continue reading widget's tap. */
    static func handleOpenURL(_ url: URL) {
        if url.isFileURL {
            importIncomingBook(url)
            return
        }
        let uri = url.absoluteString
        // Dropbox's own address (parrot://dropbox/callback) overlaps none of the others; a stray one is swallowed here, never read as a reader link.
        if DropboxOAuthCallbackBridge.shared.handleRedirect(uri: uri) {
            return
        }
        let handledByStorytellerOAuth = StorytellerOAuthCallbackRegistry.shared.handleRedirect(
            uri: uri
        )
        if !handledByStorytellerOAuth && !CloudOAuthCallbackBridge.shared.handleRedirect(uri: uri) {
            // The Continue reading widget's tap: parrot://reader?...
            let handled = ContinueReadingWidgetBridge.shared.handleDeepLink(uri: uri)
            NSLog("ContinueReadingWidget: open URL %@ handled=%@", uri, handled ? "true" : "false")
        }
    }

    /**
     * "Open in Parrot" from Files or another app (Info.plist CFBundleDocumentTypes): the file is
     * opened in place, so it is copied into a folder of its own under tmp while access lasts, and
     * IncomingBookBridge imports the copy as the library's Files button would, then opens it.
     */
    static func importIncomingBook(_ url: URL) {
        NSLog("IncomingBook: %@", url.lastPathComponent)
        DispatchQueue.global(qos: .userInitiated).async {
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            let fileManager = FileManager.default
            let folder = fileManager.temporaryDirectory
                .appendingPathComponent("Incoming", isDirectory: true)
                .appendingPathComponent(UUID().uuidString, isDirectory: true)
            let copy = folder.appendingPathComponent(url.lastPathComponent)
            // Another app's "Copy to Parrot" leaves its copy in the app's own Documents/Inbox: ours is
            // enough, on success and on failure. A file opened in place from any other folder, even one
            // named Inbox, is the user's own and stays.
            let ownInbox = fileManager.urls(for: .documentDirectory, in: .userDomainMask).first?
                .appendingPathComponent("Inbox", isDirectory: true).resolvingSymlinksInPath().standardizedFileURL
            let inOwnInbox = ownInbox != nil
                && url.deletingLastPathComponent().resolvingSymlinksInPath().standardizedFileURL == ownInbox
            defer { if inOwnInbox { try? fileManager.removeItem(at: url) } }
            do {
                try fileManager.createDirectory(at: folder, withIntermediateDirectories: true)
                try fileManager.copyItem(at: url, to: copy)
            } catch {
                NSLog("IncomingBook: copy failed %@", error.localizedDescription)
                try? fileManager.removeItem(at: folder)
                DispatchQueue.main.async { IncomingBookBridge.shared.reportCopyFailure(name: url.lastPathComponent) }
                return
            }
            DispatchQueue.main.async {
                IncomingBookBridge.shared.importBook(path: copy.path, name: url.lastPathComponent)
            }
        }
    }
}
