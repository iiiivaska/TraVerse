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
    @State private var pendingDeletePack: RegionPackManagerItemSnapshot?
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let manager = store.regionPackManager
        let hasPro = store.effectiveHasProAccess

        TraVerseScrollableColumn {
            TraVerseNavigationBackBar(
                parentLabel: store.backParentTitle,
                title: "Офлайн-паки",
                trailingBadge: store.isDevProUnlockActive ? "DEV PRO" : nil,
                onBack: { store.navigateBack() }
            )

            TvInverseHeaderPill(
                title: "ОФЛАЙН-ПАКИ · VALHALLA ON-DEVICE",
                value: hasPro
                    ? "PRO · БЕЗЛИМИТ"
                    : "FREE · \(manager.downloadedPackCount)/\(RegionPackManagerSnapshot.freeMaxDownloadedPacks) ПАК"
            )

            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                TvLeaderRow(
                    label: "ГЛОБАЛЬНАЯ КАРТА Z0–Z6",
                    value: "ВСТРОЕНА · 2.2 МБ",
                    accent: .cobalt
                )
                Text("Весь мир виден офлайн на любом масштабе. Скачайте региональный пак для детальных улиц, велодорожек и офлайн-роутинга Valhalla.")
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(theme.colors.inkSecondary)
            }
            .padding(theme.metrics.spacingMd)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceAtlasCard, in: cardShape)
            .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))

            if !hasPro, let limitMessage = manager.freeLimitBannerMessage {
                TvStatusBanner(
                    title: manager.homePackCooldownDaysRemaining != nil
                        ? "ОГРАНИЧЕНИЕ FREE · COOLDOWN \(manager.homePackCooldownDaysRemaining ?? 1) ДН."
                        : "ЛИМИТ FREE · 1 СКАЧАННЫЙ РЕГИОН",
                    message: limitMessage,
                    tone: .amber
                )
                TvSecondaryButton(title: "ОТКРЫТЬ БЕЗЛИМИТ В TRAVERSE PRO") {
                    store.navigate(to: .paywallProOffer)
                }
            }

            if let errorMessage = manager.errorMessage {
                TvToast(message: errorMessage, tone: .error)
            }

            Text("ДОСТУПНЫЕ РЕГИОНЫ (\(manager.packs.count))")
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkMuted)

            ForEach(manager.packs) { pack in
                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    HStack(alignment: .top, spacing: theme.metrics.spacingSm) {
                        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                            Text(pack.displayName)
                                .tvTextStyle(theme.typography.headingH2)
                                .foregroundStyle(theme.colors.inkPrimary)
                            Text(packSubtitle(for: pack))
                                .tvTextStyle(theme.typography.bodyCaption)
                                .foregroundStyle(theme.colors.inkSecondary)
                        }
                        Spacer(minLength: theme.metrics.spacingXs)
                        if pack.isActive {
                            Text("АКТИВНЫЙ")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkInverse)
                                .padding(.horizontal, theme.metrics.spacingSm)
                                .padding(.vertical, theme.metrics.spacingXs)
                                .background(theme.colors.surfaceInversePill, in: pillShape)
                        } else if pack.isDownloaded {
                            Text("УСТАНОВЛЕН")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.accentCorridor)
                                .padding(.horizontal, theme.metrics.spacingSm)
                                .padding(.vertical, theme.metrics.spacingXs)
                                .background(theme.colors.surfaceBase, in: pillShape)
                                .overlay(pillShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
                        } else if !hasPro && pack.isHomePack {
                            Text("ДОМАШНИЙ")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.hudMetricAccent)
                                .padding(.horizontal, theme.metrics.spacingSm)
                                .padding(.vertical, theme.metrics.spacingXs)
                                .background(theme.colors.surfaceBase, in: pillShape)
                                .overlay(pillShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
                        }
                    }

                    if pack.isDownloading {
                        ProgressView(value: pack.downloadFraction, total: 1.0)
                            .tint(theme.colors.accentCorridor)
                        HStack {
                            Text("Загрузка… \(Int((pack.downloadFraction * 100.0).rounded()))%")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkSecondary)
                            Spacer()
                            Button("ОТМЕНИТЬ") {
                                store.cancelManagedRegionPackDownload(packId: pack.packId)
                            }
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(theme.colors.accentTimerRed)
                        }
                    } else if pack.isDownloaded {
                        HStack(spacing: theme.metrics.spacingSm) {
                            if !pack.isActive {
                                TvPrimaryButton(title: "СДЕЛАТЬ АКТИВНЫМ") {
                                    Task { await store.activateManagedRegionPack(packId: pack.packId) }
                                }
                            }
                            TvSecondaryButton(title: "УДАЛИТЬ С ДИСКА") {
                                pendingDeletePack = pack
                            }
                        }
                    } else {
                        TvPrimaryButton(title: "СКАЧАТЬ · \(pack.sizeLabel)") {
                            Task { await store.downloadManagedRegionPack(packId: pack.packId) }
                        }
                    }
                }
                .padding(theme.metrics.spacingMd)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(pack.isActive ? theme.colors.surfaceAtlasDock : theme.colors.surfaceAtlasCard, in: cardShape)
                .overlay(
                    cardShape.strokeBorder(
                        pack.isActive ? theme.colors.borderStrong : theme.colors.borderAtlasSubtle,
                        lineWidth: sizing.hairline
                    )
                )
            }

            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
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
            .padding(theme.metrics.spacingMd)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceAtlasDock, in: cardShape)
            .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
        }
        .alert(
            "Удалить «\(pendingDeletePack?.displayName ?? "")» с диска?",
            isPresented: Binding(
                get: { pendingDeletePack != nil },
                set: { if !$0 { pendingDeletePack = nil } }
            ),
            presenting: pendingDeletePack
        ) { target in
            Button("Удалить", role: .destructive) {
                pendingDeletePack = nil
                Task { await store.deleteManagedRegionPack(packId: target.packId) }
            }
            Button("Отмена", role: .cancel) {
                pendingDeletePack = nil
            }
        } message: { target in
            Text("Файлы карты и роутинга (\(target.sizeLabel)) будут удалены. Заезды и открытые гексы H3 сохранятся. На Free домашний регион и 30-дневное окно смены сохраняются.")
        }
        .fileExporter(
            isPresented: $savingPersonalRoute,
            document: document,
            contentType: PersonalRouteDocument.contentType,
            defaultFilename: "route.gpx"
        ) { result in
            if case .failure = result { store.lastGpxExportError = "Не удалось сохранить личный GPX." }
        }
        .background(theme.colors.surfaceBase)
    }

    private func packSubtitle(for pack: RegionPackManagerItemSnapshot) -> String {
        let hexPart = pack.hexCount > 0 ? " · \(pack.hexCount) гексов" : ""
        return "\(pack.sizeLabel)\(hexPart) · \(pack.packId)"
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
