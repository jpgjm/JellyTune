import SwiftUI
import UIKit
import JellyTuneShared

@main
struct JellyTuneApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate

    var body: some Scene {
        WindowGroup {
            ComposeView().ignoresSafeArea(.all)
        }
    }
}

/// Receives the background URLSession events (downloads that finished while the app was suspended or not running).
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        handleEventsForBackgroundURLSession identifier: String,
        completionHandler: @escaping () -> Void
    ) {
        MainViewControllerKt.onBackgroundSessionEvents(completion: completionHandler)
    }
}

/// Hosts the shared Compose UI. The edge swipe goes back (Compose's UIKitBackGestureRecognizer -> NavDisplay).
private struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
