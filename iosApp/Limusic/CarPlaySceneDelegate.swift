#if LIMUSIC_CARPLAY
import CarPlay
import ComposeApp
import UIKit

@MainActor
final class CarPlaySceneDelegate: UIResponder, CPTemplateApplicationSceneDelegate, CPSearchTemplateDelegate {
    private weak var templates: CPInterfaceController?
    private var request: Task<Void, Never>?

    func templateApplicationScene(_ scene: CPTemplateApplicationScene,
                                  didConnect interfaceController: CPInterfaceController) {
        templates = interfaceController
        let categories = [
            ("Favorites", "favorites"), ("Recently played", "recent"),
            ("Playlists", "playlists"), ("Albums", "albums"),
            ("Artists", "artists"), ("Downloaded", "downloaded")
        ]
        let items = categories.map { title, value in
            let row = CPListItem(text: title, detailText: nil)
            row.handler = { [weak self] _, completion in
                completion()
                self?.browse(title: title, category: value)
            }
            return row
        }
        let current = CPListItem(text: "Now Playing", detailText: nil)
        current.handler = { [weak self] _, completion in
            completion()
            self?.templates?.pushTemplate(CPNowPlayingTemplate.shared, animated: true, completion: nil)
        }
        let search = CPListItem(text: "Search the library", detailText: nil)
        search.handler = { [weak self] _, completion in
            defer { completion() }
            let template = CPSearchTemplate()
            template.delegate = self
            self?.templates?.pushTemplate(template, animated: true, completion: nil)
        }
        let home = CPListTemplate(title: "Limusic", sections: [CPListSection(items: items + [current, search])])
        interfaceController.setRootTemplate(home, animated: false, completion: nil)
    }

    func templateApplicationScene(_ scene: CPTemplateApplicationScene,
                                  didDisconnect interfaceController: CPInterfaceController) {
        request?.cancel()
        templates = nil
    }

    func searchTemplate(_ searchTemplate: CPSearchTemplate, updatedSearchText searchText: String,
                        completionHandler: @escaping ([CPListItem]) -> Void) {
        request?.cancel()
        request = Task {
            do {
                try await Task.sleep(nanoseconds: 300_000_000)
                try prepareNativeLibrary()
                let entries = try await ExternalLibraryKt.externalLibrary(category: "search", query: searchText)
                guard !Task.isCancelled else { completionHandler([]); return }
                completionHandler(entries.prefix(12).map { item in
                    let row = CPListItem(text: item.title, detailText: item.subtitle)
                    row.userInfo = item
                    return row
                })
            } catch {
                completionHandler([])
            }
        }
    }

    func searchTemplate(_ searchTemplate: CPSearchTemplate, selectedResult item: CPListItem,
                        completionHandler: @escaping () -> Void) {
        guard let entry = item.userInfo as? ExternalLibraryItem else { completionHandler(); return }
        play(entry, completion: completionHandler)
    }

    private func browse(title: String, category: String) {
        request?.cancel()
        request = Task {
            let entries: [ExternalLibraryItem]
            do {
                try prepareNativeLibrary()
                entries = try await ExternalLibraryKt.externalLibrary(category: category, query: "")
            } catch {
                entries = []
            }
            guard !Task.isCancelled, let templates else { return }
            let rows = entries.prefix(20).map { entry in
                let row = CPListItem(text: entry.title, detailText: entry.subtitle.isEmpty ? nil : entry.subtitle)
                row.handler = { [weak self] _, completion in
                    guard let self else { completion(); return }
                    self.play(entry, completion: completion)
                }
                return row
            }
            let items = rows.isEmpty ? [CPListItem(text: "No available music", detailText: nil)] : rows
            templates.pushTemplate(CPListTemplate(title: title, sections: [CPListSection(items: items)]),
                                   animated: true, completion: nil)
        }
    }

    private func play(_ item: ExternalLibraryItem, completion: @escaping () -> Void) {
        request?.cancel()
        request = Task {
            defer { completion() }
            do {
                let started = (try await ExternalLibraryKt.playExternalLibraryItem(identifier: item.identifier)).boolValue
                guard !Task.isCancelled, let templates else { return }
                if started {
                    templates.pushTemplate(CPNowPlayingTemplate.shared, animated: true, completion: nil)
                } else {
                    let row = CPListItem(text: "Track unavailable", detailText: nil)
                    templates.pushTemplate(CPListTemplate(title: "Limusic", sections: [CPListSection(items: [row])]),
                                           animated: true, completion: nil)
                }
            } catch {
                return
            }
        }
    }
}
#endif
