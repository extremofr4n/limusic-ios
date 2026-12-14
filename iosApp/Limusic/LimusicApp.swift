import SwiftUI
import UIKit
import ComposeApp

@main
struct LimusicApp: App {
    var body: some Scene {
        WindowGroup {
            ComposeRoot()
                .ignoresSafeArea(.all)
                // limusic:// links (Discord sign-in redirect, shared tracks, room invites) reach the
                // Kotlin router through MainViewControllerKt, which stores them until Compose is up.
                .onOpenURL { url in
                    if url == WidgetSnapshot.openURL { return }
                    MainViewControllerKt.handleOpenUrl(url: url.absoluteString)
                }
        }
    }
}

/// Hosts the shared Compose UI; `MainViewControllerKt` is the Kotlin file's generated class.
struct ComposeRoot: UIViewControllerRepresentable {
    final class Coordinator { var widgetToken: Int64? }
    func makeCoordinator() -> Coordinator { Coordinator() }
    func makeUIViewController(context: Context) -> UIViewController {
        context.coordinator.widgetToken = NowPlayingBridgeKt.setNowPlayingWidgetObserver(observer: WidgetSnapshotPublisher.shared)
        return MainViewControllerKt.MainViewController()
    }

    static func dismantleUIViewController(_ controller: UIViewController, coordinator: Coordinator) {
        if let token = coordinator.widgetToken { NowPlayingBridgeKt.clearNowPlayingWidgetObserver(token: token) }
        coordinator.widgetToken = nil
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
