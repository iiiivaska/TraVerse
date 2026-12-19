import SwiftUI
import UniformTypeIdentifiers
import TraVerseAppCore
import TraVerseDesignSystem

private struct ThemeToggleChip: View {
    @Environment(\.tvTheme) private var theme

    let label: String
    let isDark: Bool
    let action: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        Button(action: action) {
            Text(label)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(isDark ? theme.colors.hudManeuverInk : theme.colors.inkInverse)
                .padding(.horizontal, sizing.mediumGap)
                .frame(minHeight: theme.metrics.touchMin)
                .background(
                    isDark ? theme.colors.hudManeuverBg : theme.colors.surfaceInversePill,
                    in: shape
                )
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

private struct AtlasHomeShellView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    let isDark: Bool

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let questEyebrow = isDark ? store.atlasMap.questEyebrowDark : store.atlasMap.questEyebrowLight
        let questTitle = isDark ? store.atlasMap.questTitleDark : store.atlasMap.questTitleLight
        let questSubtitle = isDark ? store.atlasMap.questSubtitleDark : store.atlasMap.questSubtitleLight
        let questPrimaryMeta = isDark ? store.atlasMap.questPrimaryMetaDark : store.atlasMap.questPrimaryMetaLight
        let questSecondaryMeta = isDark ? store.atlasMap.questSecondaryMetaDark : store.atlasMap.questSecondaryMetaLight
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let dockShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let privacyFooter = store.atlasMap.privacyZoneMasked ? "Privacy Zone скрыта" : "Privacy Zone не задана"

        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                TraVerseMapViewportBackdrop(
                    context: store.makeMapViewportContext(for: .atlasCorridor),
                    provider: store.mapViewportProvider
                )
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .overlay(alignment: .top) {
                        VStack(spacing: theme.metrics.spacingSm) {
                            TvTopFloatingBar(
                                title: "\(store.atlasMap.locationTitle) · \(store.atlasMap.unlockedPercent)% · \(store.atlasMap.unlockedHexCount) H3",
                                leadingIcon: .hexagon,
                                actions: [
                                    TvFloatingBarAction(id: "layers", icon: .layers, accessibilityLabel: "Слои рельефа") {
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

                                ThemeToggleChip(label: isDark ? "НОЧЬ ☾" : "ДЕНЬ ☀", isDark: isDark) {
                                    store.setThemePreference(isDark ? .light : .dark)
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
            }

            // Compact symmetric Quest Dock (+25% map breathing room, 0 quick-action clutter)
            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                if store.atlasMap.isLoading {
                    TvLoadingSkeleton(lineCount: 3)
                } else {
                    let effectiveSubtitle = store.atlasMap.questOriginNotice ?? questSubtitle
                    VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                        HStack(spacing: theme.metrics.spacingSm) {
                            Text(questEyebrow)
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.hudMetricAccent)
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)
                            Spacer(minLength: theme.metrics.spacingXs)
                            Text(questSecondaryMeta)
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkMuted)
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)
                        }

                        Text(questTitle)
                            .tvTextStyle(theme.typography.headingH2)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.85)
                            .frame(maxWidth: .infinity, alignment: .leading)

                        HStack(spacing: theme.metrics.spacingSm) {
                            Text(questPrimaryMeta)
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.hudMetricAccent)
                                .lineLimit(1)
                                .minimumScaleFactor(0.85)
                            Spacer(minLength: theme.metrics.spacingXs)
                            Text(effectiveSubtitle)
                                .tvTextStyle(theme.typography.bodyCaption)
                                .foregroundStyle(theme.colors.inkSecondary)
                                .lineLimit(1)
                                .minimumScaleFactor(0.85)
                        }
                    }
                    .padding(theme.metrics.spacingMd)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(theme.colors.surfaceAtlasCard, in: cardShape)
                    .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
                }

                if let error = store.atlasMap.errorMessage {
                    TvToast(message: error, tone: .error)
                }

                HStack(spacing: theme.metrics.spacingSm) {
                    let ctaTitle = store.atlasMap.questEstimatedMinutes > 0
                        ? "НАЧАТЬ КВЕСТ · \(store.atlasMap.questEstimatedMinutes) МИН"
                        : "НАЧАТЬ КВЕСТ"
                    TvPrimaryButton(
                        title: ctaTitle,
                        state: store.atlasMap.isRoutingInProgress ? .loading : .default
                    ) {
                        store.startQuestRide(questTitle: questTitle)
                    }

                    if store.onRegenerateQuest != nil {
                        Button {
                            store.regenerateQuest()
                        } label: {
                            TvIconView(.refresh, size: theme.metrics.spacingLg, color: theme.colors.inkPrimary)
                                .frame(width: theme.metrics.touchHudSecondary, height: theme.metrics.touchHudSecondary)
                                .background(theme.colors.surfaceAtlasCard, in: cardShape)
                                .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
                        }
                        .buttonStyle(.plain)
                        .disabled(store.atlasMap.isRoutingInProgress)
                        .accessibilityLabel("Новый квест в туман")
                    }
                }

                if store.atlasMap.activeDownloadProgress < 1.0 {
                    TvSecondaryButton(title: "СКАЧАТЬ ОФЛАЙН-КАРТУ") {
                        store.navigate(to: .onboardingRegionPack)
                    }
                }

                Text("© OpenStreetMap contributors · \(privacyFooter)")
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(theme.colors.inkMuted)
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, theme.metrics.safeAreaSide)
            .padding(.top, theme.metrics.spacingMd)
            .padding(.bottom, theme.metrics.spacingMd)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceAtlasDock, in: dockShape)
            .overlay(dockShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
        }
        .background(theme.mapFog.ground.color)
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
                                parentLabel: store.backParentTitle,
                                title: "Офлайн-паки",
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
                            parentLabel: store.backParentTitle,
                            title: "0% открыто",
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
                                parentLabel: store.backParentTitle,
                                title: store.mapViewportProvider is LiveMapLibreViewportProvider ? "Рельеф · 3D" : "Рельеф · Hillshade",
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
