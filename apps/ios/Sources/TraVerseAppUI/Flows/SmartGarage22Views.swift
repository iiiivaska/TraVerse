import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem

// MARK: - Smart Garage 2.2 Compact SwiftUI Views (MemoryLayout<View>.size <= 256 B)

public struct GarageComponentRowView: View {
    private final class Payload {
        let status: SmartGarageComponentStatus
        let isFocused: Bool
        let onFocusRow: (() -> Void)?
        let onService: () -> Void
        let onDelete: (() -> Void)?

        init(
            status: SmartGarageComponentStatus,
            isFocused: Bool,
            onFocusRow: (() -> Void)?,
            onService: @escaping () -> Void,
            onDelete: (() -> Void)?
        ) {
            self.status = status
            self.isFocused = isFocused
            self.onFocusRow = onFocusRow
            self.onService = onService
            self.onDelete = onDelete
        }
    }

    @Environment(\.tvTheme) private var theme
    private let payload: Payload

    public init(
        status: SmartGarageComponentStatus,
        isFocused: Bool = false,
        onFocusRow: (() -> Void)? = nil,
        onService: @escaping () -> Void,
        onDelete: (() -> Void)? = nil
    ) {
        self.payload = Payload(
            status: status,
            isFocused: isFocused,
            onFocusRow: onFocusRow,
            onService: onService,
            onDelete: onDelete
        )
    }

    public var body: some View {
        let status = payload.status
        let isFocused = payload.isFocused
        let onFocusRow = payload.onFocusRow
        let onService = payload.onService
        let onDelete = payload.onDelete
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        // INVARIANT: Remaining-life scale ONLY (100% new -> 0% overdue; never 104% or -12%).
        let clampedPercent = max(0, min(100, status.remainingPercent))
        let isOverdue = clampedPercent == 0 || status.resourceStatus == .overdue
        let wearColor: Color = {
            if isOverdue || clampedPercent <= 15 { return theme.colors.statusDanger }
            if clampedPercent <= 40 || status.resourceStatus == .dueSoon { return theme.colors.statusWarn }
            return theme.colors.statusOk
        }()
        let wearTint: Color = {
            if isOverdue || clampedPercent <= 15 { return theme.colors.statusDangerSoft }
            if clampedPercent <= 40 || status.resourceStatus == .dueSoon { return theme.colors.statusWarnSoft }
            return theme.colors.statusOkSoft
        }()
        let remainingFraction = Double(clampedPercent) / 100.0
        let actionShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let title = SmartGarage22Evaluator.displayComponentName(status.schedule.componentName, preset: status.preset)

        HStack(alignment: .center, spacing: 0) {
            if clampedPercent == 0 {
                Capsule()
                    .fill(theme.colors.statusDanger)
                    .frame(width: sizing.progressBarHeight, height: theme.metrics.touchMin)
                    .padding(.leading, theme.metrics.spacingSm)
            }

            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                    Image(systemName: status.preset.sfSymbolName)
                        .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                        .foregroundStyle(wearColor)
                        .frame(width: theme.metrics.spacingXl)

                    VStack(alignment: .leading, spacing: sizing.borderStrong) {
                        HStack(spacing: theme.metrics.spacingSm) {
                            Text(title)
                                .tvTextStyle(theme.typography.bodyPrimary)
                                .fontWeight(.semibold)
                                .foregroundStyle(theme.colors.inkPrimary)
                                .lineLimit(1)
                            Spacer(minLength: theme.metrics.spacingXs)
                            Text("\(clampedPercent)%")
                                .tvTextStyle(theme.typography.captionMetric)
                                .fontWeight(.bold)
                                .monospacedDigit()
                                .foregroundStyle(wearColor)
                        }

                        Text(status.subtitleRu)
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(clampedPercent == 0 ? theme.colors.statusDanger : theme.colors.inkSecondary)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin, alignment: .leading)
                    .contentShape(Rectangle())
                    .onTapGesture {
                        onFocusRow?()
                    }
                    .accessibilityAddTraits(onFocusRow != nil ? [.isButton] : [])

                    Button(action: onService) {
                        Text(status.actionVerbRu)
                            .tvTextStyle(theme.typography.captionMetric)
                            .fontWeight(.semibold)
                            .foregroundStyle(isOverdue ? theme.colors.accentPrimary : theme.colors.inkPrimary)
                            .lineLimit(1)
                            .padding(.horizontal, theme.metrics.spacingMd)
                            .frame(minHeight: theme.metrics.touchMin)
                            .background(
                                isOverdue ? theme.colors.accentPrimarySoft : theme.colors.surfaceSunken,
                                in: actionShape
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("\(status.actionVerbRu): \(title)")
                }

                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule()
                            .fill(theme.colors.surfaceSunken)
                        if clampedPercent > 0 {
                            Capsule()
                                .fill(wearColor)
                                .frame(width: max(sizing.progressBarHeight, geo.size.width * CGFloat(remainingFraction)))
                        }
                    }
                }
                .frame(height: sizing.progressBarHeight)
            }
            .padding(theme.metrics.spacingLg)
        }
        .background(isFocused ? wearTint : Color.clear)
        .contextMenu {
            if let onDelete {
                Button(role: .destructive, action: onDelete) {
                    Label("Удалить компонент", systemImage: "trash")
                }
            }
        }
    }
}

public struct GarageMaintenanceUndoBannerView: View {
    @Environment(\.tvTheme) private var theme
    let message: String
    let canEditNote: Bool
    let onEditNote: () -> Void
    let onUndo: () -> Void

    public init(
        message: String,
        canEditNote: Bool,
        onEditNote: @escaping () -> Void,
        onUndo: @escaping () -> Void
    ) {
        self.message = message
        self.canEditNote = canEditNote
        self.onEditNote = onEditNote
        self.onUndo = onUndo
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let toastShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        VStack(spacing: 0) {
            HStack(spacing: theme.metrics.spacingSm) {
                TvIconView(.check, size: theme.metrics.spacingLg, color: theme.colors.statusOk, weight: .semibold)
                Text(message)
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
                    .frame(maxWidth: .infinity, alignment: .leading)

                if canEditNote {
                    Button {
                        TvHaptics.trigger(.selection)
                        onEditNote()
                    } label: {
                        Text("Заметка")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .fontWeight(.semibold)
                            .foregroundStyle(theme.colors.inkSecondary)
                            .lineLimit(1)
                            .frame(minHeight: theme.metrics.touchMin)
                    }
                    .buttonStyle(.plain)
                }

                Button {
                    TvHaptics.trigger(.lightImpact)
                    onUndo()
                } label: {
                    Text("Отменить")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.accentPrimary)
                        .lineLimit(1)
                        .frame(minHeight: theme.metrics.touchMin)
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, theme.metrics.spacingMd)

            Rectangle()
                .fill(theme.colors.accentPrimary)
                .frame(height: sizing.borderStrong)
        }
        .clipShape(toastShape)
        .background(theme.colors.surfaceElevated, in: toastShape)
        .overlay(toastShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
    }
}

public enum GarageIntervalMode: String, CaseIterable, Identifiable, Sendable {
    case distanceKm
    case timeDays

    public var id: String { rawValue }

    public var titleRu: String {
        switch self {
        case .distanceKm: return "По пробегу (км)"
        case .timeDays: return "По времени (дни)"
        }
    }
}

public struct GarageAddComponentSheetView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var store: TraVerseUiStore

    @State private var selectedPreset: MaintenanceComponentPreset = .tires
    @State private var titleText: String = "Покрышки"
    @State private var intervalMode: GarageIntervalMode = .distanceKm
    @State private var intervalKmText: String = "4000"
    @State private var intervalDaysText: String = "90"
    @State private var enableSecondaryDays: Bool = false
    @State private var alreadyUsedText: String = "0"

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let fieldShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let segmentShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let segmentContainerShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd + theme.metrics.spacingXs, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: theme.metrics.spacingLg) {
                    VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                        Text("Пресет компонента")
                            .tvTextStyle(theme.typography.sectionTitle)
                            .foregroundStyle(theme.colors.inkPrimary)

                        LazyVGrid(
                            columns: [
                                GridItem(.flexible(), spacing: theme.metrics.spacingSm),
                                GridItem(.flexible(), spacing: theme.metrics.spacingSm),
                            ],
                            spacing: theme.metrics.spacingSm
                        ) {
                            ForEach(MaintenanceComponentPreset.allCases) { preset in
                                let isSelected = preset == selectedPreset
                                Button {
                                    TvHaptics.trigger(.selection)
                                    applyPreset(preset)
                                } label: {
                                    HStack(spacing: theme.metrics.spacingSm) {
                                        Image(systemName: preset.sfSymbolName)
                                            .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                                            .foregroundStyle(isSelected ? theme.colors.accentPrimary : theme.colors.inkSecondary)
                                        VStack(alignment: .leading, spacing: sizing.hairline) {
                                            Text(preset.defaultTitleRu)
                                                .tvTextStyle(theme.typography.bodySecondary)
                                                .fontWeight(.semibold)
                                                .foregroundStyle(theme.colors.inkPrimary)
                                                .lineLimit(1)
                                            Text(preset.defaultHintRu)
                                                .tvTextStyle(theme.typography.captionMetric)
                                                .foregroundStyle(theme.colors.inkSecondary)
                                                .lineLimit(1)
                                        }
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                    }
                                    .padding(.horizontal, theme.metrics.spacingMd)
                                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudSecondary)
                                    .background(
                                        isSelected ? theme.colors.accentPrimarySoft : theme.colors.surfaceCard,
                                        in: fieldShape
                                    )
                                    .overlay(
                                        fieldShape.strokeBorder(
                                            isSelected ? theme.colors.accentPrimary : theme.colors.borderSubtle,
                                            lineWidth: isSelected ? sizing.borderStrong : sizing.hairline
                                        )
                                    )
                                }
                                .buttonStyle(.plain)
                                .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                            }
                        }
                    }

                    VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                        Text("Название")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkSecondary)

                        TextField("Например: Бескамерный герметик", text: $titleText)
                            .tvTextStyle(theme.typography.bodyPrimary)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .padding(.horizontal, theme.metrics.spacingMd)
                            .frame(minHeight: theme.metrics.touchMin)
                            .background(theme.colors.surfaceCard, in: fieldShape)
                    }

                    VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                        Text("Интервал обслуживания")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkSecondary)

                        HStack(spacing: theme.metrics.spacingXs) {
                            ForEach(GarageIntervalMode.allCases) { mode in
                                let isSelected = intervalMode == mode
                                Button {
                                    TvHaptics.trigger(.selection)
                                    intervalMode = mode
                                } label: {
                                    Text(mode.titleRu)
                                        .tvTextStyle(theme.typography.captionMetric)
                                        .fontWeight(isSelected ? .semibold : .regular)
                                        .foregroundStyle(isSelected ? theme.colors.inkPrimary : theme.colors.inkSecondary)
                                        .lineLimit(1)
                                        .minimumScaleFactor(0.85)
                                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                                        .background(isSelected ? theme.colors.surfaceCard : Color.clear, in: segmentShape)
                                }
                                .buttonStyle(.plain)
                                .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                            }
                        }
                        .padding(theme.metrics.spacingXs)
                        .background(theme.colors.surfaceSunken, in: segmentContainerShape)

                        if intervalMode == .distanceKm {
                            let quickKms = selectedPreset.quickKmOptions.isEmpty ? [500, 1000, 3000] : selectedPreset.quickKmOptions
                            HStack(spacing: theme.metrics.spacingXs) {
                                ForEach(quickKms, id: \.self) { km in
                                    let active = Int(intervalKmText) == km
                                    Button {
                                        TvHaptics.trigger(.selection)
                                        intervalKmText = "\(km)"
                                    } label: {
                                        Text("\(SmartGarage22Evaluator.formatGroupedInt(km)) км")
                                            .tvTextStyle(theme.typography.captionMetric)
                                            .fontWeight(active ? .semibold : .regular)
                                            .foregroundStyle(active ? theme.colors.inkOnAccent : theme.colors.inkPrimary)
                                            .padding(.horizontal, theme.metrics.spacingSm)
                                            .frame(minHeight: theme.metrics.touchMin)
                                            .background(active ? theme.colors.accentPrimary : theme.colors.surfaceElevated, in: pillShape)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }

                            HStack(spacing: theme.metrics.spacingSm) {
                                TextField("1000", text: $intervalKmText)
                                    .tvTextStyle(theme.typography.bodyPrimary)
                                    .foregroundStyle(theme.colors.inkPrimary)
                                    #if canImport(UIKit)
                                    .keyboardType(.numberPad)
                                    #endif
                                Text("км")
                                    .tvTextStyle(theme.typography.bodySecondary)
                                    .foregroundStyle(theme.colors.inkSecondary)
                            }
                            .padding(.horizontal, theme.metrics.spacingMd)
                            .frame(minHeight: theme.metrics.touchMin)
                            .background(theme.colors.surfaceCard, in: fieldShape)

                            if selectedPreset == .forkService {
                                Toggle(isOn: $enableSecondaryDays) {
                                    Text("Также напоминать каждые \(intervalDaysText) дн.")
                                        .tvTextStyle(theme.typography.bodySecondary)
                                        .foregroundStyle(theme.colors.inkSecondary)
                                }
                                .tint(theme.colors.accentPrimary)
                            }
                        } else {
                            let quickDays = selectedPreset.quickDayOptions.isEmpty ? [30, 90, 180] : selectedPreset.quickDayOptions
                            HStack(spacing: theme.metrics.spacingXs) {
                                ForEach(quickDays, id: \.self) { days in
                                    let active = Int(intervalDaysText) == days
                                    Button {
                                        TvHaptics.trigger(.selection)
                                        intervalDaysText = "\(days)"
                                    } label: {
                                        Text("\(days) дн.")
                                            .tvTextStyle(theme.typography.captionMetric)
                                            .fontWeight(active ? .semibold : .regular)
                                            .foregroundStyle(active ? theme.colors.inkOnAccent : theme.colors.inkPrimary)
                                            .padding(.horizontal, theme.metrics.spacingSm)
                                            .frame(minHeight: theme.metrics.touchMin)
                                            .background(active ? theme.colors.accentPrimary : theme.colors.surfaceElevated, in: pillShape)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }

                            HStack(spacing: theme.metrics.spacingSm) {
                                TextField("90", text: $intervalDaysText)
                                    .tvTextStyle(theme.typography.bodyPrimary)
                                    .foregroundStyle(theme.colors.inkPrimary)
                                    #if canImport(UIKit)
                                    .keyboardType(.numberPad)
                                    #endif
                                Text("дн.")
                                    .tvTextStyle(theme.typography.bodySecondary)
                                    .foregroundStyle(theme.colors.inkSecondary)
                            }
                            .padding(.horizontal, theme.metrics.spacingMd)
                            .frame(minHeight: theme.metrics.touchMin)
                            .background(theme.colors.surfaceCard, in: fieldShape)
                        }
                    }

                    VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                        Text(intervalMode == .distanceKm ? "Уже пройдено" : "Уже прошло")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkSecondary)

                        HStack(spacing: theme.metrics.spacingSm) {
                            TextField("0", text: $alreadyUsedText)
                                .tvTextStyle(theme.typography.bodyPrimary)
                                .foregroundStyle(theme.colors.inkPrimary)
                                #if canImport(UIKit)
                                .keyboardType(.numberPad)
                                #endif
                            Text(intervalMode == .distanceKm ? "км" : "дн.")
                                .tvTextStyle(theme.typography.bodySecondary)
                                .foregroundStyle(theme.colors.inkSecondary)
                        }
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .frame(minHeight: theme.metrics.touchMin)
                        .background(theme.colors.surfaceCard, in: fieldShape)
                    }

                    TraVerseAccentPrimaryButton(title: "Добавить компонент") {
                        commitAdd()
                    }
                }
                .padding(theme.metrics.spacingLg)
            }
            .background(theme.colors.surfaceBase)
            .navigationTitle("Новый компонент")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Закрыть") {
                        store.bikeGarage.isAddComponentSheetPresented = false
                        dismiss()
                    }
                    .foregroundStyle(theme.colors.inkSecondary)
                }
            }
        }
        .tvTheme(theme)
    }

    private func applyPreset(_ preset: MaintenanceComponentPreset) {
        selectedPreset = preset
        titleText = preset == .custom ? "" : preset.defaultTitleRu
        if let km = preset.defaultIntervalKm {
            intervalMode = .distanceKm
            intervalKmText = "\(km)"
            if let days = preset.defaultIntervalDays {
                intervalDaysText = "\(days)"
                enableSecondaryDays = true
            } else {
                enableSecondaryDays = false
            }
        } else if let days = preset.defaultIntervalDays {
            intervalMode = .timeDays
            intervalDaysText = "\(days)"
            enableSecondaryDays = false
        }
        alreadyUsedText = "0"
    }

    private func commitAdd() {
        let kmVal = intervalMode == .distanceKm ? max(10, Int(intervalKmText) ?? (selectedPreset.defaultIntervalKm ?? 1000)) : nil
        let daysVal: Int? = {
            if intervalMode == .timeDays {
                return max(7, Int(intervalDaysText) ?? (selectedPreset.defaultIntervalDays ?? 90))
            }
            if enableSecondaryDays, let parsed = Int(intervalDaysText), parsed >= 7 {
                return parsed
            }
            return nil
        }()
        let usedVal = max(0, Int(alreadyUsedText) ?? 0)
        let saved = store.addCustomMaintenanceComponent(
            preset: selectedPreset,
            title: titleText,
            intervalKm: kmVal,
            intervalDays: daysVal,
            alreadyUsedKm: intervalMode == .distanceKm ? Double(usedVal) : 0.0,
            alreadyElapsedDays: intervalMode == .timeDays ? usedVal : 0,
            notes: nil
        )
        if saved {
            TvHaptics.trigger(.success)
            store.bikeGarage.isAddComponentSheetPresented = false
            dismiss()
        }
    }
}

public struct GarageMaintenanceHistorySheetView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let groups = SmartGarage22Evaluator.groupHistoryByMonth(store.bikeGarage.maintenanceHistory)

        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: theme.metrics.spacingLg) {
                    if groups.isEmpty {
                        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                            Text("Записей пока нет")
                                .tvTextStyle(theme.typography.titleScreen)
                                .foregroundStyle(theme.colors.inkPrimary)
                            Text("Отмечайте смазку цепи, замену колодок или герметика — здесь сохранится полная история обслуживания велосипеда.")
                                .tvTextStyle(theme.typography.bodySecondary)
                                .foregroundStyle(theme.colors.inkSecondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .padding(theme.metrics.spacingLg)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(theme.colors.surfaceCard, in: cardShape)
                    } else {
                        ForEach(groups) { group in
                            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                                Text(group.monthTitleRu)
                                    .tvTextStyle(theme.typography.sectionTitle)
                                    .foregroundStyle(theme.colors.inkPrimary)

                                VStack(spacing: 0) {
                                    ForEach(Array(group.entries.enumerated()), id: \.element.id) { idx, entry in
                                        NavigationLink {
                                            GarageHistoryNoteEditSheetView(
                                                store: store,
                                                entry: entry,
                                                isPresentedAsSheet: false
                                            )
                                        } label: {
                                            HStack(alignment: .center, spacing: theme.metrics.spacingMd) {
                                                Image(systemName: entry.preset.sfSymbolName)
                                                    .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                                                    .foregroundStyle(theme.colors.accentPrimary)
                                                    .frame(width: theme.metrics.spacingXl)

                                                VStack(alignment: .leading, spacing: sizing.borderStrong) {
                                                    HStack(spacing: theme.metrics.spacingSm) {
                                                        Text("\(entry.componentName) · \(entry.actionLabel)")
                                                            .tvTextStyle(theme.typography.bodyPrimary)
                                                            .fontWeight(.semibold)
                                                            .foregroundStyle(theme.colors.inkPrimary)
                                                            .lineLimit(1)
                                                        Spacer(minLength: theme.metrics.spacingXs)
                                                        Text("\(SmartGarage22Evaluator.formatGroupedInt(entry.odometerKm)) км")
                                                            .tvTextStyle(theme.typography.captionMetric)
                                                            .monospacedDigit()
                                                            .foregroundStyle(theme.colors.inkSecondary)
                                                    }

                                                    Text(SmartGarage22Evaluator.formatHistoryDateRu(epochMs: entry.servicedAtMs))
                                                        .tvTextStyle(theme.typography.captionMetric)
                                                        .foregroundStyle(theme.colors.inkTertiary)

                                                    if let note = entry.notes, !note.isEmpty {
                                                        Text(note)
                                                            .tvTextStyle(theme.typography.bodySecondary)
                                                            .foregroundStyle(theme.colors.inkSecondary)
                                                            .lineLimit(1)
                                                    }
                                                }
                                                .frame(maxWidth: .infinity, alignment: .leading)

                                                TvIconView(.chevronForward, size: theme.metrics.spacingMd, color: theme.colors.inkTertiary, weight: .semibold)
                                            }
                                            .padding(.horizontal, theme.metrics.spacingLg)
                                            .padding(.vertical, theme.metrics.spacingMd)
                                            .frame(minHeight: theme.metrics.touchHudSecondary)
                                            .contentShape(Rectangle())
                                        }
                                        .buttonStyle(.plain)

                                        if idx < group.entries.count - 1 {
                                            Rectangle()
                                                .fill(theme.colors.borderSeparator)
                                                .frame(height: sizing.hairline)
                                                .padding(.leading, theme.metrics.touchMin + theme.metrics.spacingMd)
                                        }
                                    }
                                }
                                .background(theme.colors.surfaceCard, in: cardShape)
                            }
                        }
                    }
                }
                .padding(theme.metrics.spacingLg)
            }
            .background(theme.colors.surfaceBase)
            .navigationTitle("История ТО")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Готово") {
                        store.bikeGarage.isHistorySheetPresented = false
                        dismiss()
                    }
                    .foregroundStyle(theme.colors.accentPrimary)
                }
            }
        }
        .tvTheme(theme)
    }
}

public struct GarageHistoryNoteEditSheetView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var store: TraVerseUiStore
    let entry: PersistedMaintenanceHistoryEntry
    let isPresentedAsSheet: Bool
    @State private var draftNote: String

    public init(
        store: TraVerseUiStore,
        entry: PersistedMaintenanceHistoryEntry,
        isPresentedAsSheet: Bool = true
    ) {
        self.store = store
        self.entry = entry
        self.isPresentedAsSheet = isPresentedAsSheet
        _draftNote = State(initialValue: entry.notes ?? "")
    }

    public var body: some View {
        Group {
            if isPresentedAsSheet {
                NavigationStack {
                    editorContent
                        .toolbar {
                            ToolbarItem(placement: .cancellationAction) {
                                Button("Отмена") {
                                    store.dismissMaintenanceHistoryNoteEditor()
                                    dismiss()
                                }
                                .foregroundStyle(theme.colors.inkSecondary)
                            }
                        }
                }
            } else {
                editorContent
            }
        }
        .onDisappear {
            if isPresentedAsSheet {
                store.resumeSmartGarageUndoTimerIfNeeded()
            }
        }
        .tvTheme(theme)
    }

    private var editorContent: some View {
        let fieldShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        return VStack(alignment: .leading, spacing: theme.metrics.spacingLg) {
            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text("\(entry.componentName) · \(entry.actionLabel)")
                    .tvTextStyle(theme.typography.titleScreen)
                    .foregroundStyle(theme.colors.inkPrimary)
                Text("\(SmartGarage22Evaluator.formatHistoryDateRu(epochMs: entry.servicedAtMs)) · \(SmartGarage22Evaluator.formatGroupedInt(entry.odometerKm)) км")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)
            }

            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text("Заметка")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)

                TextField("Например: парафиновая смазка Squirt, 60 мл герметика", text: $draftNote)
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .frame(minHeight: theme.metrics.touchMin)
                    .background(theme.colors.surfaceCard, in: fieldShape)
            }

            TraVerseAccentPrimaryButton(title: "Сохранить заметку") {
                _ = store.updateMaintenanceHistoryNote(entryId: entry.id, notes: draftNote)
                if isPresentedAsSheet {
                    store.dismissMaintenanceHistoryNoteEditor()
                }
                dismiss()
            }

            Button {
                TvHaptics.trigger(.warning)
                _ = store.deleteMaintenanceHistoryEntry(entryId: entry.id)
                if isPresentedAsSheet {
                    store.dismissMaintenanceHistoryNoteEditor()
                }
                dismiss()
            } label: {
                Text("Удалить запись")
                    .tvTextStyle(theme.typography.buttonLabel)
                    .foregroundStyle(theme.colors.statusDanger)
                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
            }
            .buttonStyle(.plain)

            Spacer()
        }
        .padding(theme.metrics.spacingLg)
        .background(theme.colors.surfaceBase)
        .navigationTitle("Запись ТО")
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        #endif
    }
}
