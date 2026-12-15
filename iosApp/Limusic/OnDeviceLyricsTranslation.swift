import ComposeApp
import Foundation
import NaturalLanguage
import SwiftUI
import Translation

@available(iOS 18.0, *)
final class OnDeviceLyricsTranslator: NSObject, ObservableObject, LyricsTranslationHost {
    struct Work: Identifiable {
        let id = UUID()
        let source: Locale.Language
        let target: Locale.Language
        let lines: [String]
        let completion: LyricsTranslationCompletion
    }

    static let shared = OnDeviceLyricsTranslator()
    @Published private(set) var work: Work?

    func translate(language: String, lines: [String], completion: LyricsTranslationCompletion) {
        DispatchQueue.main.async {
            let recognitionText = lines.joined(separator: "\n")
            guard let detected = NLLanguageRecognizer.dominantLanguage(for: recognitionText) else {
                completion.completed(lines: nil)
                return
            }
            let source = Locale.Language(identifier: detected.rawValue)
            let target = Locale.Language(identifier: language)
            self.work?.completion.completed(lines: nil)
            if source.languageCode == target.languageCode {
                self.work = nil
                completion.completed(lines: Array(repeating: "", count: lines.count))
            } else {
                self.work = Work(source: source, target: target, lines: lines, completion: completion)
            }
        }
    }

    func cancel(completion: LyricsTranslationCompletion) {
        DispatchQueue.main.async {
            guard let current = self.work,
                  (current.completion as AnyObject) === (completion as AnyObject) else { return }
            self.work = nil
        }
    }

    @MainActor func translate(_ request: Work, using session: TranslationSession) async {
        guard work?.id == request.id else { return }
        var result: [String]?
        do {
            try await session.prepareTranslation()
            let batch = request.lines.enumerated().compactMap { index, text in
                text.isEmpty ? nil : TranslationSession.Request(sourceText: text, clientIdentifier: String(index))
            }
            let responses = try await session.translations(from: batch)
            var output = Array(repeating: "", count: request.lines.count)
            for response in responses {
                guard let identifier = response.clientIdentifier, let index = Int(identifier),
                      output.indices.contains(index) else { continue }
                output[index] = response.targetText
            }
            result = output
        } catch {
            // Unsupported language pairs and unavailable assets leave the source visible.
            result = nil
        }
        guard work?.id == request.id else { return }
        work = nil
        request.completion.completed(lines: result)
    }
}

@available(iOS 18.0, *)
struct LyricsTranslationSessionHost: View {
    @ObservedObject var translator = OnDeviceLyricsTranslator.shared

    var body: some View {
        if let request = translator.work {
            Color.clear
                .frame(width: 0, height: 0)
                .accessibilityHidden(true)
                .translationTask(TranslationSession.Configuration(source: request.source, target: request.target)) { session in
                    await translator.translate(request, using: session)
                }
                .id(request.id)
        }
    }
}
