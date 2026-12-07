#if canImport(SwiftUI)
import SwiftUI
import TraVerseDesignSystem

public enum TvCatalogDynamicTypePreset: String, CaseIterable, Sendable, Equatable, Identifiable {
    case standard = "100%"
    case large = "135%"
    case accessibility200 = "200%"

    public var id: String { rawValue }

    public var dynamicTypeSize: DynamicTypeSize {
        switch self {
        case .standard: return .large
        case .large: return .xxxLarge
        case .accessibility200: return .accessibility3
        }
    }
}

public enum TvCatalogLocalePreset: String, CaseIterable, Sendable, Equatable, Identifiable {
    case ru = "RU"
    case ruDeStress = "RU/DE"

    public var id: String { rawValue }
}

public struct TvDesignSystemCatalogView: View {
    @State private var selectedMode: TvThemeMode
    @State private var surfacePreference: TvSurfaceGlassPreference
    @State private var forceReduceTransparency: Bool
    @State private var dynamicTypePreset: TvCatalogDynamicTypePreset
    @State private var localePreset: TvCatalogLocalePreset
    @State private var pillSelection: TvPillSelection = .left
    @State private var scrubberValue: Double = 0.62
    @State private var selectedTier: Int = 0

    public init(
        initialMode: TvThemeMode = .atlasLight,
        initialSurfacePreference: TvSurfaceGlassPreference = .ios26Glass,
        forceReduceTransparency: Bool = false,
        initialDynamicTypePreset: TvCatalogDynamicTypePreset = .standard,
        initialLocalePreset: TvCatalogLocalePreset = .ru
    ) {
        self._selectedMode = State(initialValue: initialMode)
        self._surfacePreference = State(initialValue: initialSurfacePreference)
        self._forceReduceTransparency = State(initialValue: forceReduceTransparency)
        self._dynamicTypePreset = State(initialValue: initialDynamicTypePreset)
        self._localePreset = State(initialValue: initialLocalePreset)
    }

    public var activeTheme: TvTheme {
        TvTheme.resolve(selectedMode)
    }

    public var resolvedGlassRecipe: TvGlassSurfaceRecipe {
        TvGlassSurfaceRecipe.resolve(
            themeMode: selectedMode,
            preference: surfacePreference,
            reduceTransparency: forceReduceTransparency
        )
    }

    public var body: some View {
        let theme = activeTheme
        ScrollView {
            VStack(alignment: .leading, spacing: theme.metrics.spacing2xl) {
                headerSection(theme: theme)
                controlsPanel(theme: theme)
                TvDesignSystemShowcaseBoard(
                    mode: selectedMode,
                    surfacePreference: surfacePreference,
                    reduceTransparency: forceReduceTransparency,
                    localePreset: localePreset,
                    pillSelection: $pillSelection,
                    scrubberValue: $scrubberValue,
                    selectedTier: $selectedTier
                )
            }
            .padding(.horizontal, theme.metrics.safeAreaSide)
            .padding(.top, theme.metrics.spacingLg)
            .padding(.bottom, theme.metrics.safeAreaBottom)
        }
        .background(theme.colors.surfaceBase)
        .tvTheme(theme)
        .dynamicTypeSize(dynamicTypePreset.dynamicTypeSize)
    }

    private func headerSection(theme: TvTheme) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            TvInverseHeaderPill(
                title: "DESIGN SYSTEM · V0.2.0",
                value: "147 TOKENS · 23 TV*"
            )

            Text("TraVerse Design System Catalog")
                .tvTextStyle(theme.typography.headingH1)
                .foregroundStyle(theme.colors.inkPrimary)

            Text("23 domain-neutral SwiftUI primitives across AtlasLight, AtlasDark, SunlightHUD, RU/DE wrap, and 200% Dynamic Type.")
                .tvTextStyle(theme.typography.bodyRegular)
                .foregroundStyle(theme.colors.inkSecondary)
        }
    }

    private func controlsPanel(theme: TvTheme) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            Text("THEME MODE")
                .tvTextStyle(theme.typography.monoLabel)
                .foregroundStyle(theme.colors.inkMuted)

            HStack(spacing: theme.metrics.spacingSm) {
                ForEach(TvThemeMode.allCases) { mode in
                    Button(action: { selectedMode = mode }) {
                        Text(mode.displayName)
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(
                                selectedMode == mode ? theme.colors.inkInverse : theme.colors.inkPrimary
                            )
                            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                            .background(
                                selectedMode == mode ? theme.colors.surfaceInversePill : theme.colors.surfaceCard,
                                in: RoundedRectangle(cornerRadius: theme.metrics.radiusMd)
                            )
                    }
                    .buttonStyle(.plain)
                }
            }

            HStack(spacing: theme.metrics.spacingSm) {
                ForEach(TvCatalogDynamicTypePreset.allCases) { preset in
                    Button(action: { dynamicTypePreset = preset }) {
                        Text("Scale \(preset.rawValue)")
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(
                                dynamicTypePreset == preset ? theme.colors.inkInverse : theme.colors.inkPrimary
                            )
                            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                            .background(
                                dynamicTypePreset == preset ? theme.colors.surfaceInversePill : theme.colors.surfaceCard,
                                in: RoundedRectangle(cornerRadius: theme.metrics.radiusMd)
                            )
                    }
                    .buttonStyle(.plain)
                }
            }

            TvPillSwitcher(
                leftTitle: "RU STANDARD",
                rightTitle: "RU/DE STRESS",
                selection: localePreset == .ru ? .left : .right,
                onSelect: { sel in
                    localePreset = sel == .left ? .ru : .ruDeStress
                }
            )

            Toggle(isOn: $forceReduceTransparency) {
                Text("Simulate Reduce Transparency")
                    .tvTextStyle(theme.typography.bodyMedium)
                    .foregroundStyle(theme.colors.inkPrimary)
            }
            .tint(theme.colors.accentCorridor)
        }
        .padding(theme.metrics.spacingLg)
        .tvSurfaceGlass(
            role: .dock,
            cornerRadius: theme.metrics.radiusXl,
            preference: surfacePreference,
            overrideReduceTransparency: forceReduceTransparency
        )
    }
}

public struct TvDesignSystemShowcaseBoard: View {
    private let mode: TvThemeMode
    private let surfacePreference: TvSurfaceGlassPreference
    private let reduceTransparency: Bool
    private let localePreset: TvCatalogLocalePreset
    @Binding private var pillSelection: TvPillSelection
    @Binding private var scrubberValue: Double
    @Binding private var selectedTier: Int

    public init(
        mode: TvThemeMode,
        surfacePreference: TvSurfaceGlassPreference = .opaqueFallback,
        reduceTransparency: Bool = false,
        localePreset: TvCatalogLocalePreset = .ru,
        pillSelection: Binding<TvPillSelection> = .constant(.left),
        scrubberValue: Binding<Double> = .constant(0.62),
        selectedTier: Binding<Int> = .constant(0)
    ) {
        self.mode = mode
        self.surfacePreference = surfacePreference
        self.reduceTransparency = reduceTransparency
        self.localePreset = localePreset
        self._pillSelection = pillSelection
        self._scrubberValue = scrubberValue
        self._selectedTier = selectedTier
    }

    private var isStress: Bool { localePreset == .ruDeStress }

    public var body: some View {
        let theme = TvTheme.resolve(mode)
        VStack(alignment: .leading, spacing: theme.metrics.spacing2xl) {
            section1Controls(theme: theme)
            section2NavigationAndCards(theme: theme)
            section3HudAndOverlays(theme: theme)
            section4States(theme: theme)
        }
        .tvTheme(theme)
    }

    public var twoColumnBody: some View {
        let theme = TvTheme.resolve(mode)
        return HStack(alignment: .top, spacing: theme.metrics.spacingXl) {
            VStack(alignment: .leading, spacing: theme.metrics.spacing2xl) {
                section1Controls(theme: theme)
                section3HudAndOverlays(theme: theme)
            }
            .frame(maxWidth: .infinity, alignment: .topLeading)

            VStack(alignment: .leading, spacing: theme.metrics.spacing2xl) {
                section2NavigationAndCards(theme: theme)
                section4States(theme: theme)
            }
            .frame(maxWidth: .infinity, alignment: .topLeading)
        }
        .tvTheme(theme)
    }

    private func sectionHeader(_ title: String, theme: TvTheme) -> some View {
        Text(title)
            .tvTextStyle(theme.typography.monoLabel)
            .foregroundStyle(theme.colors.inkMuted)
    }

    private func section1Controls(theme: TvTheme) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            sectionHeader("01 · CONTROLS (7 COMPONENTS)", theme: theme)

            TvPrimaryButton(
                title: isStress ? "KOSTENLOS FORTFAHREN · НАЧАТЬ МАРШРУТ" : "НАЧАТЬ МАРШРУТ",
                state: .default
            )
            TvPrimaryButton(
                title: isStress ? "VORBEREITUNG LÄUFT…" : "ПОДГОТОВКА МАРШРУТА…",
                state: .loading
            )
            TvPrimaryButton(
                title: isStress ? "NICHT VERFÜGBAR · НЕТ СИГНАЛА" : "НЕДОСТУПНО",
                state: .disabled
            )
            TvSecondaryButton(
                title: isStress ? "GPX-DATEI LOKAL EXPORTIEREN" : "ЭКСПОРТ .GPX",
                state: .default
            )
            TvSecondaryButton(
                title: "ЭКСПОРТ НЕДОСТУПЕН",
                state: .disabled
            )

            HStack(spacing: theme.metrics.spacingMd) {
                TvRoundHudButton(icon: .pause, role: .primary, accessibilityLabel: "Pause")
                TvRoundHudButton(icon: .lock, role: .secondary, accessibilityLabel: "Lock")
                TvRoundHudButton(icon: .voice, role: .secondary, accessibilityLabel: "Voice")
                TvRoundHudButton(icon: .plus, role: .secondary, accessibilityLabel: "Marker")
            }

            TvPillSwitcher(
                leftTitle: isStress ? "KARTE · АТЛАС" : "АТЛАС",
                rightTitle: isStress ? "HÖHENPROFIL · РЕЛЬЕФ" : "РЕЛЬЕФ",
                selection: pillSelection,
                onSelect: { pillSelection = $0 }
            )

            TvTactileScrubber(
                value: scrubberValue,
                valueLabel: "\(Int(round(15 + scrubberValue * 75))) МИН",
                accessibilityLabel: "Duration",
                onValueChange: { scrubberValue = $0 }
            )

            TvInverseHeaderPill(
                title: isStress ? "ERKUNDET · ОТКРЫТО РАЙОНА" : "ОТКРЫТО РАЙОНА",
                value: "49% · 538 H3"
            )

            VStack(spacing: theme.metrics.spacingSm) {
                TvLeaderRow(
                    label: isStress ? "NEUE SEKTOREN · НОВЫХ ГЕКСОВ H3" : "НОВЫХ ГЕКСОВ H3",
                    value: "+15 H3",
                    accent: .cobalt
                )
                TvLeaderRow(
                    label: "ДИСТАНЦИЯ",
                    value: "18.4 КМ",
                    accent: .default
                )
                TvLeaderRow(
                    label: "ПОДЪЁМ",
                    value: "+240 М",
                    accent: .amber
                )
                TvLeaderRow(
                    label: "ИСКЛЮЧЕНО",
                    value: "4.2 КМ",
                    accent: .red
                )
            }
        }
    }

    private func section2NavigationAndCards(theme: TvTheme) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            sectionHeader("02 · NAVIGATION, CARDS & DOCK (6 COMPONENTS)", theme: theme)

            TvTopFloatingBar(
                title: isStress ? "ZENTRUM · ЦЕНТР АТЛАСА" : "АТЛАС · ЦЕНТР",
                leadingIcon: .hexagon,
                actions: [
                    TvFloatingBarAction(id: "layers", icon: .layers, accessibilityLabel: "Layers"),
                    TvFloatingBarAction(id: "recenter", icon: .recenter, accessibilityLabel: "Recenter")
                ],
                horizontalPadding: 0,
                surfacePreference: surfacePreference,
                overrideReduceTransparency: reduceTransparency
            )

            TvTactileDock(
                showGrabHandle: true,
                surfacePreference: surfacePreference,
                overrideReduceTransparency: reduceTransparency
            ) {
                TvInverseHeaderPill(title: "СВОДКА ПОЕЗДКИ", value: "14.20 КМ")
                Text("Матовая шторка с радиусом 24pt и обязательной непрозрачностью в SunlightHUD.")
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }

            TvMediaSummaryCard(
                eyebrow: isStress ? "OFFLINE BEREIT · 20 МИН · ОФЛАЙН ОК" : "МАРШРУТ · 20 МИН · ОФЛАЙН ОК",
                title: "Ботанический квартал",
                subtitle: "Утренний коридор к кромке тумана",
                primaryMeta: "6.8 КМ · +15 ГЕКСОВ H3",
                secondaryMeta: "ПРОФИЛЬ · ГОРОД",
                status: .ready,
                mediaTag: "Обзор ›"
            )

            TvMediaSummaryCard(
                eyebrow: "ЗАГРУЗКА ПАКЕТА · 68%",
                title: "Набережный контур",
                subtitle: "Ожидание офлайн-индекса маршрута",
                primaryMeta: "12.4 КМ · +28 ГЕКСОВ H3",
                secondaryMeta: "ОФЛАЙН-ОЧЕРЕДЬ",
                status: .downloading,
                mediaTag: "68%"
            )

            TvProfileSummaryCard(
                title: "Canyon Grizl CF 7",
                subtitle: "Профиль маршрутизации: Лёгкий гравий · По умолч.",
                badgeText: "1 428 КМ",
                metrics: [
                    TvProfileMetricItem(id: "m1", label: "ЦЕПЬ: 240/300 КМ", value: "80%", progress: 0.80, tone: .amber),
                    TvProfileMetricItem(id: "m2", label: "КОЛОДКИ: 1100/1500 КМ", value: "73%", progress: 0.73, tone: .green)
                ]
            )

            TvDownloadRowCard(
                title: "Амстердам и окрестности",
                subtitle: "68 МБ · Векторная карта + велограф + H3",
                actionLabel: "СКАЧАТЬ",
                state: .default,
                onAction: {}
            )
            TvDownloadRowCard(
                title: "Берлин · Центр",
                subtitle: "46 МБ из 68 МБ · Карта + граф + H3",
                actionLabel: "68%",
                state: .downloading,
                progress: 0.68
            )
            TvDownloadRowCard(
                title: "Мюнхен · Юг",
                subtitle: isStress ? "VERBINDUNG UNTERBROCHEN · Сеть прервана на 68%" : "Сеть прервана на 68% · Прогресс сохранён",
                actionLabel: "ПОВТОРИТЬ",
                state: .offlineError,
                progress: 0.68,
                onAction: {}
            )
            TvDownloadRowCard(
                title: "Утрехт · Восток",
                subtitle: "68 МБ · Активен офлайн (v2026.12)",
                actionLabel: "ГОТОВ",
                state: .installed
            )

            TvSelectableTierCard(
                title: "Годовой план",
                priceText: "$29.99 / год",
                subtitle: "~$2.50 / мес · Автопродление, отмена в любой момент",
                badgeText: "14 ДНЕЙ БЕСПЛАТНО · ЛУЧШИЙ ВЫБОР",
                badgeTone: .highlighted,
                isSelected: selectedTier == 0,
                onSelect: { selectedTier = 0 }
            )
            TvSelectableTierCard(
                title: "Месячный план",
                priceText: "$4.99 / мес",
                subtitle: "Помесячное продление · Без долгой привязки",
                badgeText: "ГИБКИЙ СЕЗОННЫЙ",
                badgeTone: .subtle,
                isSelected: selectedTier == 1,
                onSelect: { selectedTier = 1 }
            )
        }
    }

    private func section3HudAndOverlays(theme: TvTheme) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            sectionHeader("03 · MAP OVERLAYS & HUD (5 COMPONENTS)", theme: theme)

            TvManeuverBanner(
                distanceText: "150 М",
                instructionText: isStress ? "RECHTS ABBIEGEN · НАПРАВО НА НАБЕРЕЖНУЮ" : "НАПРАВО · НАБЕРЕЖНАЯ",
                icon: .turnRight
            )

            HStack(alignment: .top, spacing: theme.metrics.spacingMd) {
                TvMetricCell(value: "14.20", unit: "КМ", label: "ДИСТАНЦИЯ", accent: .primary)
                TvMetricCell(value: "018", unit: "H3", label: "НОВЫХ ГЕКСОВ", accent: .cobalt)
                TvMetricCell(value: "2.1", unit: "КМ", label: "ДО ЦЕЛИ", accent: .red)
            }

            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                TvStatusChip(label: isStress ? "AUFZEICHNUNG · ЗАПИСЬ · WAL 1 ГЦ" : "ЗАПИСЬ · ОФЛАЙН · WAL 1 ГЦ", state: .active)
                TvStatusChip(label: "ПАУЗА · ЗАПИСЬ ПРИОСТАНОВЛЕНА", state: .paused)
                TvStatusChip(label: "НЕТ GPS · ТОННЕЛЬ · WAL ОК", state: .signalLost)
            }

            TvOverlayBadge(
                leadingText: isStress ? "PRIVATSPHÄRE-ZONE SCHÜTZEN" : "Защитная зона скрыта",
                trailingText: "© OpenStreetMap contributors",
                icon: .shield,
                surfacePreference: surfacePreference,
                overrideReduceTransparency: reduceTransparency
            )

            TvWarningActionCard(
                title: "КАРАНТИН СЕГМЕНТА · АНОМАЛИЯ СКОРОСТИ",
                message: "Последние 4.2 км (ср. 64 км/ч по ровному профилю рельефа) исключены из слоя тумана. Основной трек полностью сохранён.",
                primaryActionLabel: isStress ? "ZUSCHNITT BEHALTEN · Оставить обрезку" : "Оставить обрезку",
                secondaryActionLabel: isStress ? "ABFAHRT BESTÄTIGEN · Это был спуск" : "Это был спуск"
            )
        }
    }

    private func section4States(theme: TvTheme) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            sectionHeader("04 · STATES (5 COMPONENTS)", theme: theme)

            TvStatusBanner(
                title: "ОФЛАЙН-РЕЖИМ · ЛОКАЛЬНЫЙ ГРАФ АКТИВЕН",
                message: "Локальный пакет «Амстердам» на устройстве: маршруты, туман и запись GPS работают на 100% без сети.",
                tone: .amber
            )

            TvAlertBanner(
                title: "СЛАБЫЙ GPS · ТОННЕЛЬ (< 300 М)",
                message: "WAL-журнал сохранён. Трек восстановится автоматически на выезде без телепортаций."
            )

            TvEmptyStateCard(
                eyebrow: "ХОЛОДНЫЙ СТАРТ · 0% ОТКРЫТО",
                title: "Твой мир ждёт первого открытия",
                message: "Раскрой прошлые поездки из локального архива .zip или выезжай на короткий 15-минутный маршрут прямо от дома.",
                primaryActionLabel: "Маршрут 15 мин (+8 H3)",
                secondaryActionLabel: "Импорт треков"
            )

            VStack(spacing: theme.metrics.spacingSm) {
                TvToast(message: "Недостаточно места (<150 МБ резерв WAL)", tone: .error)
                TvToast(message: "Экспорт .gpx и .zip архив сохранены локально", tone: .success)
                TvToast(message: "Пропущено 2 дубля из локального ZIP-архива", tone: .info)
            }

            TvLoadingSkeleton(lineCount: 4, overrideReduceMotion: true)
        }
    }
}
#endif
