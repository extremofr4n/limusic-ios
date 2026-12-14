import Foundation
import SwiftUI
import UIKit
import ComposeApp

@main
struct LimusicApp: App {
    @UIApplicationDelegateAdaptor(DownloadAppDelegate.self) private var downloadDelegate
    var body: some Scene {
        WindowGroup {
            ComposeRoot()
                .ignoresSafeArea(.all)
                // limusic:// links (Discord sign-in redirect, shared tracks, room invites) reach the
                // Kotlin router through MainViewControllerKt, which stores them until Compose is up.
                .onOpenURL { url in
                    MainViewControllerKt.handleOpenUrl(url: url.absoluteString)
                }
        }
    }
}

/// Hosts the shared Compose UI; `MainViewControllerKt` is the Kotlin file's generated class.
struct ComposeRoot: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

final class DownloadAppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication,
                     handleEventsForBackgroundURLSession identifier: String,
                     completionHandler: @escaping () -> Void) {
        MainViewControllerKt.handleBackgroundDownloads(identifier: identifier, completion: DownloadCompletion(completionHandler))
    }
}

/// Kotlin retains this object until the background event drain. UIKit completion is once, on main.
final class DownloadCompletion: NSObject, BackgroundDownloadCompletion {
    private var callback: (() -> Void)?
    init(_ callback: @escaping () -> Void) { self.callback = callback; super.init() }
    func complete() {
        DispatchQueue.main.async {
            guard let callback = self.callback else { return }
            self.callback = nil
            callback()
        }
    }
}
