import SwiftUI
import TraVerseDesignSystem
import UniformTypeIdentifiers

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
                        HStack {
                            Text("ТОРМОЗНЫЕ КОЛОДКИ")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkMuted)
                            Spacer(minLength: theme.metrics.spacingSm)
                            Text("НОРМА · \(padsPct)%")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.accentRecordGreen)
                                .padding(.horizontal, theme.metrics.spacingSm)
                                .padding(.vertical, theme.metrics.spacingXs)
                                .background(theme.colors.accentRecordGreenTint, in: pillShape)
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
