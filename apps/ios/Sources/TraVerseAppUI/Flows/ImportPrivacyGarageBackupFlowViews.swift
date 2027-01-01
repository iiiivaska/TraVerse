import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#elseif canImport(ImageIO)
import ImageIO
#endif

// MARK: - Tab 2 · Журнал (Поездки | Прогресс)

public struct DataHubView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject private var store: TraVerseUiStore
    @State private var isImportFilePickerPresented = false

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let segmentShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let segmentContainerShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd + theme.metrics.spacingXs, style: .continuous)

        TraVerseScrollableColumn(bottomInsetExtra: theme.metrics.spacingLg) {
            HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                Text("Журнал")
                    .tvTextStyle(theme.typography.titleLarge)
                    .foregroundStyle(theme.colors.inkPrimary)

                Spacer(minLength: theme.metrics.spacingSm)

                Button {
                    TvHaptics.trigger(.lightImpact)
                    isImportFilePickerPresented = true
                } label: {
                    TvIconView(.plus, size: theme.metrics.spacingLg, color: theme.colors.inkPrimary, weight: .semibold)
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                        .background(theme.colors.surfaceCard, in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Импортировать файл поездки")
            }

            // Native 2-segment control: Поездки | Прогресс
            HStack(spacing: theme.metrics.spacingXs) {
                ForEach(TraVerseJournalSegment.allCases) { segment in
                    let isSelected = store.journalSegment == segment
                    Button {
                        TvHaptics.trigger(.selection)
                        withAnimation(TvMotion.resolvedEaseOut(TvMotion.tabSwitch, reduceMotion: reduceMotion)) {
                            store.journalSegment = segment
                        }
                    } label: {
                        Text(segment.titleRu)
                            .tvTextStyle(theme.typography.bodySecondary)
                            .fontWeight(isSelected ? .semibold : .regular)
                            .foregroundStyle(isSelected ? theme.colors.inkPrimary : theme.colors.inkSecondary)
                            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                            .background(
                                isSelected ? theme.colors.surfaceCard : Color.clear,
                                in: segmentShape
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                }
            }
            .padding(theme.metrics.spacingXs)
            .background(theme.colors.surfaceElevated, in: segmentContainerShape)

            if let importError = store.bulkImport.errorMessage {
                TvToast(message: importError, tone: .error)
            } else if store.bulkImport.phase == .completed {
                TvToast(
                    message: "Импортировано поездок: \(store.bulkImport.processedCount) · +\(store.bulkImport.unlockedHexCount) новых участков",
                    tone: .success
                )
            }

            if store.journalSegment == .rides {
                if !store.rideHistory.allSummaries.isEmpty || store.territoryDashboard.shareableHexCount > 0 {
                    timeLapseEntryCard(sizing: sizing)
                }

                RideHistoryLedgerSection(store: store) {
                    isImportFilePickerPresented = true
                }
            } else {
                journalProgressSection(sizing: sizing)
            }
        }
        .fileImporter(
            isPresented: $isImportFilePickerPresented,
            allowedContentTypes: [.zip, .xml, .data],
            allowsMultipleSelection: true
        ) { result in
            switch result {
            case .success(let urls):
                Task {
                    await SecurityScopedFileAccess.withSecurityScopedAccess(to: urls) { scopedURLs in
                        await store.handleImportedActivityFiles(scopedURLs)
                    }
                }
            case .failure:
                store.bulkImport.errorMessage = "Не удалось открыть выбранный файл поездки."
            }
        }
    }

    private func timeLapseEntryCard(sizing: TraVerseUiLayoutMetrics) -> some View {
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        return Button {
            TvHaptics.trigger(.selection)
            store.openAtlasTimeLapse()
        } label: {
            HStack(spacing: theme.metrics.spacingMd) {
                ZStack {
                    RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
                        .fill(theme.colors.accentPrimaryTint)
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                    TvIconView(.playCircle, size: theme.metrics.spacingXl, color: theme.colors.accentPrimary, weight: .semibold)
                }

                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text("Таймлапс Атласа")
                        .tvTextStyle(theme.typography.bodyPrimary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Text("Хронология открытия карты по датам")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                TvIconView(.chevronForward, size: theme.metrics.spacingMd + sizing.borderStrong, color: theme.colors.inkTertiary, weight: .semibold)
            }
            .padding(theme.metrics.spacingMd)
            .background(theme.colors.surfaceCard, in: cardShape)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Открыть таймлапс Атласа")
    }

    private func journalProgressSection(sizing: TraVerseUiLayoutMetrics) -> some View {
        let dash = store.territoryDashboard
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let pctValue: Double = {
            if store.atlasMap.unlockedPercentTenths > 0 {
                return store.atlasMap.unlockedPercentTenths
            }
            return dash.masteryProgressFraction * 100.0
        }()
        let pctText = String(format: "%.1f%%", pctValue).replacingOccurrences(of: ".", with: ",")
        let regionName = RegionPackDisplayNameResolver.localizedName(packId: dash.regionName, fallback: dash.regionName)

        return VStack(alignment: .leading, spacing: theme.metrics.spacingLg) {
            // Calm city coverage card (surface.card, thin 6pt bar, human Russian)
            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                Text("\(regionName) · открыто \(pctText)")
                    .tvTextStyle(theme.typography.titleScreen)
                    .foregroundStyle(theme.colors.inkPrimary)

                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule()
                            .fill(theme.colors.surfaceElevated)
                        Capsule()
                            .fill(theme.colors.accentPrimary)
                            .frame(width: max(0, geo.size.width * CGFloat(min(max(dash.masteryProgressFraction, 0.0), 1.0))))
                    }
                }
                .frame(height: sizing.progressBarHeight)

                Text("\(Self.formatRussianAreaCount(dash.shareableHexCount)) · связная зона \(TraVerseUiStore.formatGroupedInt(dash.largestIslandCount))")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceCard, in: cardShape)

            timeLapseEntryCard(sizing: sizing)

            // Clean 4 milestones (25% / 50% / 75% / 90%) without gaming frames
            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("Вехи города")
                    .tvTextStyle(theme.typography.sectionTitle)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .padding(.top, theme.metrics.spacingSm)

                VStack(spacing: 0) {
                    ForEach(Array(TerritoryMilestoneEvaluator.regionMasteryPercentThresholds.enumerated()), id: \.element) { idx, threshold in
                        let reached = dash.masteryPercentInt >= threshold
                        HStack(spacing: theme.metrics.spacingMd) {
                            Text("\(threshold)% города")
                                .tvTextStyle(theme.typography.bodyPrimary)
                                .foregroundStyle(reached ? theme.colors.inkPrimary : theme.colors.inkSecondary)
                            Spacer(minLength: theme.metrics.spacingSm)
                            if reached {
                                TvIconView(.check, size: theme.metrics.spacingLg, color: theme.colors.wearOk, weight: .semibold)
                            } else {
                                Text("Впереди")
                                    .tvTextStyle(theme.typography.bodySecondary)
                                    .foregroundStyle(theme.colors.inkTertiary)
                            }
                        }
                        .padding(.horizontal, theme.metrics.spacingLg)
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)

                        if idx < TerritoryMilestoneEvaluator.regionMasteryPercentThresholds.count - 1 {
                            Rectangle()
                                .fill(theme.colors.borderSeparator)
                                .frame(height: sizing.hairline)
                                .padding(.leading, theme.metrics.spacingLg)
                        }
                    }
                }
                .background(theme.colors.surfaceCard, in: cardShape)
            }

            TraVerseAccentPrimaryButton(title: "Открытка 9:16", leadingIcon: .share) {
                store.openMilestonePostcard()
            }
        }
    }

    private static func formatRussianAreaCount(_ count: Int) -> String {
        let formatted = TraVerseUiStore.formatGroupedInt(count)
        let mod100 = abs(count) % 100
        let mod10 = abs(count) % 10
        if mod10 == 1 && mod100 != 11 {
            return "\(formatted) исследованный участок"
        }
        if (2...4).contains(mod10) && !(12...14).contains(mod100) {
            return "\(formatted) исследованных участка"
        }
        return "\(formatted) исследованных участков"
    }
}

// MARK: - 9:16 Milestone Postcard Modal / Push

private struct MilestonePostcardShareItem: Identifiable {
    let id = UUID()
    let fileURL: URL
}

#if canImport(UIKit)
private struct MilestonePostcardActivityShareSheet: UIViewControllerRepresentable {
    let items: [Any]
    var onComplete: (() -> Void)? = nil

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: items, applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in
            onComplete?()
        }
        return controller
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
#endif

private struct MilestoneHexConstellationCanvas: View {
    let theme: TvTheme
    let spec: MilestonePostcardSpec

    var body: some View {
        Canvas { context, size in
            let w = size.width
            let h = size.height
            let gridColor = theme.colors.borderSeparator
            let cols = 6
            let rows = 8

            for c in 1..<cols {
                let x = w * CGFloat(c) / CGFloat(cols)
                var line = Path()
                line.move(to: CGPoint(x: x, y: 0))
                line.addLine(to: CGPoint(x: x, y: h))
                context.stroke(line, with: .color(gridColor), lineWidth: 1)
            }
            for r in 1..<rows {
                let y = h * CGFloat(r) / CGFloat(rows)
                var line = Path()
                line.move(to: CGPoint(x: 0, y: y))
                line.addLine(to: CGPoint(x: w, y: y))
                context.stroke(line, with: .color(gridColor), lineWidth: 1)
            }

            if spec.showPrivacyZoneChip {
                let radius = w * 0.08
                for marker in spec.privacyZoneMarkers {
                    let cx = w * CGFloat(marker.x)
                    let cy = h * CGFloat(marker.y)
                    let rect = CGRect(x: cx - radius, y: cy - radius, width: radius * 2, height: radius * 2)
                    let circle = Path(ellipseIn: rect)
                    context.fill(circle, with: .color(theme.colors.mapPrivacyZone))
                    context.stroke(
                        circle,
                        with: .color(theme.colors.accentPrimary),
                        style: StrokeStyle(lineWidth: 2, dash: [8, 6])
                    )
                }
            }

            let baseRadius: CGFloat
            if spec.dots.count <= 30 {
                baseRadius = w * 0.028
            } else if spec.dots.count <= 150 {
                baseRadius = w * 0.019
            } else {
                baseRadius = w * 0.012
            }

            for dot in spec.dots where !dot.isLargestIsland {
                let hexPath = Self.hexPath(cx: w * CGFloat(dot.normalizedX), cy: h * CGFloat(dot.normalizedY), radius: baseRadius)
                context.fill(hexPath, with: .color(theme.colors.accentPrimary.opacity(0.42)))
            }
            for dot in spec.dots where dot.isLargestIsland {
                let hexPath = Self.hexPath(cx: w * CGFloat(dot.normalizedX), cy: h * CGFloat(dot.normalizedY), radius: baseRadius * 1.1)
                let fill = dot.isFrontier ? theme.colors.accentSecondary.opacity(0.88) : theme.colors.accentPrimary.opacity(0.80)
                let stroke = dot.isFrontier ? theme.colors.accentSecondary : theme.colors.surfaceCard
                context.fill(hexPath, with: .color(fill))
                context.stroke(hexPath, with: .color(stroke), lineWidth: dot.isFrontier ? 2.2 : 1.0)
            }
        }
    }

    private static func hexPath(cx: CGFloat, cy: CGFloat, radius: CGFloat) -> Path {
        var path = Path()
        for i in 0..<6 {
            let angle = (Double.pi / 3.0) * Double(i) - (Double.pi / 6.0)
            let pt = CGPoint(x: cx + radius * CGFloat(cos(angle)), y: cy + radius * CGFloat(sin(angle)))
            if i == 0 {
                path.move(to: pt)
            } else {
                path.addLine(to: pt)
            }
        }
        path.closeSubpath()
        return path
    }
}

private struct MilestonePostcardExportCanvasView: View {
    let theme: TvTheme
    let spec: MilestonePostcardSpec

    var body: some View {
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)

        VStack(spacing: theme.metrics.spacingMd) {
            VStack(spacing: 0) {
                ZStack(alignment: .bottom) {
                    MilestoneHexConstellationCanvas(theme: theme, spec: spec)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(theme.mapFog.ground.color)

                    TvOverlayBadge(
                        leadingText: spec.privacyStatusLabelRu,
                        trailingText: spec.attributionText,
                        icon: .shield,
                        surfacePreference: .opaqueFallback,
                        overrideReduceTransparency: true
                    )
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .padding(.bottom, theme.metrics.spacingMd)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)

                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    Text(spec.regionName)
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)

                    Text(spec.islandStatText)
                        .tvTextStyle(theme.typography.titleLarge)
                        .foregroundStyle(theme.colors.accentPrimary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)

                    Text(spec.unlockedHexesText)
                        .tvTextStyle(theme.typography.metricInline)
                        .foregroundStyle(theme.colors.inkPrimary)

                    Text(spec.privacySummaryText)
                        .tvTextStyle(theme.typography.captionMetric)
                        .foregroundStyle(theme.colors.inkTertiary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.surfaceCard)
            }
            .clipShape(cardShape)
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(theme.colors.surfaceBase)
        .tvTheme(theme)
    }
}

public struct DataMilestoneShareCardView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore
    @State private var shareItem: MilestonePostcardShareItem?
    @State private var lastPresentedShareURL: URL?
    @State private var isHideHomeEnabled: Bool = true

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let activeZones = (store.onActivePrivacyZones?() ?? []).filter(\.active)
        let hasConfiguredZone = !activeZones.isEmpty
        let includeHk = store.includeHealthKitInMilestonePostcard
        let effectiveHideHome = hasConfiguredZone && (isHideHomeEnabled || includeHk)
        // INVARIANT: Always rebuild MilestonePostcardSpec against live activeZones so Privacy Zone
        // edits/additions/deletions reflect immediately on both preview and exported 9:16 PNG.
        let spec: MilestonePostcardSpec = {
            let liveSpec = store.buildLiveMilestonePostcardSpec(
                includeHealthKitVisualsOnDevice: includeHk,
                maskPrivacyZones: effectiveHideHome
            )
            if !includeHk,
               liveSpec.dots.isEmpty,
               let cached = store.milestonePostcardSpec,
               !cached.dots.isEmpty,
               cached.showPrivacyZoneChip == effectiveHideHome,
               cached.privacyRadiusMeters == (effectiveHideHome ? activeZones.map { Int($0.radiusMeters.rounded()) }.max() : nil) {
                return cached
            }
            return liveSpec
        }()

        TraVerseScrollableColumn {
            TraVerseNavigationBackBar(
                parentLabel: "Журнал",
                title: "Открытка 9:16",
                onBack: { store.navigateBack() }
            )

            VStack(spacing: 0) {
                ZStack(alignment: .bottom) {
                    MilestoneHexConstellationCanvas(theme: theme, spec: spec)
                        .frame(maxWidth: .infinity, minHeight: sizing.postcardMapHeight, maxHeight: sizing.postcardMapHeight)
                        .background(theme.mapFog.ground.color)

                    TvOverlayBadge(
                        leadingText: spec.privacyStatusLabelRu,
                        trailingText: spec.attributionText,
                        icon: .shield,
                        surfacePreference: store.surfaceGlassPreference,
                        overrideReduceTransparency: store.overrideReduceTransparency
                    )
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .padding(.bottom, theme.metrics.spacingMd)
                }

                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    Text(spec.regionName)
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)

                    Text(spec.islandStatText)
                        .tvTextStyle(theme.typography.titleScreen)
                        .foregroundStyle(theme.colors.accentPrimary)

                    Text(spec.unlockedHexesText)
                        .tvTextStyle(theme.typography.metricInline)
                        .foregroundStyle(theme.colors.inkPrimary)
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.surfaceCard)
            }
            .clipShape(cardShape)

            // Honest Privacy Zone toggle/status card
            HStack(spacing: theme.metrics.spacingMd) {
                TvIconView(
                    .shield,
                    size: theme.metrics.spacingLg,
                    color: effectiveHideHome ? theme.colors.wearOk : theme.colors.inkSecondary
                )
                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text(spec.privacyStatusLabelRu)
                        .tvTextStyle(theme.typography.bodyPrimary)
                        .foregroundStyle(theme.colors.inkPrimary)
                    if !hasConfiguredZone {
                        Text("Настройте зону приватности в Настройках, чтобы скрывать адрес дома на открытках.")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkSecondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                if hasConfiguredZone {
                    Toggle("", isOn: Binding(
                        get: { effectiveHideHome },
                        set: { isHideHomeEnabled = $0 }
                    ))
                    .labelsHidden()
                    .tint(theme.colors.accentPrimary)
                    .disabled(includeHk)
                    .accessibilityLabel(spec.privacyStatusLabelRu)
                }
            }
            .padding(theme.metrics.spacingLg)
            .background(theme.colors.surfaceCard, in: RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous))

            if store.hasHealthKitHexesForMilestonePostcard {
                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    HStack(spacing: theme.metrics.spacingMd) {
                        Text(HealthKitVisualExportCopy.optInToggleLabelRu)
                            .tvTextStyle(theme.typography.bodyPrimary)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Toggle("", isOn: $store.includeHealthKitInMilestonePostcard)
                            .labelsHidden()
                            .tint(theme.colors.accentPrimary)
                            .accessibilityLabel(HealthKitVisualExportCopy.optInToggleLabelRu)
                    }
                    Text(HealthKitVisualExportCopy.honestHelperCaptionRu(hasActivePrivacyZone: hasConfiguredZone))
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(theme.metrics.spacingLg)
                .background(theme.colors.surfaceCard, in: RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous))
            }

            if let errorMessage = store.milestoneShareErrorMessage {
                TvToast(message: errorMessage, tone: .error)
            } else if let statusMessage = store.milestoneShareStatusMessage {
                TvToast(message: statusMessage, tone: .success)
            }

            TraVerseAccentPrimaryButton(title: "Поделиться", leadingIcon: .share) {
                if let pngURL = Self.renderMilestonePostcardPng(spec: spec, theme: theme) {
                    store.milestoneShareErrorMessage = nil
                    store.milestoneShareStatusMessage = "Открытка 9:16 готова к отправке"
                    lastPresentedShareURL = pngURL
                    shareItem = MilestonePostcardShareItem(fileURL: pngURL)
                } else {
                    store.milestoneShareErrorMessage = "Не удалось подготовить открытку 9:16."
                }
            }
        }
        #if canImport(UIKit)
        .sheet(
            item: $shareItem,
            onDismiss: {
                TraVerseShareTempStorage.cleanupExportedFile(at: lastPresentedShareURL)
                lastPresentedShareURL = nil
            }
        ) { item in
            MilestonePostcardActivityShareSheet(items: [item.fileURL]) {
                TraVerseShareTempStorage.cleanupExportedFile(at: item.fileURL)
                if lastPresentedShareURL == item.fileURL {
                    lastPresentedShareURL = nil
                }
            }
        }
        #endif
    }

    @MainActor
    public static func renderMilestonePostcardPng(
        spec: MilestonePostcardSpec,
        theme: TvTheme
    ) -> URL? {
        let content = MilestonePostcardExportCanvasView(theme: theme, spec: spec)
        let renderer = ImageRenderer(content: content)
        renderer.proposedSize = ProposedViewSize(width: 540, height: 960)
        renderer.scale = 2.0

        let fileURL = TraVerseShareTempStorage.shareTempDirectory()
            .appendingPathComponent("traverse-milestone-9x16-\(UUID().uuidString.lowercased()).png")

        #if canImport(UIKit)
        guard let uiImage = renderer.uiImage, let data = uiImage.pngData() else { return nil }
        do {
            try data.write(to: fileURL, options: .atomic)
            return fileURL
        } catch {
            return nil
        }
        #elseif canImport(ImageIO)
        guard let cgImage = renderer.cgImage,
              let pngData = CFDataCreateMutable(nil, 0),
              let destination = CGImageDestinationCreateWithData(pngData, "public.png" as CFString, 1, nil) else {
            return nil
        }
        CGImageDestinationAddImage(destination, cgImage, nil)
        guard CGImageDestinationFinalize(destination) else {
            return nil
        }
        do {
            try (pngData as Data).write(to: fileURL, options: .atomic)
            return fileURL
        } catch {
            return nil
        }
        #else
        return nil
        #endif
    }
}

// MARK: - Tab 4 · Настройки (Clean InsetGrouped + 4-Theme Preview Tiles + De-duplicated Data/Import)

private struct DiagnosticsShareItem: Identifiable {
    let id = UUID()
    let fileURL: URL
}

public struct SettingsHubView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject private var store: TraVerseUiStore
    @State private var diagnosticsShareItem: DiagnosticsShareItem?

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let privacyValue: String = store.privacyZone.activeZoneCount > 0
            ? "\(store.privacyZone.zoneName) · \(store.privacyZone.formattedRadiusLower)"
            : "Не настроена"
        let activeCityName = store.regionPackManager.activePackId == nil
            ? RegionPackDisplayNameResolver.localizedName(
                packId: store.atlasMap.activePackName,
                fallback: store.atlasMap.activePackName
            )
            : store.atlasMap.locationTitle
        let packValue: String = store.atlasMap.activePackSizeLabel == "—"
            ? activeCityName
            : "\(activeCityName) · \(store.atlasMap.activePackSizeLabel)"

        ScrollViewReader { scrollProxy in
            TraVerseScrollableColumn(bottomInsetExtra: sizing.floatingTabBarClearance) {
                Text("Настройки")
                    .tvTextStyle(theme.typography.titleLarge)
                    .foregroundStyle(theme.colors.inkPrimary)

            // Group 1 — Оформление (Alabaster / Alpine / Obsidian + Авто)
            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("Оформление")
                    .tvTextStyle(theme.typography.sectionTitle)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .padding(.top, theme.metrics.spacingSm)

                HStack(spacing: theme.metrics.spacingSm) {
                    ForEach(TraVerseVisualThemeSelection.allCases) { option in
                        ThemePreviewTileButton(
                            selection: option,
                            isSelected: store.visualThemeSelection == option,
                            sizing: sizing
                        ) {
                            TvHaptics.trigger(.lightImpact)
                            withAnimation(TvMotion.resolvedEaseInOut(TvMotion.themeCrossfade, reduceMotion: reduceMotion)) {
                                store.setVisualThemeSelection(option)
                            }
                        }
                    }
                }
                .padding(theme.metrics.spacingMd)
                .background(theme.colors.surfacePrimary, in: cardShape)
                .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
            }

            // Group 2 — Карта и приватность
            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("Карта и приватность")
                    .tvTextStyle(theme.typography.sectionTitle)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .padding(.top, theme.metrics.spacingMd)

                VStack(spacing: 0) {
                    settingsGroupedRow(
                        icon: .downloadOffline,
                        title: "Офлайн-карты",
                        value: packValue,
                        sizing: sizing
                    ) {
                        store.navigate(to: .mapHomeOffline)
                    }

                    Rectangle()
                        .fill(theme.colors.borderSeparator)
                        .frame(height: sizing.hairline)
                        .padding(.leading, theme.metrics.touchMin + theme.metrics.spacingMd)

                    settingsGroupedRow(
                        icon: .shield,
                        title: "Зоны приватности",
                        value: privacyValue,
                        sizing: sizing
                    ) {
                        store.navigate(to: .settingsPrivacyZoneEdit)
                    }

                    Rectangle()
                        .fill(theme.colors.borderSeparator)
                        .frame(height: sizing.hairline)
                        .padding(.leading, theme.metrics.touchMin + theme.metrics.spacingMd)

                    HStack(spacing: theme.metrics.spacingMd) {
                        TvIconView(.pause, size: theme.metrics.spacingLg, color: theme.colors.inkSecondary, weight: .medium)
                            .frame(width: theme.metrics.spacingXl)

                        Toggle(isOn: Binding(
                            get: { store.activeRide.isAutoPauseEnabled },
                            set: { store.setAutoPauseEnabled($0) }
                        )) {
                            Text("Автопауза на светофорах")
                                .tvTextStyle(theme.typography.bodyPrimary)
                                .foregroundStyle(theme.colors.inkPrimary)
                                .lineLimit(1)
                                .minimumScaleFactor(0.85)
                        }
                        .tint(theme.colors.accentPrimary)
                    }
                    .padding(.horizontal, theme.metrics.spacingLg)
                    .padding(.vertical, theme.metrics.spacingMd)
                    .frame(minHeight: theme.metrics.touchMin)
                }
                .background(theme.colors.surfaceCard, in: cardShape)
            }

            // Group 3 — Данные и перенос (de-duplicated Import + Apple Health + Backup)
            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("Данные и перенос")
                    .tvTextStyle(theme.typography.sectionTitle)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .padding(.top, theme.metrics.spacingMd)

                VStack(spacing: 0) {
                    settingsGroupedRow(
                        icon: .downloadOffline,
                        title: "Импорт поездок",
                        value: "FIT · GPX · Health",
                        sizing: sizing
                    ) {
                        store.navigate(to: .importLocalBulkZip)
                    }

                    Rectangle()
                        .fill(theme.colors.borderSeparator)
                        .frame(height: sizing.hairline)
                        .padding(.leading, theme.metrics.touchMin + theme.metrics.spacingMd)

                    settingsGroupedRow(
                        icon: .archive,
                        title: "Резервная копия",
                        value: Self.formatRussianRideCount(store.manualBackup.rideCount),
                        sizing: sizing
                    ) {
                        store.navigate(to: .settingsBackupManualZip)
                    }
                }
                .background(theme.colors.surfaceCard, in: cardShape)
            }

            // Group 4 — Подписка и приложение
            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("Подписка и приложение")
                    .tvTextStyle(theme.typography.sectionTitle)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .padding(.top, theme.metrics.spacingMd)

                VStack(spacing: 0) {
                    settingsGroupedRow(
                        icon: .hexagon,
                        title: "TraVerse Pro",
                        value: store.effectiveHasProAccess ? "Активна" : "14 дней бесплатно",
                        accentIcon: true,
                        sizing: sizing
                    ) {
                        store.navigate(to: .paywallProOffer)
                    }

                    Rectangle()
                        .fill(theme.colors.borderSeparator)
                        .frame(height: sizing.hairline)
                        .padding(.leading, theme.metrics.touchMin + theme.metrics.spacingMd)

                    VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                        HStack {
                            Text("О приложении")
                                .tvTextStyle(theme.typography.bodyPrimary)
                                .foregroundStyle(theme.colors.inkPrimary)
                            Spacer(minLength: theme.metrics.spacingSm)
                            Text("Версия 3.0")
                                .tvTextStyle(theme.typography.bodySecondary)
                                .foregroundStyle(theme.colors.inkSecondary)
                        }

                        Text("Картографические данные © OpenStreetMap contributors (ODbL). Маршрутизация и туман войны работают полностью офлайн на вашем устройстве.")
                            .tvTextStyle(theme.typography.captionMetric)
                            .foregroundStyle(theme.colors.inkSecondary)
                            .fixedSize(horizontal: false, vertical: true)

                        TraVerseLegalLinksRow()

                        Button {
                            if let url = store.exportDiagnosticsReport() {
                                diagnosticsShareItem = DiagnosticsShareItem(fileURL: url)
                            }
                        } label: {
                            HStack(spacing: theme.metrics.spacingXs) {
                                TvIconView(.share, size: theme.metrics.spacingMd + sizing.borderStrong, color: theme.colors.inkSecondary, weight: .medium)
                                Text("Экспортировать диагностику")
                                    .tvTextStyle(theme.typography.bodySecondary)
                                    .foregroundStyle(theme.colors.inkSecondary)
                            }
                            .frame(minHeight: theme.metrics.touchMin)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(theme.metrics.spacingLg)
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .background(theme.colors.surfaceCard, in: cardShape)
            }

            Color.clear
                .frame(height: sizing.floatingTabBarClearance)
                .id("settings-bottom-clearance")
        }
        #if DEBUG
        .onAppear {
            guard ProcessInfo.processInfo.arguments.contains("--qa-scroll-bottom") else { return }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
                scrollProxy.scrollTo("settings-bottom-clearance", anchor: .bottom)
            }
        }
        #endif
        }
        #if canImport(UIKit)
        .sheet(item: $diagnosticsShareItem) { item in
            MilestonePostcardActivityShareSheet(items: [item.fileURL])
        }
        #endif
    }

    private func settingsGroupedRow(
        icon: TvIcon,
        title: String,
        value: String,
        accentIcon: Bool = false,
        sizing: TraVerseUiLayoutMetrics,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: theme.metrics.spacingMd) {
                TvIconView(
                    icon,
                    size: theme.metrics.spacingLg,
                    color: accentIcon ? theme.colors.accentPrimary : theme.colors.inkSecondary,
                    weight: .medium
                )
                .frame(width: theme.metrics.spacingXl)

                Text(title)
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                    .layoutPriority(1)

                Spacer(minLength: theme.metrics.spacingSm)

                Text(value)
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .lineLimit(1)
                    .truncationMode(.tail)

                TvIconView(.chevronForward, size: theme.metrics.spacingMd + sizing.hairline, color: theme.colors.inkTertiary, weight: .semibold)
            }
            .padding(.horizontal, theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudSecondary)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(title): \(value)")
    }

    private static func formatRussianRideCount(_ count: Int) -> String {
        let mod100 = abs(count) % 100
        let mod10 = abs(count) % 10
        if mod10 == 1 && mod100 != 11 {
            return "\(count) поездка"
        }
        if (2...4).contains(mod10) && !(12...14).contains(mod100) {
            return "\(count) поездки"
        }
        return "\(count) поездок"
    }
}

private struct ThemePreviewTileButton: View {
    @Environment(\.tvTheme) private var theme

    let selection: TraVerseVisualThemeSelection
    let isSelected: Bool
    let sizing: TraVerseUiLayoutMetrics
    let action: () -> Void

    var body: some View {
        let tileShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let alabasterTheme = TvTheme.resolve(preset: .alabaster, mode: .atlasLight)
        let alpineTheme = TvTheme.resolve(preset: .alpine, mode: .atlasLight)
        let obsidianTheme = TvTheme.resolve(preset: .obsidian, mode: .atlasDark)

        Button(action: action) {
            VStack(spacing: theme.metrics.spacingXs) {
                Canvas { context, size in
                    let w = size.width
                    let h = size.height
                    guard w > 1, h > 1 else { return }

                    switch selection {
                    case .auto:
                        // 50/50 split Alabaster (left) | Obsidian (right)
                        context.fill(Path(CGRect(x: 0, y: 0, width: w * 0.5, height: h)), with: .color(alabasterTheme.mapFog.land.color))
                        context.fill(Path(CGRect(x: w * 0.5, y: 0, width: w * 0.5, height: h)), with: .color(obsidianTheme.mapFog.land.color))
                        drawRouteSwatch(context: &context, size: size, casing: alabasterTheme.colors.mapRouteCasing, stroke: alabasterTheme.colors.mapPlannedRoute, half: .left)
                        drawRouteSwatch(context: &context, size: size, casing: obsidianTheme.colors.mapRouteCasing, stroke: obsidianTheme.colors.mapPlannedRoute, half: .right)
                    case .alabaster:
                        context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(alabasterTheme.mapFog.land.color))
                        drawRouteSwatch(context: &context, size: size, casing: alabasterTheme.colors.mapRouteCasing, stroke: alabasterTheme.colors.mapPlannedRoute, half: .full)
                    case .alpine:
                        context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(alpineTheme.mapFog.land.color))
                        drawRouteSwatch(context: &context, size: size, casing: alpineTheme.colors.mapRouteCasing, stroke: alpineTheme.colors.mapPlannedRoute, half: .full)
                    case .obsidian:
                        context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(obsidianTheme.mapFog.land.color))
                        drawRouteSwatch(context: &context, size: size, casing: obsidianTheme.colors.mapRouteCasing, stroke: obsidianTheme.colors.mapPlannedRoute, half: .full)
                    }
                }
                .frame(maxWidth: .infinity, minHeight: sizing.themeTileHeight, maxHeight: sizing.themeTileHeight)
                .clipShape(tileShape)
                .overlay(
                    tileShape.strokeBorder(
                        isSelected ? theme.colors.accentPrimary : theme.colors.borderSeparator,
                        lineWidth: isSelected ? sizing.borderStrong : sizing.hairline
                    )
                )

                Text(selection.displayNameRu)
                    .tvTextStyle(theme.typography.captionMetric)
                    .fontWeight(isSelected ? .semibold : .medium)
                    .foregroundStyle(isSelected ? theme.colors.accentPrimary : theme.colors.inkSecondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Тема: \(selection.displayNameRu)")
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }

    private enum SwatchHalf { case full, left, right }

    private func drawRouteSwatch(
        context: inout GraphicsContext,
        size: CGSize,
        casing: Color,
        stroke: Color,
        half: SwatchHalf
    ) {
        let w = size.width
        let h = size.height
        var path = Path()
        switch half {
        case .full:
            path.move(to: CGPoint(x: w * 0.16, y: h * 0.72))
            path.addQuadCurve(to: CGPoint(x: w * 0.84, y: h * 0.28), control: CGPoint(x: w * 0.48, y: h * 0.24))
        case .left:
            path.move(to: CGPoint(x: w * 0.14, y: h * 0.72))
            path.addLine(to: CGPoint(x: w * 0.50, y: h * 0.48))
        case .right:
            path.move(to: CGPoint(x: w * 0.50, y: h * 0.48))
            path.addLine(to: CGPoint(x: w * 0.86, y: h * 0.28))
        }
        context.stroke(path, with: .color(casing), style: StrokeStyle(lineWidth: 6.5, lineCap: .round, lineJoin: .round))
        context.stroke(path, with: .color(stroke), style: StrokeStyle(lineWidth: 3.8, lineCap: .round, lineJoin: .round))
    }
}

// MARK: - Unified Import Screen (Files + Apple Health Read & Opt-in Write-Back)

public struct ImportLocalBulkZipView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore
    @State private var isFileImporterPresented = false

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let progressPct = Int((store.bulkImport.progressFraction * 100.0).rounded())
        let rowState: TvDownloadRowState = {
            switch store.bulkImport.phase {
            case .idle: return .default
            case .running: return .downloading
            case .completed: return .installed
            case .cancelled: return .offlineError
            }
        }()

        TraVerseScrollableColumn {
            TraVerseNavigationBackBar(
                parentLabel: store.backParentTitle,
                title: "Импорт поездок",
                onBack: { store.navigateBack() }
            )

            // Section 1: File Import (.fit, .gpx, .tcx, .zip)
            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                Text("Файлы поездок")
                    .tvTextStyle(theme.typography.sectionTitle)
                    .foregroundStyle(theme.colors.inkPrimary)

                Text("Загрузите файлы .fit, .gpx, .tcx или архив .zip из Strava, Garmin или Wahoo. Дубликаты пропускаются автоматически.")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)

                if store.bulkImport.phase != .idle {
                    TvDownloadRowCard(
                        title: store.bulkImport.archiveName.isEmpty ? "Архив поездок" : store.bulkImport.archiveName,
                        subtitle: "\(store.bulkImport.processedCount) из \(store.bulkImport.totalCount) поездок · +\(store.bulkImport.unlockedHexCount) новых участков",
                        actionLabel: "\(progressPct)%",
                        state: rowState,
                        progress: store.bulkImport.progressFraction
                    )
                }

                if let errorMessage = store.bulkImport.errorMessage {
                    TvToast(message: errorMessage, tone: .error)
                }

                TvPrimaryButton(
                    title: "Выбрать файлы (.fit, .gpx, .tcx, .zip)",
                    state: store.bulkImport.phase == .running ? .loading : .default
                ) {
                    isFileImporterPresented = true
                }
            }
            .padding(theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceCard, in: cardShape)

            // Section 2: Apple Health (Read Import + Opt-in Write-Back in ONE place)
            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                Text("Apple Health")
                    .tvTextStyle(theme.typography.sectionTitle)
                    .foregroundStyle(theme.colors.inkPrimary)

                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    Text("Синхронизация с Apple Health")
                        .tvTextStyle(theme.typography.bodyPrimary)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Text("Импортирует прошлые велотренировки для личной карты на устройстве.")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)

                    if let hkError = store.healthKitOnboarding.errorMessage {
                        TvToast(message: hkError, tone: .error)
                    } else if let hkStatus = store.healthKitOnboarding.statusMessage {
                        TvToast(message: hkStatus, tone: .success)
                    }

                    TvSecondaryButton(
                        title: store.healthKitOnboarding.isImporting
                            ? "Синхронизируем Apple Health…"
                            : "Загрузить из Apple Health",
                        state: store.healthKitOnboarding.isImporting ? .disabled : .default
                    ) {
                        Task {
                            await store.requestHealthKitImport()
                        }
                    }
                }

                Rectangle()
                    .fill(theme.colors.borderSeparator)
                    .frame(height: sizing.hairline)

                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    HStack(alignment: .center, spacing: theme.metrics.spacingMd) {
                        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                            Text("Записывать поездки в Apple Health")
                                .tvTextStyle(theme.typography.bodyPrimary)
                                .foregroundStyle(theme.colors.inkPrimary)
                                .fixedSize(horizontal: false, vertical: true)
                            Text("Только поездки, записанные напрямую в TraVerse.")
                                .tvTextStyle(theme.typography.bodySecondary)
                                .foregroundStyle(theme.colors.inkSecondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)

                        Toggle(
                            "Записывать поездки в Apple Health",
                            isOn: Binding(
                                get: { store.healthKitWriteBack.isEnabled },
                                set: { newValue in
                                    Task {
                                        await store.setHealthKitWriteBackEnabled(newValue)
                                    }
                                }
                            )
                        )
                        .labelsHidden()
                        .tint(theme.colors.accentPrimary)
                        .disabled(store.healthKitWriteBack.isUpdatingAuthorization)
                        .accessibilityLabel("Записывать поездки в Apple Health")
                    }
                    .frame(minHeight: theme.metrics.touchMin)

                    if let statusMessage = store.healthKitWriteBack.statusMessage {
                        TvToast(
                            message: statusMessage,
                            tone: store.healthKitWriteBack.isEnabled ? .success : .info,
                            showIcon: false
                        )
                    } else if let errorMessage = store.healthKitWriteBack.errorMessage {
                        TvToast(message: errorMessage, tone: .error)
                    }
                }
            }
            .padding(theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceCard, in: cardShape)
        }
        .fileImporter(
            isPresented: $isFileImporterPresented,
            allowedContentTypes: [.zip, .xml, .data],
            allowsMultipleSelection: true
        ) { result in
            switch result {
            case .success(let urls):
                Task {
                    await SecurityScopedFileAccess.withSecurityScopedAccess(to: urls) { scopedURLs in
                        await store.handleImportedActivityFiles(scopedURLs)
                    }
                }
            case .failure:
                store.bulkImport.errorMessage = "Не удалось открыть выбранный файл поездки."
            }
        }
    }
}

// MARK: - 65% Live MapLibre Privacy Zone Editor (500 м – 3 км, Center Lock on Existing Zone)

public struct SettingsPrivacyZoneEditView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let isLocked = store.privacyZone.isExistingZoneCenterLocked

        GeometryReader { proxy in
            let mapHeight = max(theme.metrics.touchHudPrimary * 5, proxy.size.height * 0.65)

            VStack(spacing: 0) {
                ZStack {
                    TraVerseMapViewportBackdrop(
                        context: store.makeMapViewportContext(for: .privacyZoneEditor),
                        provider: store.mapViewportProvider,
                        onSelectCoordinate: isLocked ? nil : { store.selectPrivacyZoneCenter($0) }
                    )

                    // Centered «Дом» pin overlay for intuitive pan-under-pin selection
                    VStack(spacing: theme.metrics.spacingXs) {
                        ZStack {
                            Circle()
                                .fill(theme.colors.accentPrimary)
                                .frame(width: theme.metrics.spacing2xl + theme.metrics.spacingSm, height: theme.metrics.spacing2xl + theme.metrics.spacingSm)
                            TvIconView(.shield, size: theme.metrics.spacingLg, color: theme.colors.inkOnAccent, weight: .semibold)
                        }
                        Text(store.privacyZone.zoneName)
                            .tvTextStyle(theme.typography.captionMetric)
                            .fontWeight(.semibold)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .padding(.horizontal, theme.metrics.spacingSm)
                            .padding(.vertical, theme.metrics.spacingXs)
                            .tvSurfaceGlass(
                                role: .floatingControl,
                                cornerRadius: theme.metrics.radiusPill,
                                preference: store.surfaceGlassPreference,
                                overrideReduceTransparency: store.overrideReduceTransparency
                            )
                    }
                    .allowsHitTesting(false)
                }
                .frame(maxWidth: .infinity, minHeight: mapHeight, maxHeight: mapHeight)
                .overlay(alignment: .top) {
                    HStack(spacing: theme.metrics.spacingSm) {
                        Button {
                            TvHaptics.trigger(.lightImpact)
                            store.navigateBack()
                        } label: {
                            HStack(spacing: theme.metrics.spacingXs) {
                                TvIconView(.back, size: theme.metrics.spacingMd + sizing.borderStrong, color: theme.colors.accentPrimary, weight: .semibold)
                                Text(store.backParentTitle)
                                    .tvTextStyle(theme.typography.bodySecondary)
                                    .fontWeight(.semibold)
                                    .foregroundStyle(theme.colors.accentPrimary)
                            }
                            .padding(.horizontal, theme.metrics.spacingMd)
                            .frame(minHeight: theme.metrics.touchMin)
                            .tvSurfaceGlass(
                                role: .floatingControl,
                                cornerRadius: theme.metrics.radiusPill,
                                preference: store.surfaceGlassPreference,
                                overrideReduceTransparency: store.overrideReduceTransparency
                            )
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Назад: \(store.backParentTitle)")

                        Spacer(minLength: theme.metrics.spacingSm)

                        if store.privacyZone.activeZoneCount >= 1 {
                            Button {
                                TvHaptics.trigger(.selection)
                                store.beginAddingNewPrivacyZone()
                            } label: {
                                Text("+ Зона")
                                    .tvTextStyle(theme.typography.bodySecondary)
                                    .fontWeight(.semibold)
                                    .foregroundStyle(theme.colors.accentPrimary)
                                    .lineLimit(1)
                                    .padding(.horizontal, theme.metrics.spacingMd)
                                    .frame(minHeight: theme.metrics.touchMin)
                                    .tvSurfaceGlass(
                                        role: .floatingControl,
                                        cornerRadius: theme.metrics.radiusPill,
                                        preference: store.surfaceGlassPreference,
                                        overrideReduceTransparency: store.overrideReduceTransparency
                                    )
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Добавить зону приватности")
                        }
                    }
                    .padding(.horizontal, theme.metrics.safeAreaSide)
                    .padding(.top, theme.metrics.spacingSm)
                }

                ScrollView {
                    VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                        HStack(alignment: .firstTextBaseline) {
                            Text("Зона «\(store.privacyZone.zoneName)»")
                                .tvTextStyle(theme.typography.titleScreen)
                                .foregroundStyle(theme.colors.inkPrimary)
                            Spacer(minLength: theme.metrics.spacingSm)
                            Text(store.privacyZone.formattedRadiusLower)
                                .tvTextStyle(theme.typography.metricInline)
                                .foregroundStyle(theme.colors.accentPrimary)
                        }

                        if isLocked {
                            Text("Центр сохранённой зоны зафиксирован для защиты адреса. Можно изменить радиус или удалить и создать зону заново.")
                                .tvTextStyle(theme.typography.bodySecondary)
                                .foregroundStyle(theme.colors.inkSecondary)
                                .fixedSize(horizontal: false, vertical: true)
                        } else {
                            Text("Сдвиньте карту под метку «Дом» и выберите радиус скрытия от 500 м до 3 км.")
                                .tvTextStyle(theme.typography.bodySecondary)
                                .foregroundStyle(theme.colors.inkSecondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }

                        VStack(spacing: theme.metrics.spacingXs) {
                            Slider(
                                value: Binding(
                                    get: { store.privacyZone.normalizedRadius },
                                    set: { store.updatePrivacyZoneRadius(normalizedValue: $0) }
                                ),
                                in: 0.0...1.0
                            )
                            .tint(theme.colors.accentPrimary)
                            .accessibilityLabel("Радиус зоны приватности")

                            HStack {
                                Text("500 м")
                                    .tvTextStyle(theme.typography.captionMetric)
                                    .foregroundStyle(theme.colors.inkTertiary)
                                Spacer()
                                Text("3 км")
                                    .tvTextStyle(theme.typography.captionMetric)
                                    .foregroundStyle(theme.colors.inkTertiary)
                            }
                        }

                        if let errorMessage = store.privacyZone.errorMessage {
                            TvToast(message: errorMessage, tone: .error)
                        } else if let statusMessage = store.privacyZone.statusMessage {
                            TvToast(message: statusMessage, tone: .success)
                        }

                        HStack(spacing: theme.metrics.spacingSm) {
                            if isLocked, store.privacyZone.editingZoneId != nil {
                                Button {
                                    TvHaptics.trigger(.warning)
                                    _ = store.deleteActivePrivacyZone()
                                } label: {
                                    Text("Удалить")
                                        .tvTextStyle(theme.typography.buttonLabel)
                                        .foregroundStyle(theme.colors.accentTimerRed)
                                        .padding(.horizontal, theme.metrics.spacingLg)
                                        .frame(minHeight: theme.metrics.touchMin + theme.metrics.spacingXs)
                                        .background(theme.colors.surfaceElevated, in: RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous))
                                }
                                .buttonStyle(.plain)
                            }

                            TraVerseAccentPrimaryButton(
                                title: "Сохранить",
                                isLoading: store.privacyZone.isSaving
                            ) {
                                store.savePrivacyZone()
                            }
                        }
                    }
                    .padding(theme.metrics.spacingLg)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(theme.colors.surfaceCard, in: cardShape)
            }
        }
        .background(theme.colors.surfaceBase)
    }
}

// MARK: - Tab 3 · Гараж (220pt Airy 3D Showroom + Elevated Wear Highlighting + 5s Undo)

public struct GarageBikeDetailView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let currentIsDefault = store.bikeGarage.bikes.first(where: { $0.id == store.bikeGarage.selectedBikeId })?.bike.isDefault ?? true
        let chainSeverity = GarageWearHighlightPolicy.toResourceStatus(store.bikeGarage.chainWearFraction)
        let padsSeverity = GarageWearHighlightPolicy.toResourceStatus(store.bikeGarage.padsWearFraction)
        let wearInputs = StudioBikeWearInput.build(
            from: store.bikeGarage.componentStatuses,
            fallbackChainWearFraction: store.bikeGarage.chainWearFraction,
            fallbackPadsWearFraction: store.bikeGarage.padsWearFraction,
            fallbackChainRemainingKm: store.bikeGarage.chainRemainingKm,
            fallbackPadsRemainingKm: store.bikeGarage.padsRemainingKm
        )

        ScrollViewReader { scrollProxy in
            TraVerseScrollableColumn(
                bottomInsetExtra: theme.metrics.touchHudPrimary + theme.metrics.spacing2xl,
                showsTopSafeAreaShield: true
            ) {
                HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                    Text("Гараж")
                        .font(theme.typography.symbolFont(size: theme.typography.titleLarge.fontSize, weight: .bold))
                        .foregroundStyle(theme.colors.inkPrimary)

                    Spacer(minLength: theme.metrics.spacingSm)

                    Button {
                        TvHaptics.trigger(.lightImpact)
                        store.openCreateBikeScreen()
                    } label: {
                        TvIconView(.plus, size: theme.metrics.spacingLg, color: theme.colors.inkPrimary, weight: .semibold)
                            .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                            .background(theme.colors.surfaceCard, in: Circle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Добавить велосипед")
                }

                if store.bikeGarage.isLoading {
                    TvLoadingSkeleton(lineCount: 4)
                } else if store.bikeGarage.bikeCount == 0 {
                    VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                        Text("Добавьте ваш велосипед")
                            .tvTextStyle(theme.typography.titleScreen)
                            .foregroundStyle(theme.colors.inkPrimary)
                        Text("Мы подберём профиль маршрутов и будем автоматически считать пробег цепи и тормозных колодок.")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkSecondary)
                            .fixedSize(horizontal: false, vertical: true)
                        TvPrimaryButton(title: "Добавить велосипед") {
                            store.openCreateBikeScreen()
                        }
                    }
                    .padding(theme.metrics.spacingLg)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(theme.colors.surfaceCard, in: cardShape)
                } else {
                    if store.bikeGarage.bikes.count >= 2 {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: theme.metrics.spacingSm) {
                                ForEach(store.bikeGarage.bikes) { item in
                                    let isSelected = item.id == store.bikeGarage.selectedBikeId
                                    let chipShape = Capsule(style: .continuous)
                                    Button {
                                        TvHaptics.trigger(.selection)
                                        store.selectGarageBike(id: item.id)
                                    } label: {
                                        Text(item.bike.name)
                                            .tvTextStyle(theme.typography.captionMetric)
                                            .fontWeight(isSelected ? .semibold : .medium)
                                            .foregroundStyle(isSelected ? theme.colors.accentPrimary : theme.colors.inkSecondary)
                                            .lineLimit(1)
                                            .padding(.horizontal, theme.metrics.spacingMd)
                                            .frame(minHeight: theme.metrics.touchMin)
                                            .background(
                                                isSelected ? theme.colors.accentPrimarySoft : theme.colors.surfaceSunken,
                                                in: chipShape
                                            )
                                            .overlay(
                                                chipShape.strokeBorder(
                                                    isSelected ? theme.colors.accentPrimary : theme.colors.borderSubtle,
                                                    lineWidth: sizing.hairline
                                                )
                                            )
                                    }
                                    .buttonStyle(.plain)
                                    .accessibilityLabel(item.bike.name)
                                    .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                                }
                            }
                        }
                    }

                    let debugInitialAngle: Double? = {
                        #if DEBUG
                        return store.bikeGarage.turntableInitialAngleDeg
                        #else
                        return nil
                        #endif
                    }()

                    TraVerseGarageBikeHeroCard(
                        bikeName: store.bikeGarage.bikeName,
                        profile: store.bikeGarage.valhallaProfile,
                        totalDistanceLabel: store.bikeGarage.totalDistanceLabel,
                        rideCount: store.bikeGarage.rideCount,
                        isDefault: currentIsDefault,
                        chainWearFraction: store.bikeGarage.chainWearFraction,
                        padsWearFraction: store.bikeGarage.padsWearFraction,
                        wearInputs: wearInputs,
                        selectedAnchorKey: store.bikeGarage.focusedMaintenanceComponent?.anchorKey,
                        initialAngleDeg: debugInitialAngle,
                        onEdit: { store.openEditBikeScreen() },
                        onSelectProfile: { profile in
                            _ = store.switchActiveBikeValhallaProfile(profile)
                        },
                        onSelectedAnchorChanged: { nextAnchor in
                            store.focusGarageMaintenanceComponent(nextAnchor?.maintenanceFocus)
                        },
                        onFocusComponent: { component in
                            store.focusGarageMaintenanceComponent(component)
                        },
                        onQuickServicePin: { pin in
                            withAnimation(TvMotion.resolved(TvMotion.maintenanceReset, reduceMotion: reduceMotion)) {
                                if let scheduleId = pin.scheduleId {
                                    store.recordComponentServiced(scheduleId: scheduleId)
                                } else if pin.anchorKey == .chain {
                                    store.resetChainLubrication()
                                } else if pin.anchorKey == .brakePads {
                                    store.resetBrakePads()
                                }
                            }
                        }
                    )
                    .id("garage-hero-stage")

                    // Section: Уход и износ (24pt top spacing, 100% -> 0% remaining bars, История when >= 1 entry, + Компонент, 5s Undo banner)
                    VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                        HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                            Text("Уход и износ")
                                .font(theme.typography.symbolFont(size: theme.typography.sectionTitle.fontSize, weight: .bold))
                                .foregroundStyle(theme.colors.inkPrimary)

                            Spacer(minLength: theme.metrics.spacingXs)

                            if !store.bikeGarage.maintenanceHistory.isEmpty {
                                Button {
                                    TvHaptics.trigger(.selection)
                                    store.bikeGarage.isHistorySheetPresented = true
                                } label: {
                                    Text("История")
                                        .tvTextStyle(theme.typography.captionMetric)
                                        .fontWeight(.semibold)
                                        .foregroundStyle(theme.colors.inkSecondary)
                                        .padding(.horizontal, theme.metrics.spacingSm)
                                        .frame(minHeight: theme.metrics.touchMin)
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("История обслуживания ТО")
                            }

                            Button {
                                TvHaptics.trigger(.selection)
                                store.bikeGarage.isAddComponentSheetPresented = true
                            } label: {
                                Text("+ Компонент")
                                    .tvTextStyle(theme.typography.captionMetric)
                                    .fontWeight(.semibold)
                                    .foregroundStyle(theme.colors.accentPrimary)
                                    .padding(.horizontal, theme.metrics.spacingSm)
                                    .frame(minHeight: theme.metrics.touchMin)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Добавить компонент велосипеда")
                        }
                        .padding(.top, theme.metrics.spacingXl)

                        if !store.bikeGarage.componentStatuses.isEmpty {
                            VStack(spacing: 0) {
                                ForEach(Array(store.bikeGarage.componentStatuses.enumerated()), id: \.element.id) { idx, status in
                                    let mappedFocus = BikeMaintenanceFocus.fromPreset(status.preset)
                                    let rowFocused = mappedFocus != nil && store.bikeGarage.focusedMaintenanceComponent == mappedFocus
                                    let rowAnchorId = status.preset == .chain
                                        ? "garage-wear-chain"
                                        : (status.preset == .brakePads ? "garage-wear-pads" : "garage-wear-\(status.id)")

                                    GarageComponentRowView(
                                        status: status,
                                        isFocused: rowFocused,
                                        onFocusRow: mappedFocus.map { targetFocus in
                                            {
                                                TvHaptics.trigger(.selection)
                                                let nextFocus: BikeMaintenanceFocus? = (store.bikeGarage.focusedMaintenanceComponent == targetFocus)
                                                    ? nil
                                                    : targetFocus
                                                store.focusGarageMaintenanceComponent(nextFocus)
                                                if nextFocus != nil {
                                                    withAnimation(TvMotion.resolvedEaseOut(TvMotion.tabSwitch, reduceMotion: reduceMotion)) {
                                                        scrollProxy.scrollTo("garage-hero-stage", anchor: .top)
                                                    }
                                                }
                                            }
                                        },
                                        onService: {
                                            withAnimation(TvMotion.resolved(TvMotion.maintenanceReset, reduceMotion: reduceMotion)) {
                                                store.recordComponentServiced(scheduleId: status.schedule.id)
                                            }
                                        },
                                        onDelete: {
                                            _ = store.deleteMaintenanceComponent(scheduleId: status.schedule.id)
                                        }
                                    )
                                    .id(rowAnchorId)

                                    if idx < store.bikeGarage.componentStatuses.count - 1 {
                                        Rectangle()
                                            .fill(theme.colors.borderSubtle)
                                            .frame(height: sizing.hairline)
                                            .padding(.leading, theme.metrics.spacingLg)
                                    }
                                }
                            }
                            .clipShape(cardShape)
                            .background(theme.colors.surfacePrimary, in: cardShape)
                            .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
                        } else {
                            let chainOverdueKm = max(0, store.bikeGarage.chainKmCurrent - store.bikeGarage.chainKmLimit)
                            let padsOverdueKm = max(0, store.bikeGarage.padsKmCurrent - store.bikeGarage.padsKmLimit)
                            let chainSubtitle: String = {
                                if store.bikeGarage.chainRemainingPercent == 0 {
                                    return chainOverdueKm > 0
                                        ? "Пробег превышен на \(TraVerseUiStore.formatGroupedInt(chainOverdueKm)) км"
                                        : "Пора смазать цепь"
                                }
                                return "Осталось \(TraVerseUiStore.formatGroupedInt(store.bikeGarage.chainRemainingKm)) км"
                            }()
                            let padsSubtitle: String = {
                                if store.bikeGarage.padsRemainingPercent == 0 {
                                    return padsOverdueKm > 0
                                        ? "Пробег превышен на \(TraVerseUiStore.formatGroupedInt(padsOverdueKm)) км"
                                        : "Пора заменить колодки"
                                }
                                return "Осталось \(TraVerseUiStore.formatGroupedInt(store.bikeGarage.padsRemainingKm)) км"
                            }()

                            VStack(spacing: 0) {
                                maintenanceWearRow(
                                    id: "garage-wear-chain",
                                    icon: .link,
                                    title: "Цепь",
                                    subtitle: chainSubtitle,
                                    remainingPercent: max(0, min(100, store.bikeGarage.chainRemainingPercent)),
                                    severity: chainSeverity,
                                    actionTitle: "Смазал",
                                    isFocused: store.bikeGarage.focusedMaintenanceComponent == .chain,
                                    sizing: sizing
                                ) {
                                    withAnimation(TvMotion.resolved(TvMotion.maintenanceReset, reduceMotion: reduceMotion)) {
                                        store.resetChainLubrication()
                                    }
                                }

                                Rectangle()
                                    .fill(theme.colors.borderSubtle)
                                    .frame(height: sizing.hairline)
                                    .padding(.leading, theme.metrics.spacingLg)

                                maintenanceWearRow(
                                    id: "garage-wear-pads",
                                    icon: .wrench,
                                    title: "Тормозные колодки",
                                    subtitle: padsSubtitle,
                                    remainingPercent: max(0, min(100, store.bikeGarage.padsRemainingPercent)),
                                    severity: padsSeverity,
                                    actionTitle: "Заменил",
                                    isFocused: store.bikeGarage.focusedMaintenanceComponent == .pads,
                                    sizing: sizing
                                ) {
                                    withAnimation(TvMotion.resolved(TvMotion.maintenanceReset, reduceMotion: reduceMotion)) {
                                        store.resetBrakePads()
                                    }
                                }
                            }
                            .clipShape(cardShape)
                            .background(theme.colors.surfacePrimary, in: cardShape)
                            .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
                        }
                    }
                }

                if let errorMessage = store.bikeGarage.errorMessage {
                    TvToast(message: errorMessage, tone: .error)
                }
            }
            .overlay(alignment: .bottom) {
                if let undoMessage = store.bikeGarage.pendingMaintenanceUndoMessage {
                    GarageMaintenanceUndoBannerView(
                        message: undoMessage,
                        canEditNote: store.bikeGarage.pendingUndoState != nil,
                        onEditNote: {
                            store.openNoteEditorForPendingUndo()
                        },
                        onUndo: {
                            store.undoLastMaintenanceReset()
                        }
                    )
                    .padding(.horizontal, theme.metrics.spacingLg)
                    .padding(.bottom, theme.metrics.touchHudPrimary + theme.metrics.spacing2xl)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }
            }
            .sheet(isPresented: $store.bikeGarage.isAddComponentSheetPresented) {
                GarageAddComponentSheetView(store: store)
            }
            .sheet(isPresented: $store.bikeGarage.isHistorySheetPresented) {
                GarageMaintenanceHistorySheetView(store: store)
            }
            .sheet(
                item: $store.bikeGarage.editingHistoryEntryForNote,
                onDismiss: {
                    store.resumeSmartGarageUndoTimerIfNeeded()
                }
            ) { entry in
                GarageHistoryNoteEditSheetView(store: store, entry: entry, isPresentedAsSheet: true)
            }
            .onAppear {
                store.refreshSelectedBikeSmartGarage()
                #if DEBUG
                if store.bikeGarage.scrollToMaintenanceOnAppear {
                    store.bikeGarage.scrollToMaintenanceOnAppear = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
                        withAnimation(TvMotion.resolvedEaseOut(TvMotion.tabSwitch, reduceMotion: reduceMotion)) {
                            scrollProxy.scrollTo("garage-hero-stage", anchor: .top)
                        }
                    }
                }
                #endif
            }
        }
    }

    private func maintenanceWearRow(
        id: String,
        icon: TvIcon,
        title: String,
        subtitle: String,
        remainingPercent: Int,
        severity: MaintenanceResourceStatus,
        actionTitle: String,
        isFocused: Bool,
        sizing: TraVerseUiLayoutMetrics,
        onAction: @escaping () -> Void
    ) -> some View {
        let clampedPercent = max(0, min(100, remainingPercent))
        let isOverdue = clampedPercent == 0 || severity == .overdue
        let wearColor: Color = {
            if isOverdue || clampedPercent <= 15 { return theme.colors.statusDanger }
            if clampedPercent <= 40 || severity == .dueSoon { return theme.colors.statusWarn }
            return theme.colors.statusOk
        }()
        let wearTint: Color = {
            if isOverdue || clampedPercent <= 15 { return theme.colors.statusDangerSoft }
            if clampedPercent <= 40 || severity == .dueSoon { return theme.colors.statusWarnSoft }
            return theme.colors.statusOkSoft
        }()
        let remainingFraction = Double(clampedPercent) / 100.0
        let actionShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)

        return HStack(alignment: .center, spacing: 0) {
            if isOverdue {
                Capsule()
                    .fill(theme.colors.statusDanger)
                    .frame(width: theme.metrics.spacingXs, height: theme.metrics.touchMin)
                    .padding(.leading, theme.metrics.spacingSm + sizing.borderStrong)
            }

            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                    TvIconView(icon, size: theme.metrics.spacingLg, color: wearColor, weight: .medium)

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

                        Text(subtitle)
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(isOverdue ? theme.colors.statusDanger : theme.colors.inkSecondary)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)

                    Button(action: onAction) {
                        Text(actionTitle)
                            .tvTextStyle(theme.typography.captionMetric)
                            .fontWeight(.semibold)
                            .foregroundStyle(isOverdue ? theme.colors.accentPrimary : theme.colors.inkPrimary)
                            .padding(.horizontal, theme.metrics.spacingMd)
                            .frame(minHeight: theme.metrics.touchMin)
                            .background(
                                isOverdue ? theme.colors.accentPrimarySoft : theme.colors.surfaceSunken,
                                in: actionShape
                            )
                    }
                    .buttonStyle(.plain)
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
        .id(id)
    }
}

// MARK: - Edit / Add Bike View (Fixes P1-3 initialChainKm & initialPadsKm Persistence)

public struct GarageEditBikeView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    @State private var draftBikeName = ""
    @State private var draftProfile: BikeValhallaProfile = .lightGravel
    @State private var draftChainLimitText = "300"
    @State private var draftPadsLimitText = "1500"
    @State private var draftInitialChainKmText = "0"
    @State private var draftInitialPadsKmText = "0"
    @State private var draftIsDefault = true
    @State private var initializedForKey = ""

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    private var isEditing: Bool {
        !store.bikeGarage.editingBikeIsCreating && (store.bikeGarage.editingBikeId != nil || store.bikeGarage.bikeCount > 0)
    }

    private var editingBikeId: String? {
        store.bikeGarage.editingBikeIsCreating ? nil : (store.bikeGarage.editingBikeId ?? store.bikeGarage.selectedBikeId)
    }

    public var body: some View {
        let fieldShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let segmentShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)

        TraVerseScrollableColumn {
            TraVerseNavigationBackBar(
                parentLabel: store.backParentTitle,
                title: isEditing ? "Редактировать байк" : "Новый велосипед",
                trailingActionTitle: "Готово",
                onTrailingAction: { commitSave() },
                onBack: {
                    store.clearGarageBikeEditDraft()
                    store.navigateBack()
                }
            )

            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text("Название")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)

                TextField("Например: Canyon Grail CF SL 7", text: $draftBikeName)
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .frame(minHeight: theme.metrics.touchMin)
                    .background(theme.colors.surfaceCard, in: fieldShape)
            }

            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text("Профиль маршрутов")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)

                HStack(spacing: theme.metrics.spacingXs) {
                    ForEach([BikeValhallaProfile.lightGravel, .road, .city, .mtb]) { profile in
                        let isSelected = draftProfile == profile
                        let label: String = {
                            switch profile {
                            case .lightGravel: return "Гравел"
                            case .road: return "Шоссе"
                            case .city: return "Город"
                            case .mtb: return "MTB"
                            }
                        }()
                        Button {
                            TvHaptics.trigger(.selection)
                            draftProfile = profile
                        } label: {
                            Text(label)
                                .tvTextStyle(theme.typography.bodySecondary)
                                .fontWeight(isSelected ? .semibold : .regular)
                                .foregroundStyle(isSelected ? theme.colors.inkPrimary : theme.colors.inkSecondary)
                                .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                                .background(isSelected ? theme.colors.surfaceCard : Color.clear, in: segmentShape)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(theme.metrics.spacingXs)
                .background(theme.colors.surfaceElevated, in: RoundedRectangle(cornerRadius: theme.metrics.radiusMd + theme.metrics.spacingXs, style: .continuous))
            }

            // Chain: preset limits (300 / 500 км) + initialChainKm (in BOTH Add & Edit!)
            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("Цепь")
                    .tvTextStyle(theme.typography.sectionTitle)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .padding(.top, theme.metrics.spacingSm)

                presetRow(
                    label: "Ресурс до смазки",
                    presets: [300, 500],
                    text: $draftChainLimitText,
                    shape: fieldShape
                )

                numericFieldRow(
                    label: "Начальный пробег цепи",
                    text: $draftInitialChainKmText,
                    unit: "км",
                    shape: fieldShape
                )
            }

            // Brake Pads: preset limits (1 500 / 2 500 км) + initialPadsKm (in BOTH Add & Edit!)
            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("Тормозные колодки")
                    .tvTextStyle(theme.typography.sectionTitle)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .padding(.top, theme.metrics.spacingSm)

                presetRow(
                    label: "Ресурс колодок",
                    presets: [1500, 2500],
                    text: $draftPadsLimitText,
                    shape: fieldShape
                )

                numericFieldRow(
                    label: "Начальный пробег колодок",
                    text: $draftInitialPadsKmText,
                    unit: "км",
                    shape: fieldShape
                )
            }

            HStack {
                Text("Основной велосипед")
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .foregroundStyle(theme.colors.inkPrimary)
                Spacer(minLength: theme.metrics.spacingSm)
                Toggle("", isOn: $draftIsDefault)
                    .labelsHidden()
                    .tint(theme.colors.accentPrimary)
            }
            .padding(.horizontal, theme.metrics.spacingMd)
            .frame(minHeight: theme.metrics.touchHudSecondary)
            .background(theme.colors.surfaceCard, in: fieldShape)

            if let errorMessage = store.bikeGarage.errorMessage {
                TvToast(message: errorMessage, tone: .error)
            }

            TvPrimaryButton(
                title: isEditing ? "Сохранить изменения" : "Добавить в Гараж",
                state: draftBikeName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? .disabled : .default
            ) {
                commitSave()
            }

            if isEditing, let bikeId = editingBikeId {
                Button {
                    if store.deleteGarageBike(id: bikeId) {
                        store.navigateBack()
                    }
                } label: {
                    Text("Удалить велосипед")
                        .tvTextStyle(theme.typography.buttonLabel)
                        .foregroundStyle(theme.colors.accentTimerRed)
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                }
                .buttonStyle(.plain)
            }
        }
        .onAppear {
            syncDraftIfNeeded()
        }
        .onDisappear {
            store.clearGarageBikeEditDraft()
        }
    }

    private func presetRow(
        label: String,
        presets: [Int],
        text: Binding<String>,
        shape: RoundedRectangle
    ) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
            HStack(spacing: theme.metrics.spacingSm) {
                Text(label)
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)
                Spacer()
                ForEach(presets, id: \.self) { value in
                    let isSelected = Int(text.wrappedValue.trimmingCharacters(in: .whitespacesAndNewlines)) == value
                    Button {
                        TvHaptics.trigger(.selection)
                        text.wrappedValue = "\(value)"
                    } label: {
                        Text("\(TraVerseUiStore.formatGroupedInt(value)) км")
                            .tvTextStyle(theme.typography.captionMetric)
                            .fontWeight(isSelected ? .semibold : .regular)
                            .foregroundStyle(isSelected ? theme.colors.inkOnAccent : theme.colors.inkPrimary)
                            .padding(.horizontal, theme.metrics.spacingSm)
                            .padding(.vertical, theme.metrics.spacingXs)
                            .background(isSelected ? theme.colors.accentPrimary : theme.colors.surfaceElevated, in: RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
            }

            HStack(spacing: theme.metrics.spacingSm) {
                TextField("0", text: text)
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
            .background(theme.colors.surfaceCard, in: shape)
        }
    }

    private func numericFieldRow(
        label: String,
        text: Binding<String>,
        unit: String,
        shape: RoundedRectangle
    ) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
            Text(label)
                .tvTextStyle(theme.typography.bodySecondary)
                .foregroundStyle(theme.colors.inkSecondary)

            HStack(spacing: theme.metrics.spacingSm) {
                TextField("0", text: text)
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .foregroundStyle(theme.colors.inkPrimary)
                    #if canImport(UIKit)
                    .keyboardType(.numberPad)
                    #endif
                Text(unit)
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)
            }
            .padding(.horizontal, theme.metrics.spacingMd)
            .frame(minHeight: theme.metrics.touchMin)
            .background(theme.colors.surfaceCard, in: shape)
        }
    }

    private func syncDraftIfNeeded() {
        let key = "\(store.bikeGarage.editingBikeIsCreating)-\(editingBikeId ?? "new")"
        guard initializedForKey != key else { return }
        initializedForKey = key
        if isEditing {
            let currentItem = store.bikeGarage.bikes.first(where: { $0.id == editingBikeId })
            draftBikeName = currentItem?.bike.name ?? store.bikeGarage.bikeName
            draftProfile = currentItem?.bike.valhallaProfile ?? store.bikeGarage.valhallaProfile
            draftChainLimitText = "\(Int((currentItem?.bike.chainKmLimit ?? Double(store.bikeGarage.chainKmLimit)).rounded()))"
            draftPadsLimitText = "\(Int((currentItem?.bike.padsKmLimit ?? Double(store.bikeGarage.padsKmLimit)).rounded()))"
            draftInitialChainKmText = "\(currentItem?.chainKmCurrent ?? store.bikeGarage.chainKmCurrent)"
            draftInitialPadsKmText = "\(currentItem?.padsKmCurrent ?? store.bikeGarage.padsKmCurrent)"
            draftIsDefault = currentItem?.bike.isDefault ?? (store.bikeGarage.bikeCount <= 1)
        } else {
            draftBikeName = ""
            draftProfile = .lightGravel
            draftChainLimitText = "300"
            draftPadsLimitText = "1500"
            draftInitialChainKmText = "0"
            draftInitialPadsKmText = "0"
            draftIsDefault = (store.bikeGarage.bikeCount == 0)
        }
    }

    private func commitSave() {
        let parsedChainLimit = Double(draftChainLimitText.trimmingCharacters(in: .whitespacesAndNewlines))
        let parsedPadsLimit = Double(draftPadsLimitText.trimmingCharacters(in: .whitespacesAndNewlines))
        let parsedInitialChainKm = Int(draftInitialChainKmText.trimmingCharacters(in: .whitespacesAndNewlines))
        let parsedInitialPadsKm = Int(draftInitialPadsKmText.trimmingCharacters(in: .whitespacesAndNewlines))

        let saved = store.saveGarageBike(
            id: editingBikeId,
            name: draftBikeName,
            profile: draftProfile,
            isDefault: draftIsDefault,
            chainKmLimit: parsedChainLimit,
            padsKmLimit: parsedPadsLimit,
            currentChainKm: parsedInitialChainKm,
            initialPadsKm: parsedInitialPadsKm
        )
        if saved {
            store.navigateBack()
        }
    }
}

// MARK: - Clean Backup Screen (Zero main.sqlite / SHA-256 Jargon)

public struct SettingsBackupManualZipView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore
    @State private var isRestoreImporterPresented = false

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        TraVerseScrollableColumn {
            TraVerseNavigationBackBar(
                parentLabel: store.backParentTitle,
                title: "Резервная копия",
                onBack: { store.navigateBack() }
            )

            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("Все поездки, открытая карта и гараж в одном файле")
                    .tvTextStyle(theme.typography.titleScreen)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)

                Text("Сохраните архив на устройство или в «Файлы», чтобы перенести данные на новый iPhone. Данные из Apple Health синхронизируются отдельно на новом телефоне.")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }

            VStack(spacing: 0) {
                backupSummaryRow(label: "Поездки", value: "\(store.manualBackup.rideCount)", sizing: sizing, showDivider: true)
                backupSummaryRow(label: "Открытые участки", value: TraVerseUiStore.formatGroupedInt(store.manualBackup.unlockedHexCount), sizing: sizing, showDivider: true)
                backupSummaryRow(label: "Велосипеды", value: "\(store.manualBackup.bikeCount)", sizing: sizing, showDivider: false)
            }
            .background(theme.colors.surfaceCard, in: cardShape)

            if let errorMessage = store.manualBackup.errorMessage {
                TvToast(message: errorMessage, tone: .error)
            } else if store.manualBackup.lastExportedArchiveURL != nil {
                TvToast(message: "Резервная копия (.zip) готова к сохранению", tone: .success, showIcon: false)
            }

            TraVerseAccentPrimaryButton(
                title: store.manualBackup.isExporting ? "Создаём копию…" : "Сохранить копию (.zip)",
                isLoading: store.manualBackup.isExporting
            ) {
                Task {
                    await store.exportManualAtlasZip()
                }
            }

            if let archive = store.manualBackup.lastExportedArchiveURL {
                let shaURL = archive.appendingPathExtension("sha256")
                let shareItems = FileManager.default.fileExists(atPath: shaURL.path) ? [archive, shaURL] : [archive]
                ShareLink("Поделиться файлом копии", items: shareItems)
            }

            TvSecondaryButton(
                title: store.manualBackup.isRestoring ? "Восстанавливаем…" : "Восстановить из копии",
                state: store.manualBackup.isRestoring ? .disabled : .default
            ) {
                isRestoreImporterPresented = true
            }
        }
        .fileImporter(
            isPresented: $isRestoreImporterPresented,
            allowedContentTypes: [.zip, .data],
            allowsMultipleSelection: true
        ) { result in
            switch result {
            case .success(let urls):
                guard let url = urls.first(where: { $0.pathExtension.lowercased() == "zip" }) else { return }
                Task {
                    await SecurityScopedFileAccess.withSecurityScopedAccess(to: urls) { _ in
                        await store.restoreManualAtlasZip(from: url)
                    }
                }
            case .failure:
                store.manualBackup.errorMessage = "Не удалось выбрать файл резервной копии."
            }
        }
    }

    private func backupSummaryRow(
        label: String,
        value: String,
        sizing: TraVerseUiLayoutMetrics,
        showDivider: Bool
    ) -> some View {
        VStack(spacing: 0) {
            HStack {
                Text(label)
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .foregroundStyle(theme.colors.inkPrimary)
                Spacer()
                Text(value)
                    .tvTextStyle(theme.typography.metricInline)
                    .foregroundStyle(theme.colors.inkSecondary)
            }
            .padding(.horizontal, theme.metrics.spacingLg)
            .frame(minHeight: theme.metrics.touchMin)

            if showDivider {
                Rectangle()
                    .fill(theme.colors.borderSeparator)
                    .frame(height: sizing.hairline)
                    .padding(.leading, theme.metrics.spacingLg)
            }
        }
    }
}
