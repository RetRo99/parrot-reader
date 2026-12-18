import BackgroundTasks
import ComposeApp
import Foundation
import UIKit

/// Preparing chapter audio while Parrot is not on screen (plan 3.7, design D2).
///
/// - `com.retro99.parrot.tts-prepare`: a `BGProcessingTask` that needs external power. iOS runs
///   it when the phone is idle and charging; it prepares the queue, then the automatic chapters.
///   Its expiration cancels the running sentence; the queue keeps the job.
/// - iOS 26: `BGContinuedProcessingTask` for a chapter asked for by hand, with iOS's own progress.
enum ChapterPreparationTasks {
    static let processingIdentifier = "com.retro99.parrot.tts-prepare"
    static let continuedIdentifier = "com.retro99.parrot.tts-prepare-chapter"

    /// Before the app finishes launching, as `sync-recovery` is.
    static func register() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: processingIdentifier, using: nil) { task in
            guard let task = task as? BGProcessingTask else {
                task.setTaskCompleted(success: false)
                return
            }
            handle(task)
        }
        if #available(iOS 26, *) {
            ContinuedPreparationBridge.registerHandler()
            PreparationContinuedTaskRegistry.shared.register(bridge: ContinuedPreparationBridge.shared)
        }
        // The scene lifecycle does not call the app delegate's applicationDidEnterBackground.
        NotificationCenter.default.addObserver(
            forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main
        ) { _ in scheduleIfNeeded() }
    }

    /// On leaving the app: only while there is something to prepare.
    static func scheduleIfNeeded() {
        IosPreparationBackground.companion.shouldSchedule { should in
            guard should.boolValue else { return }
            let request = BGProcessingTaskRequest(identifier: processingIdentifier)
            request.requiresExternalPower = true
            request.requiresNetworkConnectivity = false
            do {
                try BGTaskScheduler.shared.submit(request)
            } catch {
                // The Simulator refuses BGTaskScheduler; a phone refuses it with Background App Refresh off.
                print("tts-prepare not scheduled: \(error)")
            }
        }
    }

    private static func handle(_ task: BGProcessingTask) {
        let completion = OnceCompletion { success in task.setTaskCompleted(success: success) }
        task.expirationHandler = {
            DispatchQueue.main.async {
                IosPreparationBackground.companion.expireProcessingTask()
                completion.complete(false)
            }
        }
        DispatchQueue.main.async {
            // A background launch has no window, so nothing has started the app's graph yet.
            MainViewControllerKt.ensureKoin()
            IosPreparationBackground.companion.runProcessingTask { ok in
                completion.complete(ok.boolValue)
                scheduleIfNeeded()
            }
        }
    }
}

private final class OnceCompletion {
    private let lock = NSLock()
    private var done = false
    private let body: (Bool) -> Void

    init(_ body: @escaping (Bool) -> Void) { self.body = body }

    func complete(_ success: Bool) {
        lock.lock()
        guard !done else { lock.unlock(); return }
        done = true
        lock.unlock()
        body(success)
    }
}

@available(iOS 26, *)
private final class ContinuedPreparationBridge: NSObject, PreparationContinuedTaskBridge {
    static let shared = ContinuedPreparationBridge()
    private var task: BGContinuedProcessingTask?
    private var completion: OnceCompletion?

    static func registerHandler() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: ChapterPreparationTasks.continuedIdentifier, using: nil) { task in
            guard let task = task as? BGContinuedProcessingTask else {
                task.setTaskCompleted(success: false)
                return
            }
            DispatchQueue.main.async { shared.attach(task) }
        }
    }

    private func attach(_ task: BGContinuedProcessingTask) {
        self.task = task
        completion = OnceCompletion { success in task.setTaskCompleted(success: success) }
        task.expirationHandler = { [weak self] in
            DispatchQueue.main.async {
                PreparationContinuedTaskRegistry.shared.expired()
                self?.completion?.complete(false)
                self?.task = nil
            }
        }
    }

    /// The words come from the app's strings, in its language (Kotlin: PreparationTaskWords).
    func begin(title: String, subtitle: String) -> Bool {
        let request = BGContinuedProcessingTaskRequest(
            identifier: ChapterPreparationTasks.continuedIdentifier,
            title: title,
            subtitle: subtitle
        )
        request.strategy = .fail
        do {
            try BGTaskScheduler.shared.submit(request)
            return true
        } catch {
            return false
        }
    }

    func update(title: String, subtitle: String, done: Int64, total: Int64) {
        guard let task else { return }
        task.progress.totalUnitCount = total
        task.progress.completedUnitCount = done
        task.updateTitle(title, subtitle: subtitle)
    }

    func end(success: Bool) {
        completion?.complete(success)
        completion = nil
        task = nil
    }
}
