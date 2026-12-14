import SwiftUI
import TraVerseDesignSystem

public struct RideHudActiveSunlightView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let isPaused = store.activeRide.phase == .paused

        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                TraVerseMapViewportBackdrop(
                    context: store.makeMapViewportContext(for: .sunlightActiveRide),
                    provider: store.mapViewportProvider
                )
                    .frame(maxWidth: .infinity, minHeight: sizing.mapShortHeroHeight)
                    .overlay(alignment: .top) {
                        if let distanceText = store.activeRide.maneuverDistanceText,
                           let instructionText = store.activeRide.maneuverInstructionText {
                            TvManeuverBanner(
                                distanceText: distanceText,
                                instructionText: instructionText,
                                icon: store.activeRide.maneuverIcon
                            )
                            .padding(.horizontal, theme.metrics.safeAreaSide)
                            .padding(.top, theme.metrics.spacingMd)
                        }
                    }
                Spacer(minLength: 0)
            }

            VStack(spacing: theme.metrics.spacingSm) {
                TvStatusChip(
                    label: store.activeRide.isScreenLocked
                        ? "ЭКРАН ЗАБЛОКИРОВАН · НАЖМИ ЗАМОК"
                        : (isPaused ? "ПАУЗА · WAL 1 ГЦ СОХРАНЁН" : "ЗАПИСЬ · ОФЛАЙН · WAL 1 ГЦ"),
                    state: isPaused ? .paused : .active
                )

                // INVARIANT: SunlightHUD dock is strictly opaque (no blur/glass) for outdoor direct sunlight contrast.
                TvTactileDock(
                    showGrabHandle: false,
                    surfacePreference: store.surfaceGlassPreference,
                    overrideReduceTransparency: store.overrideReduceTransparency
                ) {
                    VStack(spacing: theme.metrics.spacingMd) {
                        TvInverseHeaderPill(
                            title: isPaused ? "ЗАЕЗД НА ПАУЗЕ · ОФЛАЙН" : "АКТИВНЫЙ ЗАЕЗД · ОФЛАЙН",
                            value: store.activeRide.elapsedFormatted
                        )

                        HStack(spacing: theme.metrics.spacingLg) {
                            TvMetricCell(
                                value: store.activeRide.distanceKmFormatted,
                                unit: "КМ",
                                label: "ДИСТАНЦИЯ",
                                accent: .primary
                            )
                            TvMetricCell(
                                value: store.activeRide.avgSpeedKmhFormatted,
                                unit: "КМ/Ч",
                                label: "СРЕДНЯЯ",
                                accent: .primary
                            )
                        }

                        HStack(spacing: theme.metrics.spacingLg) {
                            TvMetricCell(
                                value: store.activeRide.newHexesFormatted,
                                unit: "H3",
                                label: "НОВЫХ ГЕКСОВ",
                                accent: .cobalt
                            )
                            TvMetricCell(
                                value: store.activeRide.toQuestGoalKmFormatted,
                                unit: "КМ",
                                label: "ДО ЦЕЛИ КВЕСТА",
                                accent: .red
                            )
                        }

                        TvTactileScrubber(
                            value: store.activeRide.progressFraction,
                            valueLabel: store.activeRide.targetDurationLabel,
                            accessibilityLabel: "Прогресс заезда",
                            onValueChange: { store.updateRideProgressScrubber($0) }
                        )
                        .disabled(store.activeRide.isScreenLocked)

                        HStack(spacing: theme.metrics.spacing3xl) {
                            TvRoundHudButton(
                                icon: .lock,
                                role: .secondary,
                                accessibilityLabel: store.activeRide.isScreenLocked ? "Разблокировать экран" : "Блокировка экрана"
                            ) {
                                store.toggleRideScreenLock()
                            }

                            TvRoundHudButton(
                                icon: isPaused ? .play : .pause,
                                role: .primary,
                                accessibilityLabel: isPaused ? "Продолжить запись" : "Пауза записи"
                            ) {
                                store.toggleRidePause()
                            }
                            .disabled(store.activeRide.isScreenLocked || store.activeRide.phase == .finalizing)

                            TvRoundHudButton(
                                icon: .voice,
                                role: .secondary,
                                accessibilityLabel: store.activeRide.isVoiceGuidanceEnabled ? "Выключить голос" : "Включить голос"
                            ) {
                                store.toggleRideVoiceGuidance()
                            }
                            .disabled(store.activeRide.isScreenLocked)
                        }
                        .frame(maxWidth: .infinity)

                        if let errorMessage = store.activeRide.errorMessage {
                            TvToast(message: errorMessage, tone: .error)
                        }

                        if isPaused || store.activeRide.phase == .finalizing {
                            TvPrimaryButton(
                                title: "ЗАВЕРШИТЬ ЗАЕЗД",
                                state: store.activeRide.phase == .finalizing ? .loading : .default
                            ) {
                                store.finishActiveRide()
                            }
                            .disabled(store.activeRide.isScreenLocked || store.activeRide.phase == .finalizing)
                        }
                    }
                }
            }
        }
        .background(theme.colors.surfaceBase)
    }
}

public struct RideHudGpsLostTunnelView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let formattedWalPoints = Self.formatRussianInteger(store.activeRide.walSavedPointsCount)

        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                TraVerseMapViewportBackdrop(
                    context: store.makeMapViewportContext(for: .tunnelGpsLost),
                    provider: store.mapViewportProvider
                )
                    .frame(maxWidth: .infinity, minHeight: sizing.mapShortHeroHeight)
                    .overlay(alignment: .top) {
                        TvAlertBanner(
                            title: "СЛАБЫЙ GPS · ТОННЕЛЬ (< 300 М)",
                            message: "WAL-журнал сохранён. Трек восстановится автоматически на выезде без телепортаций.",
                            icon: .signalLost
                        )
                        .padding(.horizontal, theme.metrics.safeAreaSide)
                        .padding(.top, theme.metrics.spacingMd)
                    }
                Spacer(minLength: 0)
            }

            VStack(spacing: theme.metrics.spacingSm) {
                TvStatusChip(label: "НЕТ GPS · ТОННЕЛЬ · WAL OK", state: .signalLost)

                TvTactileDock(
                    showGrabHandle: false,
                    surfacePreference: store.surfaceGlassPreference,
                    overrideReduceTransparency: store.overrideReduceTransparency
                ) {
                    VStack(spacing: theme.metrics.spacingMd) {
                        TvInverseHeaderPill(
                            title: "WAL 1 ГЦ · ТОННЕЛЬ \(store.activeRide.tunnelLengthMeters) М",
                            value: store.activeRide.tunnelElapsedFormatted
                        )

                        HStack(spacing: theme.metrics.spacingLg) {
                            TvMetricCell(
                                value: store.activeRide.tunnelDistanceKmFormatted,
                                unit: "КМ",
                                label: "ДИСТАНЦИЯ",
                                accent: .primary
                            )
                            TvMetricCell(
                                value: store.activeRide.filteredDriftMetersText,
                                unit: "М",
                                label: "ДРЕЙФ ОТСЕЯН",
                                accent: .red
                            )
                        }

                        TvLeaderRow(label: "СОХРАНЕНО НА ДИСК", value: "\(formattedWalPoints) ТОЧЕК · FSYNC OK")
                        TvLeaderRow(label: "АВТО-ВОССТАНОВЛЕНИЕ", value: "GRIDPATH < 300 М", accent: .cobalt)

                        if let errorMessage = store.activeRide.errorMessage {
                            TvToast(message: errorMessage, tone: .error)
                        }

                        TvPrimaryButton(
                            title: "ЗАВЕРШИТЬ ЗАЕЗД",
                            state: store.activeRide.phase == .finalizing ? .loading : .default
                        ) {
                            store.finishActiveRide()
                        }
                        .disabled(store.activeRide.isScreenLocked || store.activeRide.phase == .finalizing)

                        TvSecondaryButton(title: "ВЕРНУТЬСЯ В HUD") {
                            store.navigate(to: .rideHudActiveSunlight)
                        }
                    }
                }
            }
        }
        .background(theme.colors.surfaceBase)
    }

    private static func formatRussianInteger(_ value: Int) -> String {
        let formatter = NumberFormatter()
        formatter.numberStyle = .decimal
        formatter.groupingSeparator = " "
        return formatter.string(from: NSNumber(value: value)) ?? "\(value)"
    }
}

public struct PostRideAntiCheatView: View {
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
                    context: store.makeMapViewportContext(for: .antiCheatQuarantine),
                    provider: store.mapViewportProvider
                )
                    .frame(maxWidth: .infinity, minHeight: sizing.mapShortHeroHeight)
                    .overlay(alignment: .top) {
                        TvTopFloatingBar(
                            title: "ФИНИШ · ПРОВЕРКА ТРЕКА",
                            leadingIcon: .hexagon,
                            actions: [
                                TvFloatingBarAction(id: "layers", icon: .layers, accessibilityLabel: "Слои") {},
                                TvFloatingBarAction(id: "recenter", icon: .recenter, accessibilityLabel: "Центрировать") {},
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
                    TvInverseHeaderPill(
                        title: "ЗАСЧИТАНО В АТЛАС",
                        value: "\(store.postRide.acceptedDistanceKm) КМ · +\(store.postRide.acceptedHexCount) ГЕКС"
                    )

                    if store.postRide.hasQuarantinedSegments {
                        let quarantineMessage: String = {
                            if let tailKm = store.postRide.quarantinedTailKm,
                               let speedKmh = store.postRide.quarantinedSpeedKmh {
                                return "Последние \(tailKm) км (ср. \(speedKmh) км/ч по ровному профилю SRTM) исключены из Fog of War. Основной заезд (\(store.postRide.acceptedDistanceKm) км · +\(store.postRide.acceptedHexCount) гекс) полностью сохранён."
                            }
                            return "Исключено подозрительных сегментов: \(max(1, store.postRide.quarantinedSegmentCount)). Основной заезд (\(store.postRide.acceptedDistanceKm) км · +\(store.postRide.acceptedHexCount) гекс) полностью сохранён."
                        }()
                        let quarantineValue: String = {
                            if let tailKm = store.postRide.quarantinedTailKm,
                               let speedKmh = store.postRide.quarantinedSpeedKmh {
                                return "\(tailKm) КМ · \(speedKmh) КМ/Ч"
                            }
                            return "\(max(1, store.postRide.quarantinedSegmentCount)) СЕГМ."
                        }()

                        TvWarningActionCard(
                            title: "КАРАНТИН СЕГМЕНТА · SUSPECTED_MOTORIZED",
                            message: quarantineMessage,
                            primaryActionLabel: "Оставить обрезку",
                            secondaryActionLabel: "Это был спуск",
                            onPrimaryAction: { store.keepQuarantinedTrim() },
                            onSecondaryAction: { store.overrideQuarantinedDescent() }
                        )

                        TvLeaderRow(
                            label: "ОТКРЫТО НОВЫХ ГЕКСОВ",
                            value: "+\(store.postRide.acceptedHexCount) H3 RES 10",
                            accent: .cobalt
                        )

                        TvLeaderRow(
                            label: "ХВОСТ В КАРАНТИНЕ",
                            value: quarantineValue,
                            accent: .red
                        )
                    } else {
                        TvStatusBanner(
                            title: "ТРЕК ПРОВЕРЕН · 100% ЧИСТЫЙ ЗАЕЗД",
                            message: "Подозрительных авто-сегментов не обнаружено. Все открытые гексы (\(store.postRide.acceptedDistanceKm) км · +\(store.postRide.acceptedHexCount) H3) полностью засчитаны в Атлас.",
                            tone: .success
                        )

                        if store.postRide.integrity == .userOverriddenDescent {
                            TvToast(message: "Спуск подтверждён райдером · хвост возвращён в трек", tone: .info)
                        }

                        TvLeaderRow(
                            label: "ОТКРЫТО НОВЫХ ГЕКСОВ",
                            value: "+\(store.postRide.acceptedHexCount) H3 RES 10",
                            accent: .cobalt
                        )
                    }

                    if let errorMessage = store.postRide.errorMessage {
                        TvToast(message: errorMessage, tone: .error)
                    }

                    TvPrimaryButton(title: "СОХРАНИТЬ И ОТКРЫТКА 9:16") {
                        store.navigate(to: .postRideShareCard)
                    }
                }
            }
        }
        .background(theme.colors.surfaceBase)
    }
}

public struct PostRideShareCardView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        TraVerseScrollableColumn {
            TvInverseHeaderPill(title: "ОТКРЫТКА ФИНИША · 9:16", value: "ДОМ СКРЫТ")

                VStack(spacing: 0) {
                    ZStack(alignment: .bottom) {
                        TraVerseMapViewportBackdrop(
                            context: store.makeMapViewportContext(for: .sharePostcard),
                            provider: store.mapViewportProvider
                        )
                            .frame(maxWidth: .infinity, minHeight: sizing.postcardMapHeight, maxHeight: sizing.postcardMapHeight)
                            .overlay(alignment: .bottomLeading) {
                                Text("PRIVACY ZONE")
                                    .tvTextStyle(theme.typography.monoCapsule)
                                    .foregroundStyle(theme.colors.inkPrimary)
                                    .padding(.horizontal, theme.metrics.spacingSm)
                                    .padding(.vertical, theme.metrics.spacingXs)
                                    .background(theme.colors.surfaceDock, in: pillShape)
                                    .overlay(pillShape.strokeBorder(theme.colors.borderFocus, lineWidth: sizing.hairline))
                                    .padding(.leading, theme.metrics.spacing3xl)
                                    .padding(.bottom, theme.metrics.spacing3xl + theme.metrics.spacing2xl)
                            }

                        TvOverlayBadge(
                            leadingText: "Privacy Zone скрыта",
                            trailingText: "© OpenStreetMap contributors",
                            icon: .shield,
                            surfacePreference: store.surfaceGlassPreference,
                            overrideReduceTransparency: store.overrideReduceTransparency
                        )
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .padding(.bottom, theme.metrics.spacingMd)
                    }

                    VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                        Text("+\(store.postRide.postcardHeroHexes) ГЕКСА · \(store.postRide.acceptedDistanceKm) КМ")
                            .tvTextStyle(theme.typography.displayHero)
                            .foregroundStyle(theme.colors.accentAmber)
                            .fixedSize(horizontal: false, vertical: true)

                        Text(store.postRide.districtSummaryTitle)
                            .tvTextStyle(theme.typography.headingH2)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .fixedSize(horizontal: false, vertical: true)

                        HStack(spacing: theme.metrics.spacingSm) {
                            Text("TRAVERSE · TRAVERSE.BIKE")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkMuted)
                            Spacer(minLength: theme.metrics.spacingSm)
                            Text("H3 RES 10 ATLAS")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.accentCorridor)
                        }

                        Text("Зона «\(store.postRide.privacyZoneName)» скрыта (jitter 50–150 м) · 100% локально")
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

                if !store.postRide.isSocialShareEligible {
                    TvStatusBanner(
                        title: "APPLE 5.1.3 · HEALTHKIT ОГРАНИЧЕНИЕ",
                        message: "Треки, импортированные из Apple HealthKit, нельзя публиковать во внешние соцсети.",
                        tone: .info
                    )
                } else if let errorMessage = store.postRide.errorMessage {
                    TvToast(message: errorMessage, tone: .info)
                }

                let shareButtonState: TvPrimaryButtonState = {
                    if !store.postRide.isSocialShareEligible { return .disabled }
                    if store.postRide.isPreparingExport { return .loading }
                    return .default
                }()

                if dynamicTypeSize.isAccessibilitySize {
                    VStack(spacing: theme.metrics.spacingSm) {
                        TvPrimaryButton(
                            title: "ПОДЕЛИТЬСЯ",
                            state: shareButtonState
                        ) {
                            store.confirmPostcardShare()
                        }
                        TvSecondaryButton(title: "В АТЛАС") {
                            store.dismissPostcardToAtlas()
                        }
                    }
                } else {
                    HStack(spacing: theme.metrics.spacingSm) {
                        TvPrimaryButton(
                            title: "ПОДЕЛИТЬСЯ",
                            state: shareButtonState
                        ) {
                            store.confirmPostcardShare()
                        }
                        TvSecondaryButton(title: "В АТЛАС") {
                            store.dismissPostcardToAtlas()
                        }
                        .frame(maxWidth: sizing.compactPillMinWidth * 2)
                    }
                }
        }
    }
}
