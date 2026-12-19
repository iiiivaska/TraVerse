import SwiftUI
import UniformTypeIdentifiers
import TraVerseAppCore
import TraVerseDesignSystem

private struct QuickActionPillButton: View {
    @Environment(\.tvTheme) private var theme

    let title: String
    let action: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let isSunlight = theme.isOpaqueSurfaceRequired

        Button(action: action) {
            Text(title)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkPrimary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, theme.metrics.spacingSm)
                .padding(.vertical, theme.metrics.spacingSm)
                .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                .background(theme.colors.surfaceCard, in: shape)
                .overlay(
                    shape.strokeBorder(
                        isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle,
                        lineWidth: isSunlight ? sizing.borderMedium : sizing.hairline
                    )
                )
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
    }
}

private struct ThemeToggleChip: View {
    @Environment(\.tvTheme) private var theme

    let label: String
    let action: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        Button(action: action) {
            Text(label)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkInverse)
                .padding(.horizontal, sizing.mediumGap)
                .frame(minHeight: theme.metrics.touchMin)
                .background(theme.colors.surfaceInversePill, in: shape)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

private struct AtlasHomeShellView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ObservedObject var store: TraVerseUiStore
    let isDark: Bool

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let questEyebrow = isDark ? store.atlasMap.questEyebrowDark : store.atlasMap.questEyebrowLight
        let questTitle = isDark ? store.atlasMap.questTitleDark : store.atlasMap.questTitleLight
        let questSubtitle = isDark ? store.atlasMap.questSubtitleDark : store.atlasMap.questSubtitleLight
        let questPrimaryMeta = isDark ? store.atlasMap.questPrimaryMetaDark : store.atlasMap.questPrimaryMetaLight
        let questSecondaryMeta = isDark ? store.atlasMap.questSecondaryMetaDark : store.atlasMap.questSecondaryMetaLight
        let headerTitle = isDark ? "НОЧНОЙ АТЛАС" : "ОТКРЫТО РАЙОНА"
        let proButtonTitle = store.isDevProUnlockActive ? "DEV PRO" : "PRO"

        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                TraVerseMapViewportBackdrop(
                    context: store.makeMapViewportContext(for: .atlasCorridor),
                    provider: store.mapViewportProvider
                )
                    .frame(maxWidth: .infinity, minHeight: sizing.mapHeroHeight)
                    .overlay(alignment: .top) {
                        VStack(spacing: theme.metrics.spacingSm) {
                            TvTopFloatingBar(
                                title: store.atlasMap.locationTitle,
                                leadingIcon: .hexagon,
                                actions: [
                                    TvFloatingBarAction(id: "layers", icon: .layers, accessibilityLabel: "Слои карты") {
                                        store.navigate(to: .mapReliefModeToggle)
                                    },
                                    TvFloatingBarAction(id: "recenter", icon: .recenter, accessibilityLabel: "Центрировать карту") {
                                        store.recenterMap()
                                    },
                                ],
                                surfacePreference: store.surfaceGlassPreference,
                                overrideReduceTransparency: store.overrideReduceTransparency
                            )

                            HStack(spacing: theme.metrics.spacingSm) {
                                TvPillSwitcher(
                                    leftTitle: "АТЛАС",
                                    rightTitle: "РЕЛЬЕФ",
                                    selection: .left,
                                    onSelect: { store.toggleAtlasRelief(selection: $0) }
                                )
                                .frame(maxWidth: sizing.switcherMaxWidth)

                                Spacer(minLength: theme.metrics.spacingXs)

                                if store.isDevProUnlockActive {
                                    TraVerseDevProBadge()
                                }

                                ThemeToggleChip(label: isDark ? "ДЕНЬ ☀" : "НОЧЬ ☾") {
                                    store.navigate(to: isDark ? .mapHomeDefault : .mapHomeDark)
                                }
                            }
                            .padding(.horizontal, theme.metrics.safeAreaSide)

                            if store.atlasMap.locationAuthorization == .denied || store.atlasMap.locationAuthorization == .restricted {
                                TraVerseLocationDeniedBanner {
                                    store.openAppSettings()
                                }
                                .padding(.horizontal, theme.metrics.safeAreaSide)
                            } else if store.atlasMap.isUserOutsideInstalledPackBounds {
                                TvToast(
                                    message: "Вне зоны «\(store.atlasMap.activePackName)»: тайлы дорог появятся после загрузки пака района.",
                                    tone: .info
                                )
                                .padding(.horizontal, theme.metrics.safeAreaSide)
                            }

                            if let statusNotice = store.atlasMap.locationStatusNotice {
                                TvToast(message: statusNotice, tone: .info)
                                    .padding(.horizontal, theme.metrics.safeAreaSide)
                            }
                        }
                        .padding(.top, theme.metrics.spacingMd)
                    }
                Spacer(minLength: 0)
            }

            VStack(spacing: theme.metrics.spacingSm) {
                TvOverlayBadge(
                    leadingText: store.atlasMap.privacyZoneMasked ? "Privacy Zone скрыта" : "Privacy Zone не задана",
                    trailingText: "© OpenStreetMap contributors",
                    icon: .shield,
                    surfacePreference: store.surfaceGlassPreference,
                    overrideReduceTransparency: store.overrideReduceTransparency
                )
                .padding(.horizontal, theme.metrics.safeAreaSide)

                TvTactileDock(
                    showGrabHandle: true,
                    surfacePreference: store.surfaceGlassPreference,
                    overrideReduceTransparency: store.overrideReduceTransparency
                ) {
                    VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                        TvInverseHeaderPill(
                            title: headerTitle,
                            value: "\(store.atlasMap.unlockedPercent)% · \(store.atlasMap.unlockedHexCount) ГЕКС"
                        )

                        if store.atlasMap.isLoading {
                            TvLoadingSkeleton(lineCount: 4)
                        } else {
                            let effectiveSubtitle = store.atlasMap.questOriginNotice ?? questSubtitle
                            Button(action: { store.selectTab(.garage) }) {
                                TvMediaSummaryCard(
                                    eyebrow: questEyebrow,
                                    title: questTitle,
                                    subtitle: effectiveSubtitle,
                                    primaryMeta: questPrimaryMeta,
                                    secondaryMeta: questSecondaryMeta,
                                    status: .ready,
                                    mediaTag: "Гараж ›"
                                ) {
                                    TraVerseMiniGarageThumbnail()
                                }
                            }
                            .buttonStyle(.plain)
                        }

                        if let error = store.atlasMap.errorMessage {
                            TvToast(message: error, tone: .error)
                        }

                        let ctaTitle = store.atlasMap.questEstimatedMinutes > 0
                            ? "НАЧАТЬ КВЕСТ · \(store.atlasMap.questEstimatedMinutes) МИН"
                            : "НАЧАТЬ ЗАЕЗД"
                        TvPrimaryButton(title: ctaTitle) {
                            store.startQuestRide(questTitle: questTitle)
                        }

                        if store.onRegenerateQuest != nil {
                            TvSecondaryButton(
                                title: store.atlasMap.isRoutingInProgress ? "ПОДБИРАЕМ КВЕСТ…" : "НОВЫЙ КВЕСТ В ТУМАН",
                                state: store.atlasMap.isRoutingInProgress ? .disabled : .default
                            ) {
                                store.regenerateQuest()
                            }
                        }

                        if store.atlasMap.activeDownloadProgress < 1.0 {
                            TvSecondaryButton(title: "СКАЧАТЬ ОФЛАЙН-КАРТУ") {
                                store.navigate(to: .onboardingRegionPack)
                            }
                        }

                        quickActionGrid(
                            first: ("ОФЛАЙН", { store.navigate(to: .mapHomeOffline) }),
                            second: ("БЭКАП", { store.navigate(to: .settingsBackupManualZip) }),
                            third: (proButtonTitle, { store.navigate(to: .paywallProOffer) })
                        )
                    }
                }
            }
        }
        .background(theme.colors.surfaceBase)
    }

    @ViewBuilder
    private func quickActionGrid(
        first: (String, () -> Void),
        second: (String, () -> Void),
        third: (String, () -> Void)
    ) -> some View {
        if dynamicTypeSize.isAccessibilitySize {
            VStack(spacing: theme.metrics.spacingSm) {
                QuickActionPillButton(title: first.0, action: first.1)
                QuickActionPillButton(title: second.0, action: second.1)
                QuickActionPillButton(title: third.0, action: third.1)
            }
        } else {
            HStack(spacing: theme.metrics.spacingSm) {
                QuickActionPillButton(title: first.0, action: first.1)
                QuickActionPillButton(title: second.0, action: second.1)
                QuickActionPillButton(title: third.0, action: third.1)
            }
        }
    }
}

public struct MapHomeDefaultView: View {
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        AtlasHomeShellView(store: store, isDark: false)
    }
}

public struct MapHomeDarkView: View {
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        AtlasHomeShellView(store: store, isDark: true)
    }
}

private struct PersonalRouteDocument: FileDocument {
    static let contentType = UTType(filenameExtension: "gpx") ?? .xml
    static var readableContentTypes: [UTType] { [contentType] }
    let file: FileWrapper

    init(url: URL) throws { file = try FileWrapper(url: url, options: .immediate) }
    init(configuration: ReadConfiguration) { file = configuration.file }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper { file }
}

public struct MapHomeOfflineView: View {
    @State private var document: PersonalRouteDocument?
    @State private var savingPersonalRoute = false
    @State private var choosingGpxPurpose = false
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)

        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                TraVerseMapViewportBackdrop(
                    context: store.makeMapViewportContext(for: .atlasCorridor),
                    provider: store.mapViewportProvider
                )
                    .frame(maxWidth: .infinity, minHeight: sizing.mapShortHeroHeight)
                    .overlay(alignment: .top) {
                        VStack(spacing: theme.metrics.spacingSm) {
                            TraVerseNavigationBackBar(
                                title: "АВИАРЕЖИМ · ОФЛАЙН",
                                trailingBadge: store.isDevProUnlockActive ? "DEV PRO" : nil,
                                onBack: { store.navigateBack() }
                            )
                            .padding(.horizontal, theme.metrics.safeAreaSide)

                            TvStatusBanner(
                                title: "ОФЛАЙН-РЕЖИМ · ЛОКАЛЬНЫЙ VALHALLA АКТИВЕН",
                                message: "Region Pack «\(store.atlasMap.activePackName)» на устройстве: квесты, туман и запись GPS работают на 100% без сети.",
                                tone: .amber
                            )
                            .padding(.horizontal, theme.metrics.safeAreaSide)
                        }
                        .padding(.top, theme.metrics.spacingMd)
                    }
                Spacer(minLength: 0)
            }

            VStack(spacing: theme.metrics.spacingSm) {
                TvOverlayBadge(
                    leadingText: store.atlasMap.privacyZoneMasked ? "Privacy Zone скрыта" : "Privacy Zone не задана",
                    trailingText: "© OpenStreetMap contributors",
                    icon: .shield,
                    surfacePreference: store.surfaceGlassPreference,
                    overrideReduceTransparency: store.overrideReduceTransparency
                )
                .padding(.horizontal, theme.metrics.safeAreaSide)

                TvTactileDock(
                    showGrabHandle: true,
                    surfacePreference: store.surfaceGlassPreference,
                    overrideReduceTransparency: store.overrideReduceTransparency
                ) {
                    VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                        TvInverseHeaderPill(
                            title: "VALHALLA ON-DEVICE",
                            value: "ПАК \(store.atlasMap.activePackSizeLabel) ГОТОВ"
                        )

                        TvDownloadRowCard(
                            title: store.atlasMap.activePackName,
                            subtitle: "\(store.atlasMap.activePackSizeLabel) · Активен офлайн (\(store.atlasMap.activePackVersion))",
                            actionLabel: "ГОТОВ",
                            state: .installed
                        )

                        TvLeaderRow(label: "МАРШРУТ A→B / КВЕСТ", value: "РАСЧЁТ 210 МС · 0 КБ СЕТИ", accent: .cobalt)
                        TvLeaderRow(label: "ПЕРЕРАСЧЁТ ПРИ СХОДЕ", value: "100% АВТОНОМНО")

                        TvPrimaryButton(title: "ПОЕХАЛИ ОФЛАЙН") {
                            store.startQuestRide()
                        }

                        if let gpxError = store.lastGpxExportError {
                            TvToast(message: gpxError, tone: .error)
                        } else if let gpxStatus = store.lastGpxExportStatus {
                            TvToast(message: gpxStatus, tone: .success)
                            if let file = store.lastSharedGpxFileURL {
                                ShareLink("Поделиться GPX с учётом зон приватности", item: file)
                            }
                        }

                        TvSecondaryButton(title: "ЭКСПОРТ КВЕСТА В .GPX") { choosingGpxPurpose = true }
                            .confirmationDialog("Кому предназначен GPX?", isPresented: $choosingGpxPurpose, titleVisibility: .visible) {
                                Button("На свой велокомпьютер · полный маршрут") {
                                    Task {
                                        guard let url = await store.exportQuestGpx() else { return }
                                        do {
                                            document = try PersonalRouteDocument(url: url)
                                            savingPersonalRoute = true
                                        } catch { store.lastGpxExportError = "Не удалось открыть личный GPX." }
                                    }
                                }
                                Button("Для других · скрыть зоны приватности") {
                                    Task { await store.exportQuestGpx(forSharing: true) }
                                }
                            }

                        TvSecondaryButton(title: "ВЕРНУТЬСЯ В АТЛАС") {
                            store.navigate(to: .mapHomeDefault)
                        }
                    }
                }
            }
        }
        .fileExporter(isPresented: $savingPersonalRoute, document: document, contentType: PersonalRouteDocument.contentType,
            defaultFilename: "route.gpx") { result in
            if case .failure = result { store.lastGpxExportError = "Не удалось сохранить личный GPX." }
        }
        .background(theme.colors.surfaceBase)
    }
}

public struct MapHomeColdStartFogView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)

        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                TraVerseMapViewportBackdrop(
                    context: store.makeMapViewportContext(for: .coldStartFog),
                    provider: store.mapViewportProvider
                )
                    .frame(maxWidth: .infinity, minHeight: sizing.mapHeroHeight)
                    .overlay(alignment: .top) {
                        TraVerseNavigationBackBar(
                            title: "0% ОТКРЫТО · СТАРТ",
                            trailingBadge: store.isDevProUnlockActive ? "DEV PRO" : nil,
                            onBack: { store.navigateBack() }
                        )
                        .padding(.horizontal, theme.metrics.safeAreaSide)
                        .padding(.top, theme.metrics.spacingMd)
                    }
                Spacer(minLength: 0)
            }

            TvTactileDock(
                showGrabHandle: true,
                surfacePreference: store.surfaceGlassPreference,
                overrideReduceTransparency: store.overrideReduceTransparency
            ) {
                VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                    TvInverseHeaderPill(title: "ЛИЧНЫЙ АТЛАС · 0 ГЕКСОВ", value: "ГОТОВ К СТАРТУ")

                    TvEmptyStateCard(
                        eyebrow: "ХОЛОДНЫЙ СТАРТ · 0% ОТКРЫТО",
                        title: "Твой мир ждёт первого открытия",
                        message: "Раскрой прошлые поездки из Apple Health / ZIP или выезжай на короткий 15-минутный квест прямо от дома.",
                        primaryActionLabel: "Квест 15 мин (+8 гексов)",
                        secondaryActionLabel: "Импорт треков",
                        onPrimaryAction: { store.startQuestRide() },
                        onSecondaryAction: { store.navigate(to: .importLocalBulkZip) }
                    )

                    TvPrimaryButton(title: "СОБРАТЬ ПЕРВЫЙ КВЕСТ · 15 МИН") {
                        store.startQuestRide()
                    }

                    TvSecondaryButton(title: "ВЕРНУТЬСЯ В АТЛАС") {
                        store.navigate(to: .mapHomeDefault)
                    }
                }
            }
        }
        .background(theme.colors.surfaceBase)
    }
}

public struct MapReliefModeToggleView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)

        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                TraVerseMapViewportBackdrop(
                    context: store.makeMapViewportContext(for: .reliefHillshade),
                    provider: store.mapViewportProvider
                )
                    .frame(maxWidth: .infinity, minHeight: sizing.mapHeroHeight)
                    .overlay(alignment: .top) {
                        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                            TraVerseNavigationBackBar(
                                title: store.mapViewportProvider is LiveMapLibreViewportProvider ? "РЕЛЬЕФ · 3D" : "СЛОЙ РЕЛЬЕФА · HILLSHADE",
                                trailingBadge: store.isDevProUnlockActive ? "DEV PRO" : nil,
                                onBack: { store.navigateBack() }
                            )
                            .padding(.horizontal, theme.metrics.safeAreaSide)

                            HStack(spacing: theme.metrics.spacingSm) {
                                TvPillSwitcher(
                                    leftTitle: "АТЛАС",
                                    rightTitle: "РЕЛЬЕФ",
                                    selection: .right,
                                    onSelect: { store.toggleAtlasRelief(selection: $0) }
                                )
                                .frame(maxWidth: sizing.switcherMaxWidth)

                                Spacer(minLength: theme.metrics.spacingXs)

                                Button(action: { store.recenterMap() }) {
                                    TvIconView(.recenter, size: theme.metrics.spacingLg, color: theme.colors.inkPrimary)
                                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                                        .background(
                                            theme.colors.surfaceDock,
                                            in: RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
                                        )
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("Центрировать карту")
                            }
                            .padding(.horizontal, theme.metrics.safeAreaSide)
                        }
                        .padding(.top, theme.metrics.spacingMd)
                    }
                Spacer(minLength: 0)
            }

            VStack(spacing: theme.metrics.spacingSm) {
                TvOverlayBadge(
                    leadingText: store.mapViewportProvider is LiveMapLibreViewportProvider ? "Здания · OSM" : "relief.pmtiles · SRTM",
                    trailingText: "© OpenStreetMap contributors",
                    icon: .shield,
                    surfacePreference: store.surfaceGlassPreference,
                    overrideReduceTransparency: store.overrideReduceTransparency
                )
                .padding(.horizontal, theme.metrics.safeAreaSide)

                TvTactileDock(
                    showGrabHandle: true,
                    surfacePreference: store.surfaceGlassPreference,
                    overrideReduceTransparency: store.overrideReduceTransparency
                ) {
                    VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                        TvInverseHeaderPill(
                            title: "ПРОФИЛЬ ВЫСОТ КВЕСТА",
                            value: "\(store.atlasMap.reliefElevationGainText) · \(store.atlasMap.reliefMaxGradeText)"
                        )

                        TraVerseElevationProfileChart(
                            peakLabel: store.atlasMap.reliefPeakLabel,
                            elevationSamples: store.atlasMap.reliefElevationSamplesMeters
                        )

                        TvLeaderRow(
                            label: "НАБОР ВЫСОТЫ / ПОКРЫТИЕ",
                            value: store.atlasMap.reliefSurfaceText,
                            accent: .amber
                        )

                        TvPrimaryButton(title: "ПОЕХАЛИ ПО РЕЛЬЕФУ") {
                            store.startQuestRide(questTitle: store.atlasMap.questTitleLight)
                        }

                        if store.onRegenerateQuest != nil {
                            TvSecondaryButton(
                                title: store.atlasMap.isRoutingInProgress ? "ПОДБИРАЕМ КВЕСТ…" : "НОВЫЙ КВЕСТ В ТУМАН",
                                state: store.atlasMap.isRoutingInProgress ? .disabled : .default
                            ) {
                                store.regenerateQuest()
                            }
                        }
                    }
                }
            }
        }
        .background(theme.colors.surfaceBase)
    }
}
