import SwiftUI
import TraVerseDesignSystem

struct ConfirmedRideProgressContent: Equatable {
    let title: String
    let details: [String]

    init(progress: ConfirmedRideProgressSummary?, isHistory: Bool = false) {
        guard let progress else {
            title = "Прогресс недоступен"
            details = []
            return
        }
        title = "Подтверждённые поездки"
        var lines = ["Поездок в журнале: \(progress.confirmedRideCount)"]
        if isHistory, !progress.repeatThresholds.isEmpty {
            lines.append("Уровни: \(progress.repeatThresholds.map(String.init).joined(separator: ", "))")
        } else if let level = progress.rideRepeatLevel {
            lines.append("Уровень в истории: \(level)")
        }
        if !isHistory, let count = progress.confirmedNewHexCount {
            lines.append(count == 0 ? "Новые гексы: 0" : "Новые гексы: +\(count)")
        }
        lines.append("Нет данных по району")
        details = lines
    }
}

struct ConfirmedRideProgressCard: View {
    @Environment(\.tvTheme) private var theme
    let content: ConfirmedRideProgressContent

    var body: some View {
        HStack(alignment: .top, spacing: theme.metrics.spacingSm) {
            TvIconView(.hexagon, size: theme.metrics.spacingMd, color: theme.colors.accentSecondary)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text(content.title)
                    .tvTextStyle(theme.typography.bodyMedium)
                    .foregroundStyle(theme.colors.inkPrimary)
                ForEach(content.details, id: \.self) { detail in
                    Text(detail)
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(theme.metrics.spacingMd)
        .background(theme.colors.surfaceCard, in: RoundedRectangle(cornerRadius: theme.metrics.radiusLg))
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("confirmed-ride-progress")
    }
}
