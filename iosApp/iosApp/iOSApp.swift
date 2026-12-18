import SwiftUI
import FirebaseCore
import ComposeApp
import BackgroundTasks

private let syncRecoveryTaskIdentifier = "com.retro99.parrot.sync-recovery"

private final class SyncRecoveryTaskCompletion {
    private let task: BGProcessingTask
    private let lock = NSLock()
    private var hasCompleted = false

    init(task: BGProcessingTask) {
        self.task = task
    }

    func complete(success: Bool) {
        lock.lock()
        guard !hasCompleted else {
            lock.unlock()
            return
        }
        hasCompleted = true
        lock.unlock()
        task.setTaskCompleted(success: success)
    }
}

class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        FirebaseApp.configure()

        registerSyncRecoveryTask()
        scheduleSyncRecovery()
        ChapterPreparationTasks.register()

        // Register the EPUB reader bridge for iOS Readium integration
        EpubReaderBridgeRegistry.shared.register(bridge: ReadiumEpubReaderBridge())
        EpubMetadataBridgeRegistry.shared.register(bridge: ReadiumEpubMetadataBridge())
        AudiobookNowPlayingRegistry.shared.register(bridge: AudiobookNowPlayingBridge())
        ReadAloudNowPlayingRegistry.shared.register(bridge: ReadAloudNowPlayingBridge())
        #if DEBUG
        // -ParrotPackHost http://localhost:<port>/ : voice packs from this Mac, not the GitHub release.
        TtsModelManager.Companion.shared.debugPackHost = UserDefaults.standard.string(forKey: "ParrotPackHost")
        IosVoicePackSelfTest.shared.runIfRequested()
        IosSupertonicPackSelfTest.shared.runIfRequested()
        #endif
        #if DEBUG
        IosKokoroSelfTest.shared.runIfRequested()
        IosSupertonicSelfTest.shared.runIfRequested()
        IosReadAloudPlayerSelfTest.shared.runIfRequested()
        IosReadAloudSelfTest.shared.runIfRequested()
        IosPreparedPlaybackSelfTest.shared.runIfRequested()
        IosPrepareOnSelfTest.shared.runIfRequested()
        CoverSelfTest.runIfRequested()
        #endif

        return true
    }

    // Book downloads run on a background URLSession; iOS wakes the app here when they finish.
    func application(
        _ application: UIApplication,
        handleEventsForBackgroundURLSession identifier: String,
        completionHandler: @escaping () -> Void
    ) {
        if !BackgroundDownloadBridge.shared.handleEvents(identifier: identifier, completion: completionHandler) {
            completionHandler()
        }
    }

    func applicationDidEnterBackground(_ application: UIApplication) {
        scheduleSyncRecovery()
    }

    private func registerSyncRecoveryTask() {
        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: syncRecoveryTaskIdentifier,
            using: nil,
        ) { task in
            guard let processingTask = task as? BGProcessingTask else {
                task.setTaskCompleted(success: false)
                return
            }
            self.handleSyncRecovery(processingTask)
        }
    }

    private func handleSyncRecovery(_ task: BGProcessingTask) {
        scheduleSyncRecovery()
        let completion = SyncRecoveryTaskCompletion(task: task)
        task.expirationHandler = {
            SyncTriggerBridge.shared.cancelRecovery()
            completion.complete(success: false)
        }
        SyncTriggerBridge.shared.onRecovery { success in
            completion.complete(success: success.boolValue)
        }
    }

    private func scheduleSyncRecovery() {
        let request = BGProcessingTaskRequest(identifier: syncRecoveryTaskIdentifier)
        request.requiresNetworkConnectivity = true
        request.requiresExternalPower = false
        try? BGTaskScheduler.shared.submit(request)
    }
}

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) var delegate

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}
