import SwiftUI
import TraVerseDesignSystem
import UniformTypeIdentifiers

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

                if store.bulkImport.phase == .idle {
                    TvPrimaryButton(title: "ВЫБРАТЬ .FIT / .GPX / .TCX / .ZIP") {
                        isFileImporterPresented = true
                    }

                    TvSecondaryButton(title: "НАСТРОИТЬ PRIVACY ZONE") {
                        store.navigate(to: .settingsPrivacyZoneEdit)
                    }
                } else {
                    TvPrimaryButton(title: "НАСТРОИТЬ PRIVACY ZONE") {
                        store.navigate(to: .settingsPrivacyZoneEdit)
                    }

                    TvSecondaryButton(title: "ДОБАВИТЬ .FIT / .GPX / .TCX") {
                        isFileImporterPresented = true
                    }
                }

                TvSecondaryButton(title: "ВЕРНУТЬСЯ В АТЛАС") {
                    store.navigate(to: .mapHomeDefault)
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
        let tierSuffix = store.privacyZone.accessTier.hasProAccess ? "PRO" : "FREE"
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
                    TvTopFloatingBar(
                        title: "PRIVACY ZONE · \(store.privacyZone.zoneName.uppercased())",
                        leadingIcon: .hexagon,
                        actions: [
                            TvFloatingBarAction(id: "layers", icon: .layers, accessibilityLabel: "В Атлас") {
                                store.navigate(to: .mapHomeDefault)
                            },
                            TvFloatingBarAction(id: "recenter", icon: .recenter, accessibilityLabel: "Центрировать") {
                                store.refreshTerritory()
                            },
                        ],
                        surfacePreference: store.surfaceGlassPreference,
                        overrideReduceTransparency: store.overrideReduceTransparency
                    )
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
                    if store.privacyZone.selectedCenter == nil {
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
                    TvLeaderRow(label: "ZERO DATA LOCK-IN", value: "АКТИВНА ДАЖЕ НА FREE")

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

                    TvSecondaryButton(title: "ПЕРЕЙТИ К .ZIP БЭКАПУ АТЛАСА") {
                        store.navigate(to: .settingsBackupManualZip)
                    }

                    TvSecondaryButton(title: "ВЕРНУТЬСЯ В АТЛАС") {
                        store.navigate(to: .mapHomeDefault)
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
    @State private var isBikeEditorPresented = false
    @State private var editingBikeId: String?
    @State private var editingBikeIsDefault = false
    @State private var draftBikeName = ""
    @State private var draftProfile: BikeValhallaProfile = .city

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let chainPct = Int((store.bikeGarage.chainWearFraction * 100.0).rounded())
        let padsPct = Int((store.bikeGarage.padsWearFraction * 100.0).rounded())
        let tierSuffix = store.bikeGarage.accessTier.hasProAccess ? "PRO" : "FREE"

        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                TraVerseGarageDioramaBackdrop()
                    .frame(maxWidth: .infinity, minHeight: sizing.garageBackdropHeight)
                    .overlay(alignment: .top) {
                        TvTopFloatingBar(
                            title: "3D-ГАРАЖ · \(store.bikeGarage.bikeCount) BIKE (\(tierSuffix))",
                            leadingIcon: .hexagon,
                            actions: [
                                TvFloatingBarAction(id: "layers", icon: .layers, accessibilityLabel: "Атлас") {
                                    store.navigate(to: .mapHomeDefault)
                                },
                                TvFloatingBarAction(id: "recenter", icon: .recenter, accessibilityLabel: "Пересчитать пробег") {
                                    store.recalculateGarageMileage()
                                },
                            ],
                            surfacePreference: store.surfaceGlassPreference,
                            overrideReduceTransparency: store.overrideReduceTransparency
                        )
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
                    if store.bikeGarage.isLoading {
                        TvLoadingSkeleton(lineCount: 4)
                    } else if store.bikeGarage.bikeCount == 0 {
                        TvInverseHeaderPill(title: "ВЕЛОГАРАЖ · ПУСТО", value: "0 BIKE")

                        TvEmptyStateCard(
                            eyebrow: "ВЕЛОГАРАЖ · 0 BIKE",
                            title: "Велосипед ещё не добавлен",
                            message: "Добавь свой велосипед и профиль маршрутизации Valhalla — пробег автоматически пересчитается из записанных и импортированных заездов.",
                            primaryActionLabel: "Добавить велосипед",
                            secondaryActionLabel: "Импорт треков",
                            onPrimaryAction: { presentCreateBikeEditor() },
                            onSecondaryAction: { store.navigate(to: .importLocalBulkZip) }
                        )
                    } else {
                        TvInverseHeaderPill(
                            title: store.bikeGarage.bikeName.uppercased(),
                            value: store.bikeGarage.totalDistanceLabel
                        )

                        if store.bikeGarage.bikes.count > 1 {
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: theme.metrics.spacingSm) {
                                    ForEach(store.bikeGarage.bikes) { item in
                                        let isSelected = item.id == store.bikeGarage.selectedBikeId
                                        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
                                        Button {
                                            store.selectGarageBike(id: item.id)
                                        } label: {
                                            Text(item.bike.name)
                                                .tvTextStyle(theme.typography.monoCapsule)
                                                .foregroundStyle(isSelected ? theme.colors.inkInverse : theme.colors.inkPrimary)
                                                .padding(.horizontal, theme.metrics.spacingMd)
                                                .frame(minHeight: theme.metrics.touchMin)
                                                .background(
                                                    isSelected ? theme.colors.surfaceInversePill : theme.colors.surfaceCard,
                                                    in: pillShape
                                                )
                                                .overlay(
                                                    pillShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline)
                                                )
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }
                        }

                        TvPillSwitcher(
                            leftTitle: "ОБСЛУЖИВАНИЕ",
                            rightTitle: "ЗАЕЗДЫ (\(store.bikeGarage.rideCount))",
                            selection: store.bikeGarage.selectedTab == .maintenance ? .left : .right,
                            onSelect: { store.selectGarageTab($0) }
                        )

                        if store.bikeGarage.selectedTab == .maintenance {
                            TvProfileSummaryCard(
                                title: store.bikeGarage.bikeName,
                                subtitle: store.bikeGarage.valhallaProfileSubtitle,
                                badgeText: store.bikeGarage.totalDistanceLabel,
                                metrics: [
                                    TvProfileMetricItem(
                                        id: "chain",
                                        label: "ЦЕПЬ: \(store.bikeGarage.chainKmCurrent) / \(store.bikeGarage.chainKmLimit) КМ",
                                        value: "\(chainPct)%",
                                        progress: store.bikeGarage.chainWearFraction,
                                        tone: .amber
                                    ),
                                    TvProfileMetricItem(
                                        id: "pads",
                                        label: "КОЛОДКИ: \(store.bikeGarage.padsKmCurrent)/\(store.bikeGarage.padsKmLimit) КМ",
                                        value: "\(padsPct)%",
                                        progress: store.bikeGarage.padsWearFraction,
                                        tone: .green
                                    ),
                                ]
                            )

                            TvLeaderRow(
                                label: "СМАЗКА ЦЕПИ (v1.1)",
                                value: "ОСТАЛОСЬ \(store.bikeGarage.chainRemainingKm) КМ",
                                accent: .amber
                            )

                            TvLeaderRow(
                                label: "ПРОФИЛЬ VALHALLA",
                                value: store.bikeGarage.valhallaProfileTag,
                                accent: .cobalt
                            )

                            TvTactileScrubber(
                                value: store.bikeGarage.chainWearFraction,
                                valueLabel: "\(store.bikeGarage.chainKmCurrent) КМ",
                                accessibilityLabel: "Пробег цепи с последней смазки",
                                onValueChange: { store.updateChainWearScrubber($0) },
                                onValueChangeEnded: { store.commitChainWearScrubber($0) }
                            )
                        } else {
                            TvLeaderRow(label: "ВСЕГО ЗАЕЗДОВ", value: "\(store.bikeGarage.rideCount) RIDE", accent: .cobalt)
                            TvLeaderRow(label: "ПРОБЕГ ПО БАЙКУ", value: store.bikeGarage.totalDistanceLabel)
                            TvSecondaryButton(title: "ПЕРЕСЧИТАТЬ ПРОБЕГ ИЗ ЗАЕЗДОВ") {
                                store.recalculateGarageMileage()
                            }
                        }

                        HStack(spacing: theme.metrics.spacingSm) {
                            TvSecondaryButton(title: "ИЗМЕНИТЬ БАЙК") {
                                presentEditCurrentBikeEditor()
                            }
                            TvSecondaryButton(title: "ДОБАВИТЬ") {
                                presentCreateBikeEditor()
                            }
                        }
                    }

                    if let errorMessage = store.bikeGarage.errorMessage {
                        TvToast(message: errorMessage, tone: .error)
                    } else if let statusMessage = store.bikeGarage.statusMessage {
                        TvToast(message: statusMessage, tone: .success)
                    }

                    TvPrimaryButton(title: "БЭКАП АТЛАСА (.ZIP)") {
                        store.navigate(to: .settingsBackupManualZip)
                    }

                    TvSecondaryButton(title: "ВЕРНУТЬСЯ В АТЛАС") {
                        store.navigate(to: .mapHomeDefault)
                    }
                }
            }
        }
        .background(theme.colors.surfaceBase)
        .sheet(isPresented: $isBikeEditorPresented) {
            GarageBikeEditorSheet(
                isEditing: editingBikeId != nil,
                bikeName: $draftBikeName,
                selectedProfile: $draftProfile,
                onSave: {
                    let saved = store.saveGarageBike(
                        id: editingBikeId,
                        name: draftBikeName,
                        profile: draftProfile,
                        isDefault: editingBikeIsDefault
                    )
                    if saved {
                        isBikeEditorPresented = false
                    }
                },
                onDelete: editingBikeId.map { id in
                    {
                        if store.deleteGarageBike(id: id) {
                            isBikeEditorPresented = false
                        }
                    }
                },
                onCancel: {
                    isBikeEditorPresented = false
                }
            )
            .tvTheme(theme)
        }
    }

    private func presentCreateBikeEditor() {
        editingBikeId = nil
        editingBikeIsDefault = (store.bikeGarage.bikeCount == 0)
        draftBikeName = ""
        draftProfile = .city
        isBikeEditorPresented = true
    }

    private func presentEditCurrentBikeEditor() {
        let currentBike = store.bikeGarage.bikes.first(where: { $0.id == store.bikeGarage.selectedBikeId })?.bike
        editingBikeId = currentBike?.id ?? store.bikeGarage.selectedBikeId
        editingBikeIsDefault = currentBike?.isDefault ?? (store.bikeGarage.bikeCount <= 1)
        draftBikeName = store.bikeGarage.bikeName
        draftProfile = store.bikeGarage.valhallaProfile
        isBikeEditorPresented = true
    }
}

private struct GarageBikeEditorSheet: View {
    @Environment(\.tvTheme) private var theme

    let isEditing: Bool
    @Binding var bikeName: String
    @Binding var selectedProfile: BikeValhallaProfile
    let onSave: () -> Void
    let onDelete: (() -> Void)?
    let onCancel: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let fieldShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)

        TraVerseScrollableColumn {
            TvInverseHeaderPill(
                title: isEditing ? "РЕДАКТИРОВАНИЕ БАЙКА" : "НОВЫЙ ВЕЛОСИПЕД",
                value: selectedProfile.upperTag
            )

            Text(isEditing ? "Настройки велосипеда" : "Добавить велосипед в Гараж")
                .tvTextStyle(theme.typography.headingH1)
                .foregroundStyle(theme.colors.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)

            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text("НАЗВАНИЕ ВЕЛОСИПЕДА")
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.inkSecondary)

                TextField("Например: Городской гревел", text: $bikeName)
                    .tvTextStyle(theme.typography.bodyRegular)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .frame(minHeight: theme.metrics.touchMin)
                    .background(theme.colors.surfaceCard, in: fieldShape)
                    .overlay(fieldShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
            }

            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("ПРОФИЛЬ VALHALLA")
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.inkSecondary)

                ForEach(BikeValhallaProfile.allCases) { profile in
                    let isSelected = selectedProfile == profile
                    let rowShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
                    Button {
                        selectedProfile = profile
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
                            isSelected ? theme.colors.surfaceInversePill : theme.colors.surfaceCard,
                            in: rowShape
                        )
                        .overlay(
                            rowShape.strokeBorder(
                                isSelected ? theme.colors.borderStrong : theme.colors.borderSubtle,
                                lineWidth: sizing.hairline
                            )
                        )
                    }
                    .buttonStyle(.plain)
                }
            }

            TvPrimaryButton(
                title: isEditing ? "СОХРАНИТЬ ИЗМЕНЕНИЯ" : "СОХРАНИТЬ В ГАРАЖ",
                state: bikeName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? .disabled : .default
            ) {
                onSave()
            }

            if let onDelete {
                TvSecondaryButton(title: "УДАЛИТЬ ВЕЛОСИПЕД") {
                    onDelete()
                }
            }

            TvSecondaryButton(title: "ОТМЕНА") {
                onCancel()
            }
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
            TvInverseHeaderPill(title: "АТЛАС-БЭКАП · D-47 A", value: "100% ЛОКАЛЬНО")

                Text("Ручной бэкап и перенос\nАтласа (.zip)")
                    .tvTextStyle(theme.typography.headingH1)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)

                Text("Сохрани свой многолетний Атлас на новый телефон через Файлы (iOS) или SAF (Android) — всегда бесплатно и без облачных подписок.")
                    .tvTextStyle(theme.typography.bodyRegular)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)

                // INVARIANT: Apple 5.1.3(i) & D-47 A — hk.sqlite is physically excluded from manual .zip backups and iCloud.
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

                TvSecondaryButton(title: "ВЕРНУТЬСЯ В АТЛАС") {
                    store.navigate(to: .mapHomeDefault)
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
