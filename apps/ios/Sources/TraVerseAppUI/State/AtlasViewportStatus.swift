import Foundation

struct AtlasViewportStatus: Equatable {
    let title: String
    private let percentage: String?

    init(title: String, fraction: Double?) {
        self.title = title
        percentage = fraction.flatMap { value in
            guard value.isFinite, (0...1).contains(value) else { return nil }
            return String(format: "%.1f", locale: Locale(identifier: "ru_RU"), value * 100) + "%"
        }
    }

    var progress: String { percentage ?? "—" }
    var accessibilityValue: String { percentage.map { "Открыто \($0)" } ?? "Прогресс недоступен" }

    func label(hint: String?) -> String {
        [title, hint, "Офлайн-поиск"].compactMap { $0 }.joined(separator: ". ")
    }
}
