import SwiftUI
import TraVerseDesignSystem
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#elseif canImport(ImageIO)
import ImageIO
#endif

public struct DataHubView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore
    @State private var isImportFilePickerPresented = false
    @State private var isRestoreBackupPickerPresented = false

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let chipShape = RoundedRectangle(cornerRadius: theme.metrics.radiusSm, style: .continuous)
        let metricShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let progressPct = Int((store.bulkImport.progressFraction * 100.0).rounded())

        TraVerseScrollableColumn {
            Text("Данные")
                .tvTextStyle(theme.typography.headingH1)
                .foregroundStyle(theme.colors.inkPrimary)

            // Card 0: Ride History Ledger (v1.2-D SQLite summaries without track_json)
            RideHistoryLedgerSection(store: store)

            // Card 1: Territory Island & 4 Achievement Pillars Dashboard (v1.1-C, Apple 5.1.3 HealthKit-free)
            territoryDashboardCard(cardShape: cardShape, chipShape: chipShape, metricShape: metricShape, sizing: sizing)

            // Card 1: Activity Import (FIT / GPX / TCX / ZIP + Apple Health on iOS)
            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                HStack(spacing: theme.metrics.spacingSm) {
                    TvIconView(.refresh, size: theme.metrics.spacingLg, color: theme.colors.accentCorridor)
                    Text("Импорт треков")
                        .tvTextStyle(theme.typography.headingH2)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Spacer(minLength: theme.metrics.spacingSm)
                    if store.bulkImport.phase != .idle {
                        Text("\(progressPct)%")
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(theme.colors.accentCorridor)
                    }
                }

                Text("Раскройте уже пройденные улицы из прошлых поездок. Дедупликация 60% H3 защитит от дублей.")
                    .tvTextStyle(theme.typography.bodyRegular)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)

                HStack(spacing: theme.metrics.spacingXs) {
                    ForEach(["FIT", "GPX", "TCX", "ZIP"], id: \.self) { ext in
                        Text(ext)
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(theme.colors.inkSecondary)
                            .padding(.horizontal, theme.metrics.spacingSm)
                            .padding(.vertical, theme.metrics.spacingXs)
                            .background(theme.colors.surfaceAtlasCard, in: chipShape)
                            .overlay(chipShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
                    }
                }

                if store.bulkImport.phase != .idle {
                    TvDownloadRowCard(
                        title: store.bulkImport.archiveName.isEmpty ? "Архив треков" : store.bulkImport.archiveName,
                        subtitle: "\(store.bulkImport.processedCount) из \(store.bulkImport.totalCount) поездок · +\(store.bulkImport.unlockedHexCount) H3",
                        actionLabel: "\(progressPct)%",
                        state: store.bulkImport.phase == .completed ? .installed : (store.bulkImport.phase == .cancelled ? .offlineError : .downloading),
                        progress: store.bulkImport.progressFraction
                    )
                }

                if let errorMessage = store.bulkImport.errorMessage {
                    TvToast(message: errorMessage, tone: .error)
                }

                if let hkError = store.healthKitOnboarding.errorMessage {
                    TvToast(message: hkError, tone: .error)
                } else if let hkStatus = store.healthKitOnboarding.statusMessage {
                    TvToast(message: hkStatus, tone: .success)
                }

                TvPrimaryButton(
                    title: "ВЫБРАТЬ ФАЙЛЫ ТРЕКОВ",
                    state: store.bulkImport.phase == .running ? .loading : .default
                ) {
                    isImportFilePickerPresented = true
                }

                TvSecondaryButton(
                    title: store.healthKitOnboarding.isImporting
                        ? "ЧИТАЕМ APPLE HEALTH…"
                        : "Импорт из Apple Health (iOS)",
                    state: store.healthKitOnboarding.isImporting ? .disabled : .default
                ) {
                    Task {
                        await store.requestHealthKitImport()
                    }
                }

                Button {
                    store.navigate(to: .importLocalBulkZip)
                } label: {
                    HStack {
                        Text("Подробнее об импорте и гайд Bulk ZIP")
                            .tvTextStyle(theme.typography.bodyCaption)
                            .foregroundStyle(theme.colors.accentCorridor)
                        Spacer(minLength: theme.metrics.spacingSm)
                        Text("›")
                            .tvTextStyle(theme.typography.bodyMedium)
                            .foregroundStyle(theme.colors.inkMuted)
                    }
                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                }
                .buttonStyle(.plain)
            }
            .padding(theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceAtlasDock, in: cardShape)
            .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))

            // Card 2: Local Atlas Backup (.zip + SHA-256, Apple 5.1.3 hk.sqlite exclusion)
            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                HStack(spacing: theme.metrics.spacingSm) {
                    TvIconView(.layers, size: theme.metrics.spacingLg, color: theme.colors.inkPrimary)
                    Text("Локальный бэкап Атласа (.zip)")
                        .tvTextStyle(theme.typography.headingH2)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)
                }

                HStack(spacing: theme.metrics.spacingSm) {
                    dataSummaryTile(
                        value: "\(store.manualBackup.rideCount)",
                        label: "ЗАЕЗДОВ",
                        shape: metricShape,
                        sizing: sizing
                    )
                    dataSummaryTile(
                        value: TraVerseUiStore.formatGroupedInt(store.manualBackup.unlockedHexCount),
                        label: "ГЕКСОВ H3",
                        shape: metricShape,
                        sizing: sizing
                    )
                    dataSummaryTile(
                        value: "\(store.manualBackup.bikeCount)",
                        label: "БАЙКОВ",
                        shape: metricShape,
                        sizing: sizing
                    )
                }

                // INVARIANT: Apple 5.1.3(i) — hk.sqlite is physically excluded from manual .zip backups.
                Text("Полный архив SQLite + проверка SHA-256. Данные Apple HealthKit (hk.sqlite) не включаются (Apple 5.1.3).")
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)

                if let errorMessage = store.manualBackup.errorMessage {
                    TvToast(message: errorMessage, tone: .error)
                } else if store.manualBackup.lastExportedArchiveURL != nil {
                    TvToast(message: store.manualBackup.checksumVerifiedMessage, tone: .success, showIcon: false)
                }

                HStack(spacing: theme.metrics.spacingSm) {
                    TvSecondaryButton(
                        title: store.manualBackup.isExporting ? "ЭКСПОРТ…" : "Экспорт .zip",
                        state: store.manualBackup.isExporting ? .disabled : .default
                    ) {
                        Task {
                            await store.exportManualAtlasZip()
                        }
                    }

                    TvSecondaryButton(
                        title: store.manualBackup.isRestoring ? "ЧТЕНИЕ…" : "Восстановить",
                        state: store.manualBackup.isRestoring ? .disabled : .default
                    ) {
                        isRestoreBackupPickerPresented = true
                    }
                }

                if let archive = store.manualBackup.lastExportedArchiveURL {
                    ShareLink("Сохранить архив и SHA-256", items: [archive, archive.appendingPathExtension("sha256")])
                }

                Button {
                    store.navigate(to: .settingsBackupManualZip)
                } label: {
                    HStack {
                        Text("Подробнее о бэкапе и проверке SHA-256")
                            .tvTextStyle(theme.typography.bodyCaption)
                            .foregroundStyle(theme.colors.accentCorridor)
                        Spacer(minLength: theme.metrics.spacingSm)
                        Text("›")
                            .tvTextStyle(theme.typography.bodyMedium)
                            .foregroundStyle(theme.colors.inkMuted)
                    }
                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                }
                .buttonStyle(.plain)
            }
            .padding(theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceAtlasDock, in: cardShape)
            .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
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
                store.bulkImport.errorMessage = "Не удалось открыть выбранный файл трека."
            }
        }
        .fileImporter(
            isPresented: $isRestoreBackupPickerPresented,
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
                store.manualBackup.errorMessage = "Не удалось выбрать .zip архив для восстановления."
            }
        }
    }

    private func dataSummaryTile(
        value: String,
        label: String,
        shape: RoundedRectangle,
        sizing: TraVerseUiLayoutMetrics
    ) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
            Text(value)
                .tvTextStyle(theme.typography.headingH2)
                .foregroundStyle(theme.colors.inkPrimary)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
            Text(label)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkMuted)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        }
        .padding(theme.metrics.spacingMd)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceAtlasCard, in: shape)
        .overlay(shape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
    }

    private func territoryDashboardCard(
        cardShape: RoundedRectangle,
        chipShape: RoundedRectangle,
        metricShape: RoundedRectangle,
        sizing: TraVerseUiLayoutMetrics
    ) -> some View {
        let dash = store.territoryDashboard
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        return VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            TvInverseHeaderPill(
                title: "ОСТРОВ TERRITORY · H3 BFS",
                value: "\(dash.masteryPercentInt)% · \(dash.regionName.uppercased())"
            )

            // Active region exploration & 25/50/75/90% milestones
            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                HStack(spacing: theme.metrics.spacingSm) {
                    Text(dash.nextMilestoneText)
                        .tvTextStyle(theme.typography.bodyMedium)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                    Spacer(minLength: theme.metrics.spacingSm)
                    Text("\(TraVerseUiStore.formatGroupedInt(dash.shareableHexCount)) H3")
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.accentCorridor)
                }

                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule()
                            .fill(theme.colors.surfaceAtlasCard)
                        Capsule()
                            .fill(theme.colors.accentAmber)
                            .frame(width: max(0, geo.size.width * CGFloat(dash.masteryProgressFraction)))
                    }
                }
                .frame(height: theme.metrics.spacingSm)

                HStack(spacing: theme.metrics.spacingXs) {
                    ForEach(TerritoryMilestoneEvaluator.regionMasteryPercentThresholds, id: \.self) { threshold in
                        let reached = dash.masteryPercentInt >= threshold
                        Text("\(threshold)%")
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(reached ? theme.colors.accentAmber : theme.colors.inkMuted)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, theme.metrics.spacingXs)
                            .background(reached ? theme.colors.surfaceInversePill : theme.colors.surfaceAtlasCard, in: chipShape)
                            .overlay(
                                chipShape.strokeBorder(
                                    reached ? theme.colors.accentAmber : theme.colors.borderAtlasSubtle,
                                    lineWidth: sizing.hairline
                                )
                            )
                    }
                }
            }

            // Largest connected Territory Island stat
            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                TvLeaderRow(
                    label: "ОСТРОВ TERRITORY",
                    value: "\(TraVerseUiStore.formatGroupedInt(dash.largestIslandCount)) ГЕКСОВ",
                    accent: .amber
                )
                TvLeaderRow(
                    label: "ОСТРОВОВ · ДОСТИЖЕНИЯ",
                    value: "\(dash.totalIslandCount) ОСТР. · \(dash.unlockedAchievementsCount)/\(dash.totalAchievementsCount)",
                    accent: .cobalt
                )
            }
            .padding(theme.metrics.spacingMd)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceAtlasCard, in: metricShape)
            .overlay(metricShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))

            // 4 Achievement Pillars
            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("4 СТОЛПА ДОСТИЖЕНИЙ")
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.inkMuted)

                let pairs: [[TerritoryAchievementPillarSnapshot]] = stride(from: 0, to: dash.pillars.count, by: 2).map { idx in
                    Array(dash.pillars[idx..<min(idx + 2, dash.pillars.count)])
                }
                ForEach(Array(pairs.enumerated()), id: \.offset) { _, row in
                    HStack(spacing: theme.metrics.spacingSm) {
                        ForEach(row) { pillar in
                            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                                HStack(spacing: theme.metrics.spacingXs) {
                                    Text(pillar.titleRu)
                                        .tvTextStyle(theme.typography.bodyCaption)
                                        .fontWeight(.semibold)
                                        .foregroundStyle(theme.colors.inkPrimary)
                                        .lineLimit(1)
                                        .minimumScaleFactor(0.75)
                                    Spacer(minLength: theme.metrics.spacingXs)
                                    Text(pillar.badgeSummary)
                                        .tvTextStyle(theme.typography.monoCapsule)
                                        .foregroundStyle(pillar.unlockedCount > 0 ? theme.colors.accentAmber : theme.colors.inkMuted)
                                }
                                Text(pillar.progressLabel)
                                    .tvTextStyle(theme.typography.monoCapsule)
                                    .foregroundStyle(theme.colors.inkSecondary)
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.75)

                                GeometryReader { geo in
                                    ZStack(alignment: .leading) {
                                        pillShape.fill(theme.colors.surfaceBase)
                                        pillShape
                                            .fill(pillar.unlockedCount > 0 ? theme.colors.accentAmber : theme.colors.accentCorridor)
                                            .frame(width: max(0, geo.size.width * CGFloat(pillar.progressFraction)))
                                    }
                                }
                                .frame(height: theme.metrics.spacingXs)
                            }
                            .padding(theme.metrics.spacingSm)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(theme.colors.surfaceAtlasCard, in: metricShape)
                            .overlay(metricShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
                        }
                    }
                }
            }

            TvPrimaryButton(title: "ОТКРЫТКА ВЕХИ 9:16") {
                store.openMilestonePostcard()
            }
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceAtlasDock, in: cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
    }
}

private struct MilestonePostcardShareItem: Identifiable {
    let id = UUID()
    let fileURL: URL
}

#if canImport(UIKit)
private struct MilestonePostcardActivityShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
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
            let gridColor = theme.colors.borderSubtle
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
                    context.fill(circle, with: .color(theme.colors.accentCorridor.opacity(0.20)))
                    context.stroke(
                        circle,
                        with: .color(theme.colors.borderFocus),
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
                context.fill(hexPath, with: .color(theme.colors.accentCorridor.opacity(0.45)))
            }
            for dot in spec.dots where dot.isLargestIsland {
                let hexPath = Self.hexPath(cx: w * CGFloat(dot.normalizedX), cy: h * CGFloat(dot.normalizedY), radius: baseRadius * 1.1)
                let fill = dot.isFrontier ? theme.colors.accentAmber.opacity(0.85) : theme.colors.accentCorridor.opacity(0.78)
                let stroke = dot.isFrontier ? theme.colors.accentAmber : theme.colors.inkInverse
                context.fill(hexPath, with: .color(fill))
                context.stroke(hexPath, with: .color(stroke), lineWidth: dot.isFrontier ? 2.5 : 1.2)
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
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let chipShape = RoundedRectangle(cornerRadius: theme.metrics.radiusSm, style: .continuous)

        VStack(spacing: theme.metrics.spacingMd) {
            TvInverseHeaderPill(title: "TRAVERSE · ВЕХА АТЛАСА", value: spec.headerBadgeText)

            VStack(spacing: 0) {
                ZStack(alignment: .bottom) {
                    MilestoneHexConstellationCanvas(theme: theme, spec: spec)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(theme.colors.surfaceCard)
                        .overlay(alignment: .topLeading) {
                            Text(spec.achievementBadgeText)
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkInverse)
                                .padding(.horizontal, theme.metrics.spacingMd)
                                .padding(.vertical, theme.metrics.spacingXs)
                                .background(theme.colors.surfaceInversePill, in: pillShape)
                                .padding(theme.metrics.spacingMd)
                        }
                        .overlay(alignment: .bottomLeading) {
                            if spec.showPrivacyZoneChip {
                                Text("PRIVACY ZONE")
                                    .tvTextStyle(theme.typography.monoCapsule)
                                    .foregroundStyle(theme.colors.inkOnAccent)
                                    .padding(.horizontal, theme.metrics.spacingSm)
                                    .padding(.vertical, theme.metrics.spacingXs)
                                    .background(theme.colors.borderFocus, in: chipShape)
                                    .padding(.leading, theme.metrics.spacingMd)
                                    .padding(.bottom, theme.metrics.touchHudPrimary + theme.metrics.spacingMd)
                            }
                        }

                    TvOverlayBadge(
                        leadingText: spec.privacyBadgeText,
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
                    Text(spec.islandStatText)
                        .tvTextStyle(theme.typography.displayHero)
                        .foregroundStyle(theme.colors.accentAmber)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)

                    Text(spec.headlineText)
                        .tvTextStyle(theme.typography.headingH2)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)

                    HStack(spacing: theme.metrics.spacingSm) {
                        Text(spec.unlockedHexesText)
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(theme.colors.accentCorridor)
                        Spacer(minLength: theme.metrics.spacingSm)
                        Text("H3 RES 10 ATLAS")
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(theme.colors.inkMuted)
                    }

                    Text("TRAVERSE · TRAVERSE-BIKE.PAGES.DEV")
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.inkSecondary)

                    Text(spec.privacySummaryText)
                        .tvTextStyle(theme.typography.bodyCaption)
                        .foregroundStyle(theme.colors.inkMuted)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.surfaceDock)
            }
            .clipShape(cardShape)
            .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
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

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let chipShape = RoundedRectangle(cornerRadius: theme.metrics.radiusSm, style: .continuous)
        let spec = store.milestonePostcardSpec ?? TerritoryMilestoneEvaluator.buildMilestonePostcardSpec(
            dashboard: store.territoryDashboard,
            shareableHexIds: store.onShareableUnlockedHexIds?() ?? [],
            activePrivacyZones: store.onActivePrivacyZones?() ?? [],
            hexCenterResolver: store.onResolveH3Center ?? { _ in nil },
            neighborsOf: store.onResolveH3Neighbors ?? { [$0] }
        )

        TraVerseScrollableColumn {
            TraVerseNavigationBackBar(
                parentLabel: "Данные",
                title: "Открытка вехи 9:16",
                trailingBadge: store.isDevProUnlockActive ? "DEV PRO" : nil,
                onBack: { store.navigateBack() }
            )

            TvInverseHeaderPill(title: "TRAVERSE · ВЕХА АТЛАСА", value: spec.headerBadgeText)

            VStack(spacing: 0) {
                ZStack(alignment: .bottom) {
                    MilestoneHexConstellationCanvas(theme: theme, spec: spec)
                        .frame(maxWidth: .infinity, minHeight: sizing.postcardMapHeight, maxHeight: sizing.postcardMapHeight)
                        .background(theme.colors.surfaceCard)
                        .overlay(alignment: .topLeading) {
                            Text(spec.achievementBadgeText)
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkInverse)
                                .padding(.horizontal, theme.metrics.spacingMd)
                                .padding(.vertical, theme.metrics.spacingXs)
                                .background(theme.colors.surfaceInversePill, in: pillShape)
                                .padding(theme.metrics.spacingMd)
                        }
                        .overlay(alignment: .bottomLeading) {
                            if spec.showPrivacyZoneChip {
                                Text("PRIVACY ZONE")
                                    .tvTextStyle(theme.typography.monoCapsule)
                                    .foregroundStyle(theme.colors.inkOnAccent)
                                    .padding(.horizontal, theme.metrics.spacingSm)
                                    .padding(.vertical, theme.metrics.spacingXs)
                                    .background(theme.colors.borderFocus, in: chipShape)
                                    .padding(.leading, theme.metrics.spacingMd)
                                    .padding(.bottom, theme.metrics.touchHudPrimary + theme.metrics.spacingMd)
                            }
                        }

                    TvOverlayBadge(
                        leadingText: spec.privacyBadgeText,
                        trailingText: spec.attributionText,
                        icon: .shield,
                        surfacePreference: store.surfaceGlassPreference,
                        overrideReduceTransparency: store.overrideReduceTransparency
                    )
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .padding(.bottom, theme.metrics.spacingMd)
                }

                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    Text(spec.islandStatText)
                        .tvTextStyle(theme.typography.displayHero)
                        .foregroundStyle(theme.colors.accentAmber)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)

                    Text(spec.headlineText)
                        .tvTextStyle(theme.typography.headingH2)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)

                    TvLeaderRow(
                        label: spec.unlockedHexesText,
                        value: "H3 RES 10",
                        accent: .cobalt
                    )

                    Text(spec.privacySummaryText)
                        .tvTextStyle(theme.typography.bodyCaption)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.surfaceDock)
            }
            .clipShape(cardShape)
            .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))

            if let errorMessage = store.milestoneShareErrorMessage {
                TvToast(message: errorMessage, tone: .error)
            } else if let statusMessage = store.milestoneShareStatusMessage {
                TvToast(message: statusMessage, tone: .success)
            }

            TvPrimaryButton(title: "ПОДЕЛИТЬСЯ") {
                if let pngURL = Self.renderMilestonePostcardPng(spec: spec, theme: theme) {
                    store.milestoneShareErrorMessage = nil
                    store.milestoneShareStatusMessage = "Открытка вехи 1080×1920 PNG готова к отправке"
                    shareItem = MilestonePostcardShareItem(fileURL: pngURL)
                } else {
                    store.milestoneShareErrorMessage = "Не удалось отрендерить PNG-открытку 9:16."
                }
            }

            TvSecondaryButton(title: "В ДАННЫЕ") {
                store.navigateBack()
            }
        }
        #if canImport(UIKit)
        .sheet(item: $shareItem) { item in
            MilestonePostcardActivityShareSheet(items: [item.fileURL])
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

        let fileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("traverse-milestone-9x16.png")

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

public struct SettingsHubView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let segmentShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let privacyValue: String = store.privacyZone.activeZoneCount > 0
            ? "\(store.privacyZone.zoneName) · \(store.privacyZone.formattedRadiusLower)"
            : "Не задана"
        let packValue: String = "\(store.atlasMap.activePackName) · \(store.atlasMap.activePackSizeLabel)"

        TraVerseScrollableColumn {
            HStack {
                Text("Настройки")
                    .tvTextStyle(theme.typography.headingH1)
                    .foregroundStyle(theme.colors.inkPrimary)
                Spacer(minLength: theme.metrics.spacingSm)
                if store.isDevProUnlockActive {
                    TraVerseDevProBadge()
                }
            }

            Text("КАРТА И ПРИВАТНОСТЬ")
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkMuted)

            VStack(spacing: 0) {
                settingsNavigationRow(
                    title: "Зоны приватности",
                    value: privacyValue,
                    valueAccent: store.privacyZone.activeZoneCount > 0 ? theme.colors.inkSecondary : theme.colors.hudMetricAccent
                ) {
                    store.navigate(to: .settingsPrivacyZoneEdit)
                }

                Rectangle()
                    .fill(theme.colors.borderAtlasSubtle)
                    .frame(height: sizing.hairline)

                settingsNavigationRow(
                    title: "Офлайн-паки регионов",
                    value: packValue,
                    valueAccent: theme.colors.accentCorridor
                ) {
                    store.navigate(to: .mapHomeOffline)
                }

                Rectangle()
                    .fill(theme.colors.borderAtlasSubtle)
                    .frame(height: sizing.hairline)

                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    HStack {
                        Text("Тема карты и UI")
                            .tvTextStyle(theme.typography.bodyMedium)
                            .foregroundStyle(theme.colors.inkPrimary)
                        Spacer(minLength: theme.metrics.spacingSm)
                        Text(store.themePreference.displayName)
                            .tvTextStyle(theme.typography.bodyCaption)
                            .foregroundStyle(theme.colors.inkSecondary)
                    }

                    HStack(spacing: theme.metrics.spacingXs) {
                        ForEach(TraVerseThemePreference.allCases) { pref in
                            let isSelected = store.themePreference == pref
                            Button {
                                store.setThemePreference(pref)
                            } label: {
                                Text(pref.displayName)
                                    .tvTextStyle(theme.typography.bodyCaption)
                                    .fontWeight(isSelected ? .semibold : .medium)
                                    .foregroundStyle(isSelected ? theme.colors.inkInverse : theme.colors.inkSecondary)
                                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                                    .background(
                                        isSelected ? theme.colors.surfaceInversePill : theme.colors.surfaceAtlasCard,
                                        in: segmentShape
                                    )
                                    .overlay(
                                        segmentShape.strokeBorder(
                                            isSelected ? theme.colors.borderStrong : theme.colors.borderAtlasSubtle,
                                            lineWidth: sizing.hairline
                                        )
                                    )
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Тема: \(pref.displayName)")
                            .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                        }
                    }
                }
                .padding(theme.metrics.spacingLg)
            }
            .background(theme.colors.surfaceAtlasDock, in: cardShape)
            .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))

            Text("APPLE HEALTH")
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkMuted)

            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                HStack(alignment: .center, spacing: theme.metrics.spacingMd) {
                    VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                        Text("Записывать поездки в Apple Health")
                            .tvTextStyle(theme.typography.bodyMedium)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .fixedSize(horizontal: false, vertical: true)
                        Text("Только живые GPS-заезды TraVerse · Импорт файлов никогда не выгружается")
                            .tvTextStyle(theme.typography.bodyCaption)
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
                    .tint(theme.colors.accentRecordGreen)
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
            .padding(theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceAtlasDock, in: cardShape)
            .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))

            // Ethical TraVerse Pro Banner Card
            Button {
                store.navigate(to: .paywallProOffer)
            } label: {
                HStack(spacing: theme.metrics.spacingMd) {
                    VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                        Text(
                            store.isDevProUnlockActive
                                ? "TRAVERSE PRO · DEV PRO АКТИВЕН"
                                : (store.effectiveHasProAccess ? "TRAVERSE PRO · АКТИВЕН" : "TRAVERSE PRO · 14 ДНЕЙ БЕСПЛАТНО")
                        )
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.accentAmber)

                        Text(
                            store.effectiveHasProAccess
                                ? "Все регионы, квесты и гараж открыты"
                                : "Безлимит квестов и байков"
                        )
                        .tvTextStyle(theme.typography.headingH2)
                        .foregroundStyle(theme.colors.inkInverse)
                        .fixedSize(horizontal: false, vertical: true)

                        Text("Офлайн-льгота 14 дней · без блокировки данных")
                            .tvTextStyle(theme.typography.bodyCaption)
                            .foregroundStyle(theme.colors.inkInverse.opacity(0.78))
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)

                    Text("›")
                        .tvTextStyle(theme.typography.headingH1)
                        .foregroundStyle(theme.colors.accentAmber)
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudPrimary, alignment: .leading)
                .background(theme.colors.surfaceInversePill, in: cardShape)
                .overlay(cardShape.strokeBorder(theme.colors.accentAmberBorder, lineWidth: sizing.borderMedium))
            }
            .buttonStyle(.plain)
            .accessibilityLabel("TraVerse Pro")

            Text("О ПРИЛОЖЕНИИ")
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkMuted)

            VStack(spacing: 0) {
                HStack {
                    Text("О TraVerse")
                        .tvTextStyle(theme.typography.bodyMedium)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Spacer(minLength: theme.metrics.spacingSm)
                    Text("v1.1 · Local-First")
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.inkMuted)
                }
                .padding(.horizontal, theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)

                Rectangle()
                    .fill(theme.colors.borderAtlasSubtle)
                    .frame(height: sizing.hairline)

                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    Text("Приватность и лицензии OSM")
                        .tvTextStyle(theme.typography.bodyMedium)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Text("Картографические данные © OpenStreetMap contributors (ODbL). Все треки и гексы H3 хранятся 100% локально.")
                        .tvTextStyle(theme.typography.bodyCaption)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                    TraVerseLegalLinksRow()
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .background(theme.colors.surfaceAtlasDock, in: cardShape)
            .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
        }
    }

    private func settingsNavigationRow(
        title: String,
        value: String,
        valueAccent: Color,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: theme.metrics.spacingSm) {
                Text(title)
                    .tvTextStyle(theme.typography.bodyMedium)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                Spacer(minLength: theme.metrics.spacingSm)
                Text(value)
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(valueAccent)
                    .lineLimit(1)
                Text("›")
                    .tvTextStyle(theme.typography.headingH2)
                    .foregroundStyle(theme.colors.inkMuted)
            }
            .padding(.horizontal, theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudSecondary)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(title): \(value)")
    }
}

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
                title: "Импорт треков",
                trailingBadge: store.isDevProUnlockActive ? "DEV PRO" : nil,
                onBack: { store.navigateBack() }
            )

            TvInverseHeaderPill(title: "ACTIVITY IMPORT · 100% ЛОКАЛЬНО", value: "CLEAN-ROOM C++")

            Text("Импорт треков и архивов")
                .tvTextStyle(theme.typography.headingH1)
                .foregroundStyle(theme.colors.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)

            Text("Потоковая распаковка .fit / .gpx / .tcx и Strava/Garmin Bulk ZIP прямо на устройстве — без сервера, без авторизации в Strava и без скрейпинга.")
                .tvTextStyle(theme.typography.bodyRegular)
                .foregroundStyle(theme.colors.inkSecondary)
                .fixedSize(horizontal: false, vertical: true)

            if store.bulkImport.phase == .idle {
                TvStatusBanner(
                    title: "ГОТОВ К ИМПОРТУ ТРЕКОВ",
                    message: "Выберите файлы .fit, .gpx, .tcx или архив .zip — распаковка, дедупликация и раскрытие гексов выполнятся на устройстве.",
                    tone: .info
                )
            } else {
                TvDownloadRowCard(
                    title: store.bulkImport.archiveName.isEmpty ? "Архив треков" : store.bulkImport.archiveName,
                    subtitle: "\(store.bulkImport.processedCount) из \(store.bulkImport.totalCount) поездок · activities.csv → Bike привязан",
                    actionLabel: "\(progressPct)%",
                    state: rowState,
                    progress: store.bulkImport.progressFraction
                )

                TvToast(
                    message: "Дедупликация: \(store.bulkImport.duplicateCount) дублей пропущено (H3 ≥ 60% match)",
                    tone: .info,
                    showIcon: false
                )

                TvLeaderRow(
                    label: "НОВЫХ ГЕКСОВ РАСКРЫТО",
                    value: "+\(Self.formatInt(store.bulkImport.unlockedHexCount)) H3",
                    accent: .cobalt
                )
                TvLeaderRow(label: "НАЙДЕН ВЕЛОСИПЕД", value: store.bulkImport.matchedBikeName)
                TvLeaderRow(
                    label: "КАРАНТИН АВТО-СЕГМЕНТОВ",
                    value: "\(store.bulkImport.quarantinedTrackCount) ТРЕКА НА ПРОВЕРКЕ",
                    accent: .amber
                )
                TvLeaderRow(label: "ХРАНЕНИЕ ТРЕКОВ (1 ГЦ)", value: store.bulkImport.storageFootprintLabel)
            }

            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text("ГАЙД BULK ZIP (STRAVA / GARMIN / WAHOO)")
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)

                Text("1. Запроси личный архив в настройках сервиса.\n2. Открой скачанный .zip через Share Sheet / Файлы.\n3. Можно свернуть — чекпоинт резюме сохранит прогресс.")
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceCard, in: cardShape)
            .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))

            if let errorMessage = store.bulkImport.errorMessage {
                TvToast(message: errorMessage, tone: .error)
            }

            TvPrimaryButton(title: "ВЫБРАТЬ .FIT / .GPX / .TCX / .ZIP") {
                isFileImporterPresented = true
            }

            TvSecondaryButton(title: "РУЧНОЙ .ZIP БЭКАП АТЛАСА") {
                store.navigate(to: .settingsBackupManualZip)
            }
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
                store.bulkImport.errorMessage = "Не удалось открыть выбранный файл трека."
            }
        }
    }

    private static func formatInt(_ value: Int) -> String {
        let formatter = NumberFormatter()
        formatter.numberStyle = .decimal
        formatter.groupingSeparator = " "
        return formatter.string(from: NSNumber(value: value)) ?? "\(value)"
    }
}

public struct SettingsPrivacyZoneEditView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let tierSuffix = store.effectiveHasProAccess ? (store.isDevProUnlockActive ? "DEV PRO" : "PRO") : "FREE"
        let tierBadge = "\(Self.formatZoneCount(store.privacyZone.activeZoneCount)) (\(tierSuffix))"

        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                TraVerseMapViewportBackdrop(
                    context: store.makeMapViewportContext(for: .privacyZoneEditor),
                    provider: store.mapViewportProvider,
                    onSelectCoordinate: store.privacyZone.isExistingZoneCenterLocked ? nil : { store.selectPrivacyZoneCenter($0) }
                )
                .frame(maxWidth: .infinity, minHeight: sizing.mapShortHeroHeight)
                .overlay(alignment: .top) {
                    TraVerseNavigationBackBar(
                        parentLabel: store.backParentTitle,
                        title: "Зоны приватности",
                        trailingActionTitle: store.privacyZone.activeZoneCount >= 1 ? "+ Зона" : nil,
                        onTrailingAction: store.privacyZone.activeZoneCount >= 1 ? { store.beginAddingNewPrivacyZone() } : nil,
                        onBack: { store.navigateBack() }
                    )
                    .padding(.horizontal, theme.metrics.safeAreaSide)
                    .padding(.top, theme.metrics.spacingMd)
                }
                Spacer(minLength: 0)
            }

            TvTactileDock(
                showGrabHandle: false,
                surfacePreference: store.surfaceGlassPreference,
                overrideReduceTransparency: store.overrideReduceTransparency
            ) {
                VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                    TvInverseHeaderPill(title: "ЗАЩИТА АДРЕСА · JITTER", value: tierBadge)

                    Text("Зона «\(store.privacyZone.zoneName)» · Радиус \(store.privacyZone.formattedRadiusLower)")
                        .tvTextStyle(theme.typography.headingH1)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)

                    Text("Центр круга смещён случайно (persisted jitter), а при каждом экспорте .gpx и открытке добавляется сдвиг 50–150 м и разрыв <trkseg>.")
                        .tvTextStyle(theme.typography.bodyRegular)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)

                    // INVARIANT: SECURITY.md / ADR-006 — Never display raw latitude/longitude coordinates in UI prompts.
                    if store.privacyZone.isExistingZoneCenterLocked {
                        TvToast(
                            message: "Центр зоны зафиксирован (persisted jitter) · можно изменить радиус и сохранить",
                            tone: .info
                        )
                    } else if store.privacyZone.selectedCenter == nil {
                        TvToast(
                            message: "Тапните по карте выше, чтобы выбрать центр зоны «\(store.privacyZone.zoneName)»",
                            tone: .info
                        )
                    } else {
                        TvToast(
                            message: "Центр зоны выбран на карте · нажмите «Сохранить»",
                            tone: .success
                        )
                    }

                    TvTactileScrubber(
                        value: store.privacyZone.normalizedRadius,
                        valueLabel: store.privacyZone.formattedRadiusUpper,
                        accessibilityLabel: "Радиус Privacy Zone",
                        onValueChange: { store.updatePrivacyZoneRadius(normalizedValue: $0) }
                    )

                    TvLeaderRow(label: "ЛИЧНЫЙ АТЛАС НА ТЕЛЕФОНЕ", value: "ВИДНО НА 100%", accent: .cobalt)
                    TvLeaderRow(label: "ОТКРЫТКИ И ЭКСПОРТ .GPX", value: "АВТО-МАСКИРОВКА ВКЛ")

                    if let errorMessage = store.privacyZone.errorMessage {
                        TvToast(message: errorMessage, tone: .error)
                    } else if let statusMessage = store.privacyZone.statusMessage {
                        TvToast(message: statusMessage, tone: .success)
                    }

                    TvPrimaryButton(
                        title: "СОХРАНИТЬ PRIVACY ZONE",
                        state: store.privacyZone.isSaving ? .loading : .default
                    ) {
                        store.savePrivacyZone()
                    }
                }
            }
        }
        .background(theme.colors.surfaceBase)
    }

    private static func formatZoneCount(_ count: Int) -> String {
        let absCount = abs(count)
        let mod100 = absCount % 100
        let mod10 = absCount % 10
        if mod10 == 1 && mod100 != 11 {
            return "\(count) ЗОНА"
        }
        if (2...4).contains(mod10) && !(12...14).contains(mod100) {
            return "\(count) ЗОНЫ"
        }
        return "\(count) ЗОН"
    }
}

public struct GarageBikeDetailView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let padsPct = Int((store.bikeGarage.padsWearFraction * 100.0).rounded())
        let currentIsDefault = store.bikeGarage.bikes.first(where: { $0.id == store.bikeGarage.selectedBikeId })?.bike.isDefault ?? true

        TraVerseScrollableColumn {
            HStack(spacing: theme.metrics.spacingSm) {
                Text("Гараж")
                    .tvTextStyle(theme.typography.headingH1)
                    .foregroundStyle(theme.colors.inkPrimary)

                Spacer(minLength: theme.metrics.spacingSm)

                Button {
                    store.openCreateBikeScreen()
                } label: {
                    Text("+ Байк")
                        .tvTextStyle(theme.typography.bodyCaption)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .frame(minWidth: theme.metrics.touchMin, minHeight: theme.metrics.touchMin)
                        .background(theme.colors.surfaceAtlasDock, in: pillShape)
                        .overlay(pillShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Добавить велосипед")
            }

            if store.bikeGarage.isLoading {
                TvLoadingSkeleton(lineCount: 4)
            } else if store.bikeGarage.bikeCount == 0 {
                TvEmptyStateCard(
                    eyebrow: "ВЕЛОГАРАЖ · 0 BIKE",
                    title: "Велосипед ещё не добавлен",
                    message: "Добавь свой велосипед и профиль маршрутизации Valhalla — пробег автоматически пересчитается из записанных и импортированных заездов.",
                    primaryActionLabel: "Добавить велосипед",
                    secondaryActionLabel: "Импорт треков",
                    onPrimaryAction: { store.openCreateBikeScreen() },
                    onSecondaryAction: { store.selectTab(.data) }
                )
            } else {
                if !store.bikeGarage.bikes.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: theme.metrics.spacingSm) {
                            ForEach(store.bikeGarage.bikes) { item in
                                let isSelected = item.id == store.bikeGarage.selectedBikeId
                                Button {
                                    store.selectGarageBike(id: item.id)
                                } label: {
                                    Text(item.bike.name)
                                        .tvTextStyle(theme.typography.bodyCaption)
                                        .fontWeight(isSelected ? .semibold : .medium)
                                        .foregroundStyle(isSelected ? theme.colors.inkInverse : theme.colors.inkPrimary)
                                        .padding(.horizontal, theme.metrics.spacingMd)
                                        .frame(minHeight: theme.metrics.touchMin)
                                        .background(
                                            isSelected ? theme.colors.surfaceInversePill : theme.colors.surfaceAtlasDock,
                                            in: pillShape
                                        )
                                        .overlay(
                                            pillShape.strokeBorder(
                                                isSelected ? theme.colors.borderStrong : theme.colors.borderAtlasSubtle,
                                                lineWidth: sizing.hairline
                                            )
                                        )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }

                TraVerseGarageBikeHeroCard(
                    bikeName: store.bikeGarage.bikeName,
                    profile: store.bikeGarage.valhallaProfile,
                    totalDistanceLabel: store.bikeGarage.totalDistanceLabel,
                    rideCount: store.bikeGarage.rideCount,
                    isDefault: currentIsDefault,
                    chainWearFraction: store.bikeGarage.chainWearFraction,
                    padsWearFraction: store.bikeGarage.padsWearFraction,
                    onEdit: { store.openEditBikeScreen() },
                    onSelectProfile: { profile in
                        _ = store.switchActiveBikeValhallaProfile(profile)
                    }
                )

                // Component Maintenance Card: Chain Lubrication + Brake Pads
                VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                    VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                        HStack {
                            Text("ЦЕПЬ · СМАЗКА")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkMuted)
                            Spacer(minLength: theme.metrics.spacingSm)
                            Text("ОСТАЛОСЬ \(store.bikeGarage.chainRemainingKm) КМ")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.hudMetricAccent)
                                .padding(.horizontal, theme.metrics.spacingSm)
                                .padding(.vertical, theme.metrics.spacingXs)
                                .background(theme.colors.accentAmberTint, in: pillShape)
                        }

                        HStack(alignment: .firstTextBaseline) {
                            Text("\(store.bikeGarage.chainKmCurrent) / \(store.bikeGarage.chainKmLimit) км")
                                .tvTextStyle(theme.typography.headingH2)
                                .foregroundStyle(theme.colors.inkPrimary)
                            Spacer(minLength: theme.metrics.spacingSm)
                            Button {
                                store.resetChainLubrication()
                            } label: {
                                Text("Сбросить смазку")
                                    .tvTextStyle(theme.typography.bodyCaption)
                                    .fontWeight(.semibold)
                                    .foregroundStyle(theme.colors.accentCorridor)
                                    .frame(minHeight: theme.metrics.touchMin)
                            }
                            .buttonStyle(.plain)
                        }

                        TvTactileScrubber(
                            value: store.bikeGarage.chainWearFraction,
                            valueLabel: "\(store.bikeGarage.chainKmCurrent) КМ",
                            accessibilityLabel: "Пробег цепи с последней смазки",
                            onValueChange: { store.updateChainWearScrubber($0) },
                            onValueChangeEnded: { store.commitChainWearScrubber($0) }
                        )
                    }

                    Rectangle()
                        .fill(theme.colors.borderAtlasSubtle)
                        .frame(height: sizing.hairline)

                    VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                        let padsSeverity = ProceduralBike3DModel.wearSeverity(Float(store.bikeGarage.padsWearFraction))
                        let padsBadgeLabel: String = {
                            switch padsSeverity {
                            case .ok: return "НОРМА · \(padsPct)%"
                            case .dueSoon: return "СКОРО ТО · \(padsPct)%"
                            case .overdue: return "ЗАМЕНА · \(padsPct)%"
                            }
                        }()
                        let padsBadgeFg = Bike3DShowcaseLogic.wearSeverityColor(padsSeverity, colors: theme.colors)
                        let padsBadgeBg: Color = {
                            switch padsSeverity {
                            case .ok: return theme.colors.accentRecordGreenTint
                            case .dueSoon: return theme.colors.accentAmberTint
                            case .overdue: return theme.colors.accentTimerRedTint
                            }
                        }()
                        HStack {
                            Text("ТОРМОЗНЫЕ КОЛОДКИ")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkMuted)
                            Spacer(minLength: theme.metrics.spacingSm)
                            Text(padsBadgeLabel)
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(padsBadgeFg)
                                .padding(.horizontal, theme.metrics.spacingSm)
                                .padding(.vertical, theme.metrics.spacingXs)
                                .background(padsBadgeBg, in: pillShape)
                        }

                        HStack(alignment: .firstTextBaseline) {
                            Text("\(TraVerseUiStore.formatGroupedInt(store.bikeGarage.padsKmCurrent)) / \(TraVerseUiStore.formatGroupedInt(store.bikeGarage.padsKmLimit)) км")
                                .tvTextStyle(theme.typography.headingH2)
                                .foregroundStyle(theme.colors.inkPrimary)
                            Spacer(minLength: theme.metrics.spacingSm)
                            Button {
                                store.resetBrakePads()
                            } label: {
                                Text("Заменены")
                                    .tvTextStyle(theme.typography.bodyCaption)
                                    .fontWeight(.medium)
                                    .foregroundStyle(theme.colors.inkSecondary)
                                    .frame(minHeight: theme.metrics.touchMin)
                            }
                            .buttonStyle(.plain)
                        }

                        TvTactileScrubber(
                            value: store.bikeGarage.padsWearFraction,
                            valueLabel: "\(store.bikeGarage.padsKmCurrent) КМ",
                            accessibilityLabel: "Износ тормозных колодок",
                            onValueChange: { store.updatePadsWearScrubber($0) },
                            onValueChangeEnded: { store.commitPadsWearScrubber($0) }
                        )
                    }
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.surfaceAtlasDock, in: cardShape)
                .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))

                TvSecondaryButton(title: "ПЕРЕСЧИТАТЬ ПРОБЕГ (\(store.bikeGarage.rideCount) ЗАЕЗДОВ)") {
                    store.recalculateGarageMileage()
                }
            }

            if let errorMessage = store.bikeGarage.errorMessage {
                TvToast(message: errorMessage, tone: .error)
            } else if let statusMessage = store.bikeGarage.statusMessage {
                TvToast(message: statusMessage, tone: .success)
            }
        }
    }
}

public struct GarageEditBikeView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    @State private var draftBikeName = ""
    @State private var draftProfile: BikeValhallaProfile = .lightGravel
    @State private var draftChainLimitText = "300"
    @State private var draftPadsLimitText = "1500"
    @State private var draftCurrentChainKmText = "0"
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
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let fieldShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)

        TraVerseScrollableColumn {
            TraVerseNavigationBackBar(
                parentLabel: store.backParentTitle,
                title: isEditing ? "Изменить байк" : "Новый байк",
                trailingActionTitle: "Готово",
                onTrailingAction: { commitSave() },
                onBack: { store.navigateBack() }
            )

            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text("НАЗВАНИЕ ВЕЛОСИПЕДА")
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.inkMuted)

                TextField("Например: Canyon Grizl CF 7", text: $draftBikeName)
                    .tvTextStyle(theme.typography.bodyRegular)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .frame(minHeight: theme.metrics.touchMin)
                    .background(theme.colors.surfaceAtlasDock, in: fieldShape)
                    .overlay(fieldShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
            }

            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("ПРОФИЛЬ VALHALLA")
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.inkMuted)

                ForEach([BikeValhallaProfile.lightGravel, .road, .city, .mtb]) { profile in
                    let isSelected = draftProfile == profile
                    Button {
                        draftProfile = profile
                    } label: {
                        HStack(spacing: theme.metrics.spacingSm) {
                            Text(profile.displayName)
                                .tvTextStyle(theme.typography.bodyRegular)
                                .foregroundStyle(isSelected ? theme.colors.inkInverse : theme.colors.inkPrimary)
                            Spacer(minLength: theme.metrics.spacingSm)
                            Text(profile.upperTag)
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(isSelected ? theme.colors.inkInverse : theme.colors.inkSecondary)
                        }
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                        .background(
                            isSelected ? theme.colors.surfaceInversePill : theme.colors.surfaceAtlasDock,
                            in: fieldShape
                        )
                        .overlay(
                            fieldShape.strokeBorder(
                                isSelected ? theme.colors.borderStrong : theme.colors.borderAtlasSubtle,
                                lineWidth: sizing.hairline
                            )
                        )
                    }
                    .buttonStyle(.plain)
                }
            }

            numericFieldRow(
                label: "ИНТЕРВАЛ СМАЗКИ ЦЕПИ",
                text: $draftChainLimitText,
                unit: "КМ",
                shape: fieldShape,
                sizing: sizing
            )

            numericFieldRow(
                label: "ИНТЕРВАЛ ЗАМЕНЫ КОЛОДОК",
                text: $draftPadsLimitText,
                unit: "КМ",
                shape: fieldShape,
                sizing: sizing
            )

            if isEditing {
                numericFieldRow(
                    label: "ТЕКУЩИЙ ПРОБЕГ ЦЕПИ",
                    text: $draftCurrentChainKmText,
                    unit: "КМ",
                    shape: fieldShape,
                    sizing: sizing
                )
            }

            HStack {
                Text("Основной велосипед")
                    .tvTextStyle(theme.typography.bodyMedium)
                    .foregroundStyle(theme.colors.inkPrimary)
                Spacer(minLength: theme.metrics.spacingSm)
                Toggle("", isOn: $draftIsDefault)
                    .labelsHidden()
                    .tint(theme.colors.accentRecordGreen)
            }
            .padding(.horizontal, theme.metrics.spacingMd)
            .frame(minHeight: theme.metrics.touchHudSecondary)
            .background(theme.colors.surfaceAtlasDock, in: fieldShape)
            .overlay(fieldShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))

            if let errorMessage = store.bikeGarage.errorMessage {
                TvToast(message: errorMessage, tone: .error)
            }

            TvPrimaryButton(
                title: isEditing ? "СОХРАНИТЬ ИЗМЕНЕНИЯ" : "СОХРАНИТЬ В ГАРАЖ",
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
                        .tvTextStyle(theme.typography.bodyMedium)
                        .foregroundStyle(theme.colors.accentTimerRed)
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudSecondary)
                        .background(theme.colors.accentTimerRedTint, in: fieldShape)
                }
                .buttonStyle(.plain)
            }
        }
        .onAppear {
            syncDraftIfNeeded()
        }
    }

    private func numericFieldRow(
        label: String,
        text: Binding<String>,
        unit: String,
        shape: RoundedRectangle,
        sizing: TraVerseUiLayoutMetrics
    ) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
            Text(label)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkMuted)

            HStack(spacing: theme.metrics.spacingSm) {
                TextField("0", text: text)
                    .tvTextStyle(theme.typography.bodyRegular)
                    .foregroundStyle(theme.colors.inkPrimary)
                    #if canImport(UIKit)
                    .keyboardType(.numberPad)
                    #endif
                Text(unit)
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.inkMuted)
            }
            .padding(.horizontal, theme.metrics.spacingMd)
            .frame(minHeight: theme.metrics.touchMin)
            .background(theme.colors.surfaceAtlasDock, in: shape)
            .overlay(shape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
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
            draftCurrentChainKmText = "\(currentItem?.chainKmCurrent ?? store.bikeGarage.chainKmCurrent)"
            draftIsDefault = currentItem?.bike.isDefault ?? (store.bikeGarage.bikeCount <= 1)
        } else {
            draftBikeName = ""
            draftProfile = .lightGravel
            draftChainLimitText = "300"
            draftPadsLimitText = "1500"
            draftCurrentChainKmText = "0"
            draftIsDefault = (store.bikeGarage.bikeCount == 0)
        }
    }

    private func commitSave() {
        let parsedChainLimit = Double(draftChainLimitText.trimmingCharacters(in: .whitespacesAndNewlines))
        let parsedPadsLimit = Double(draftPadsLimitText.trimmingCharacters(in: .whitespacesAndNewlines))
        let parsedCurrentChainKm = isEditing ? Int(draftCurrentChainKmText.trimmingCharacters(in: .whitespacesAndNewlines)) : nil

        let saved = store.saveGarageBike(
            id: editingBikeId,
            name: draftBikeName,
            profile: draftProfile,
            isDefault: draftIsDefault,
            chainKmLimit: parsedChainLimit,
            padsKmLimit: parsedPadsLimit,
            currentChainKm: parsedCurrentChainKm
        )
        if saved {
            store.navigateBack()
        }
    }
}

public struct SettingsBackupManualZipView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore
    @State private var isRestoreImporterPresented = false

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        TraVerseScrollableColumn {
            TraVerseNavigationBackBar(
                parentLabel: store.backParentTitle,
                title: "Бэкап (.zip)",
                trailingBadge: store.isDevProUnlockActive ? "DEV PRO" : nil,
                onBack: { store.navigateBack() }
            )

            TvInverseHeaderPill(title: "АТЛАС-БЭКАП · .ZIP", value: "100% ЛОКАЛЬНО")

            Text("Ручной бэкап и перенос\nАтласа (.zip)")
                .tvTextStyle(theme.typography.headingH1)
                .foregroundStyle(theme.colors.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)

            Text("Сохрани свой многолетний Атлас на новый iPhone через «Файлы» — всегда бесплатно и без облачных подписок.")
                .tvTextStyle(theme.typography.bodyRegular)
                .foregroundStyle(theme.colors.inkSecondary)
                .fixedSize(horizontal: false, vertical: true)

            // INVARIANT: Apple 5.1.3(i) — hk.sqlite is physically excluded from manual .zip backups and iCloud.
            TvStatusBanner(
                title: "БЕЗ HEALTHKIT PHI · 100% ЛОКАЛЬНО (APPLE 5.1.3)",
                message: "Архив собирается строго из main.sqlite (нативные GPS-треки, импорты файлов, Bike, Privacy Zone). Записи Apple HealthKit (hk.sqlite) не попадают в .zip и iCloud — на новом iPhone они подтянутся за 1 тап из Apple Health.",
                tone: .info
            )

            TvLeaderRow(label: "ЗАЕЗДЫ MAIN.SQLITE", value: store.manualBackup.mainSqliteRidesSummary)
            TvLeaderRow(label: "ОТКРЫТЫЕ ГЕКСЫ H3", value: store.manualBackup.unlockedHexSummary, accent: .cobalt)
            TvLeaderRow(label: "ВЕЛОСИПЕДЫ И PRIVACY ZONE", value: store.manualBackup.garageAndPrivacySummary)
            TvLeaderRow(label: "ПОСЛЕДНИЙ СНИМОК", value: store.manualBackup.lastSnapshotTimestamp)

            if let errorMessage = store.manualBackup.errorMessage {
                TvToast(message: errorMessage, tone: .error)
            } else {
                TvToast(
                    message: store.manualBackup.checksumVerifiedMessage,
                    tone: .success,
                    showIcon: false
                )
            }

            TvPrimaryButton(
                title: "ЭКСПОРТИРОВАТЬ АТЛАС (.ZIP)",
                state: store.manualBackup.isExporting ? .loading : .default
            ) {
                Task {
                    await store.exportManualAtlasZip()
                }
            }

            if let archive = store.manualBackup.lastExportedArchiveURL {
                ShareLink("Сохранить архив и SHA-256", items: [archive, archive.appendingPathExtension("sha256")])
            }
            TvSecondaryButton(title: "ВОССТАНОВИТЬ ИЗ .ZIP АРХИВА") {
                isRestoreImporterPresented = true
            }

            TraVerseLegalLinksRow()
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
                store.manualBackup.errorMessage = "Не удалось выбрать .zip архив для восстановления."
            }
        }
    }
}
