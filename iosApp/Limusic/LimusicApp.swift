import Foundation
import Network
import SwiftUI
import UIKit
import ComposeApp

@main
struct LimusicApp: App {
    @UIApplicationDelegateAdaptor(DownloadAppDelegate.self) private var downloadDelegate

    @StateObject private var durationDiagnostics = DurationDiagnosticsPresentation()

    static var isAudioTestHost: Bool {
        #if DEBUG && targetEnvironment(simulator)
        ProcessInfo.processInfo.environment["LIMUSIC_AUDIO_TEST_HOST"] == "1"
        #else
        false
        #endif
    }

    var body: some Scene {
        WindowGroup {
            if Self.isAudioTestHost {
                Color.clear
            } else {
                ComposeRoot()
                    .ignoresSafeArea(.all)
                    .overlay {
                        if #available(iOS 18.0, *) { LyricsTranslationSessionHost().allowsHitTesting(false) }
                    }
                    .onAppear {
                        PlaybackDurationDiagnosticsKt.installPlaybackDurationDiagnostics(presenter: durationDiagnostics)
                    }
                    .sheet(isPresented: $durationDiagnostics.isPresented) {
                        DurationDiagnosticsView()
                    }
                    // limusic:// links (Discord sign-in redirect, shared tracks, room invites) reach the
                    // Kotlin router through MainViewControllerKt, which stores them until Compose is up.
                    .onOpenURL { url in
                        if url == WidgetSnapshot.openURL { return }
                        MainViewControllerKt.handleOpenUrl(url: url.absoluteString)
                    }
            }
        }
    }
}

/// Hosts the shared Compose UI; `MainViewControllerKt` is the Kotlin file's generated class.
struct ComposeRoot: UIViewControllerRepresentable {
    final class Coordinator { var widgetToken: Int64? }
    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIViewController(context: Context) -> UIViewController {
        _ = PlaybackReachability.shared
        // Must run before Kotlin builds the playback backend: the equalizer renderer is installed
        // once, and every AVPlayerItem the player creates afterwards asks for its curve.
        PlaybackIntentRouter.perform = { action in
            NowPlayingBridgeKt.performNowPlayingCommand(command: action)
        }
        if #available(iOS 18.0, *) {
            NativeLyricsTranslationKt.installLyricsTranslator(host: OnDeviceLyricsTranslator.shared)
        }
        PlaybackDurationDiagnosticsKt.installPlaybackTimingAnalyzer(analyzer: PlaybackTimingHost.shared)
        NativeAudioEffectsKt.installNativeSignalAnalyzer(analyzer: NativeSignalHost.shared)
        NativeAudioEffectsKt.installNativeEqualizer(renderer: NativeEqualizerHost.shared)
        context.coordinator.widgetToken = NowPlayingBridgeKt.setNowPlayingWidgetObserver(observer: WidgetSnapshotPublisher.shared)
        return MainViewControllerKt.MainViewController()
    }

    static func dismantleUIViewController(_ controller: UIViewController, coordinator: Coordinator) {
        if let token = coordinator.widgetToken { NowPlayingBridgeKt.clearNowPlayingWidgetObserver(token: token) }
        coordinator.widgetToken = nil
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

final class DownloadAppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication,
                     handleEventsForBackgroundURLSession identifier: String,
                     completionHandler: @escaping () -> Void) {
        if LimusicApp.isAudioTestHost { completionHandler(); return }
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


private final class PlaybackReachability {
    static let shared = PlaybackReachability()
    private let monitor = NWPathMonitor()

    private init() {
        monitor.pathUpdateHandler = { path in
            MainViewControllerKt.updateNativeConnectivity(hasNetwork: path.status == .satisfied,
                                                           cellular: path.usesInterfaceType(.cellular))
        }
        monitor.start(queue: DispatchQueue(label: "Limusic network reachability", qos: .utility))
    }
}
