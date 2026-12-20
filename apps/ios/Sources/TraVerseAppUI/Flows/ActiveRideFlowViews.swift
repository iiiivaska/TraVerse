import SwiftUI
import TraVerseDesignSystem
#if canImport(UIKit)
import UIKit
#endif
#if canImport(ImageIO)
import ImageIO
#endif

private struct ActiveRideHudShellView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ObservedObject var store: TraVerseUiStore
    let isNight: Bool

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let isPaused = store.activeRide.phase == .paused
        let bannerShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let iconBoxShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let dockShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let toggleShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let consoleBorder = isNight ? theme.colors.hudManeuverBg : theme.colors.borderStrong

        let headlineText: String = {
            if let dist = store.activeRide.maneuverDistanceText, !dist.isEmpty {
                return dist
            }
            if store.activeRide.toQuestGoalKmFormatted != "--" {
                return "\(store.activeRide.toQuestGoalKmFormatted) КМ · КВЕСТ"
            }
            return "ВПЕРЁД · В ТУМАН"
        }()

        let subtitleText: String = {
            let base = store.activeRide.maneuverInstructionText ?? store.atlasMap.questTitleLight
            return store.activeRide.isVoiceGuidanceEnabled ? base : "\(base) · БЕЗ ГОЛОСА"
        }()

        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                TraVerseMapViewportBackdrop(
                    context: store.makeMapViewportContext(for: .sunlightActiveRide),
                    provider: store.mapViewportProvider
                )
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .overlay(alignment: .top) {
                        // Strictly opaque amber-black maneuver banner (>11.3:1 contrast)
                        HStack(spacing: theme.metrics.spacingSm) {
                            TvIconView(
                                store.activeRide.maneuverIcon,
                                size: theme.metrics.spacing2xl,
                                color: theme.colors.hudManeuverBg
                            )
                            .frame(width: theme.metrics.touchHudSecondary, height: theme.metrics.touchHudSecondary)
                            .background(theme.colors.hudManeuverInk, in: iconBoxShape)

                            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                                Text(headlineText)
                                    .tvTextStyle(theme.typography.displayHudManeuver)
                                    .foregroundStyle(theme.colors.hudManeuverInk)
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.58)

                                Text(subtitleText.uppercased())
                                    .tvTextStyle(theme.typography.monoCapsule)
                                    .foregroundStyle(theme.colors.hudManeuverInk)
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.75)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)

                            Button {
                                store.toggleRideHudTheme()
                            } label: {
                                Text(isNight ? "☀" : "☾")
                                    .tvTextStyle(theme.typography.headingH2)
                                    .foregroundStyle(theme.colors.hudManeuverBg)
                                    .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                                    .background(theme.colors.hudManeuverInk, in: toggleShape)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(isNight ? "Дневной Sunlight HUD" : "Ночной HUD")
                        }
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .padding(.vertical, theme.metrics.spacingMd)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(theme.colors.hudManeuverBg, in: bannerShape)
                        .overlay(bannerShape.strokeBorder(theme.colors.hudManeuverInk, lineWidth: sizing.borderStrong))
                        .padding(.horizontal, theme.metrics.safeAreaSide)
                        .padding(.top, theme.metrics.spacingMd)
                    }
            }

            VStack(spacing: theme.metrics.spacingSm) {
                TvStatusChip(
                    label: store.activeRide.isScreenLocked
                        ? "ЭКРАН ЗАБЛОКИРОВАН · НАЖМИ ЗАМОК"
                        : (isPaused ? "ПАУЗА · WAL 1 ГЦ СОХРАНЁН" : "ЗАПИСЬ · ОФЛАЙН · 1 ГЦ WAL"),
                    state: isPaused ? .paused : .active
                )

                // INVARIANT: Sunlight & Night HUD console is strictly opaque (>12:1 contrast, 0 glass/blur, Tab Bar hidden).
                VStack(spacing: theme.metrics.spacingMd) {
                    // Hero 58pt Speed + 30pt Red Timer
                    HStack(alignment: .bottom, spacing: theme.metrics.spacingMd) {
                        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                            Text(store.activeRide.isScreenLocked ? "ЭКРАН ЗАБЛОКИРОВАН" : "СКОРОСТЬ · КМ/Ч")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkSecondary)
                                .lineLimit(1)

                            Text(store.activeRide.avgSpeedKmhFormatted)
                                .tvTextStyle(theme.typography.displayHudSpeed)
                                .foregroundStyle(theme.colors.inkPrimary)
                                .lineLimit(1)
                                .minimumScaleFactor(0.75)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)

                        VStack(alignment: .trailing, spacing: theme.metrics.spacingXs) {
                            Text("ВРЕМЯ ЗАЕЗДА")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkSecondary)
                                .lineLimit(1)

                            Text(store.activeRide.elapsedFormatted)
                                .tvTextStyle(theme.typography.monoMetricXl)
                                .foregroundStyle(theme.colors.hudTimerRed)
                                .lineLimit(1)

                            Text("\(store.activeRide.distanceKmFormatted) КМ ПРОЙДЕНО")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkSecondary)
                                .lineLimit(1)
                        }
                    }

                    // Separate telemetry cards: До финиша квеста + Открыто гексов
                    HStack(spacing: theme.metrics.spacingSm) {
                        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                            Text("ДО ФИНИША КВЕСТА")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkSecondary)
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)

                            Text("\(store.activeRide.toQuestGoalKmFormatted) КМ")
                                .tvTextStyle(theme.typography.monoMetricMd)
                                .foregroundStyle(theme.colors.inkPrimary)
                                .lineLimit(1)
                        }
                        .padding(theme.metrics.spacingMd)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(theme.colors.surfaceAtlasCard, in: cardShape)
                        .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))

                        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                            Text("ОТКРЫТО ГЕКСОВ")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkSecondary)
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)

                            Text("+\(store.activeRide.newHexesFormatted) H3")
                                .tvTextStyle(theme.typography.monoMetricMd)
                                .foregroundStyle(theme.colors.hudMetricAccent)
                                .lineLimit(1)
                        }
                        .padding(theme.metrics.spacingMd)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(theme.colors.surfaceAtlasCard, in: cardShape)
                        .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
                    }

                    // Glove-friendly controls: 52pt Lock + 64pt Amber Pause/Play + 52pt Audio
                    HStack(spacing: theme.metrics.spacing3xl) {
                        TvRoundHudButton(
                            icon: .lock,
                            role: .secondary,
                            accessibilityLabel: store.activeRide.isScreenLocked ? "Разблокировать экран" : "Блокировка экрана"
                        ) {
                            store.toggleRideScreenLock()
                        }

                        Button {
                            store.toggleRidePause()
                        } label: {
                            TvIconView(
                                isPaused ? .play : .pause,
                                size: theme.metrics.spacing2xl,
                                color: theme.colors.hudManeuverInk
                            )
                            .frame(width: theme.metrics.touchHudPrimary, height: theme.metrics.touchHudPrimary)
                            .background(theme.colors.hudManeuverBg, in: Circle())
                            .overlay(Circle().strokeBorder(theme.colors.hudManeuverInk, lineWidth: sizing.borderStrong))
                        }
                        .buttonStyle(.plain)
                        .disabled(store.activeRide.isScreenLocked || store.activeRide.phase == .finalizing)
                        .accessibilityLabel(isPaused ? "Продолжить запись" : "Пауза записи")

                        TvRoundHudButton(
                            icon: .voice,
                            role: .secondary,
                            accessibilityLabel: store.activeRide.isVoiceGuidanceEnabled ? "Выключить голос" : "Включить голос"
                        ) {
                            store.toggleRideVoiceGuidance()
                        }
                        .accessibilityValue(store.activeRide.isVoiceGuidanceEnabled ? "Включено" : "Выключено")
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
                .padding(.horizontal, theme.metrics.safeAreaSide)
                .padding(.vertical, theme.metrics.spacingLg)
                .frame(maxWidth: .infinity)
                .background(theme.colors.surfaceAtlasDock, in: dockShape)
                .overlay(dockShape.strokeBorder(consoleBorder, lineWidth: sizing.borderStrong))
            }
        }
        .background(theme.mapFog.ground.color)
    }
}

public struct RideHudActiveSunlightView: View {
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        ActiveRideHudShellView(store: store, isNight: false)
    }
}

public struct RideHudActiveNightView: View {
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        ActiveRideHudShellView(store: store, isNight: true)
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
                                TvFloatingBarAction(id: "atlas", icon: .layers, accessibilityLabel: "В Атлас") {
                                    store.navigate(to: store.preferredAtlasRoute)
                                },
                                TvFloatingBarAction(id: "recenter", icon: .recenter, accessibilityLabel: "Центрировать") {
                                    store.recenterMap()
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

private struct PostcardShareItem: Identifiable {
    let id = UUID()
    let fileURL: URL
}

#if canImport(UIKit)
private struct PostcardActivityShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
#endif

private struct PostcardExportCanvasView: View {
    let theme: TvTheme
    let mapContext: TraVerseMapViewportContext
    let acceptedHexCount: Int
    let acceptedDistanceKm: String
    let regionTitle: String
    let unlockedPercent: Int
    let unlockedHexCount: Int
    let isPrivacyZoneMasked: Bool
    let privacyZoneName: String
    #if canImport(UIKit)
    let mapSnapshotImage: UIImage?
    #endif

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let hexWord = PostRideShareCardView.russianHexWord(for: acceptedHexCount)
        let privacyCopy = PostRideShareCardView.privacyCopy(
            isPrivacyZoneMasked: isPrivacyZoneMasked,
            privacyZoneName: privacyZoneName
        )

        VStack(spacing: 0) {
            ZStack(alignment: .bottom) {
                Group {
                    #if canImport(UIKit)
                    if let mapSnapshotImage {
                        Image(uiImage: mapSnapshotImage)
                            .resizable()
                            .scaledToFill()
                    } else {
                        TraVerseMapViewportBackdrop(context: mapContext, provider: nil)
                    }
                    #else
                    TraVerseMapViewportBackdrop(context: mapContext, provider: nil)
                    #endif
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .clipped()

                TvOverlayBadge(
                    leadingText: privacyCopy.overlayLeadingText,
                    trailingText: "© OpenStreetMap contributors",
                    icon: .shield,
                    surfacePreference: .opaqueFallback,
                    overrideReduceTransparency: true
                )
                .padding(.horizontal, theme.metrics.spacingMd)
                .padding(.bottom, theme.metrics.spacingMd)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .overlay(alignment: .topLeading) {
                Text("TRAVERSE · 9:16")
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .padding(.horizontal, theme.metrics.spacingSm)
                    .padding(.vertical, theme.metrics.spacingXs)
                    .background(theme.colors.surfaceDock, in: pillShape)
                    .overlay(pillShape.strokeBorder(theme.colors.borderFocus, lineWidth: sizing.hairline))
                    .padding(theme.metrics.spacingLg)
            }

            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("+\(acceptedHexCount) \(hexWord) · \(acceptedDistanceKm) КМ")
                    .tvTextStyle(theme.typography.displayHero)
                    .foregroundStyle(theme.colors.accentAmber)
                    .fixedSize(horizontal: false, vertical: true)

                Text("\(regionTitle) · Открыто \(unlockedPercent)% (\(unlockedHexCount) H3)")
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

                Text(privacyCopy.footerText)
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(theme.colors.inkMuted)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceDock)
        }
        .background(theme.colors.surfaceBase)
        .clipShape(cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
        .tvTheme(theme)
    }
}

public struct PostRideShareCardView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ObservedObject private var store: TraVerseUiStore
    @State private var shareItem: PostcardShareItem?

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public struct PostcardPrivacyCopy: Equatable, Sendable {
        public let headerPillValue: String
        public let overlayLeadingText: String
        public let showMapPrivacyPill: Bool
        public let footerText: String
    }

    public static func privacyCopy(
        isPrivacyZoneMasked: Bool,
        privacyZoneName: String
    ) -> PostcardPrivacyCopy {
        if isPrivacyZoneMasked {
            return PostcardPrivacyCopy(
                headerPillValue: "ДОМ СКРЫТ",
                overlayLeadingText: "Privacy Zone скрыта",
                showMapPrivacyPill: true,
                footerText: "Зона «\(privacyZoneName)» скрыта (jitter 50–150 м) · 100% локально"
            )
        }
        return PostcardPrivacyCopy(
            headerPillValue: "АТЛАС · ЛОКАЛЬНО",
            overlayLeadingText: "Privacy Zone не задана",
            showMapPrivacyPill: false,
            footerText: "Privacy Zone не задана · настрой защиту дома в разделе «Приватность»"
        )
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let hexWord = Self.russianHexWord(for: store.postRide.acceptedHexCount)
        let privacyCopy = Self.privacyCopy(
            isPrivacyZoneMasked: store.atlasMap.privacyZoneMasked,
            privacyZoneName: store.postRide.privacyZoneName
        )

        TraVerseScrollableColumn {
            TraVerseNavigationBackBar(
                parentLabel: store.backParentTitle,
                title: "Открытка 9:16",
                trailingBadge: store.isDevProUnlockActive ? "DEV PRO" : nil,
                onBack: { store.navigateBack() }
            )

            TvInverseHeaderPill(title: "ОТКРЫТКА ФИНИША · 9:16", value: privacyCopy.headerPillValue)

                VStack(spacing: 0) {
                    ZStack(alignment: .bottom) {
                        TraVerseMapViewportBackdrop(
                            context: store.makeMapViewportContext(for: .sharePostcard),
                            provider: store.mapViewportProvider
                        )
                            .frame(maxWidth: .infinity, minHeight: sizing.postcardMapHeight, maxHeight: sizing.postcardMapHeight)
                            .overlay(alignment: .bottomLeading) {
                                if privacyCopy.showMapPrivacyPill {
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
                            }

                        TvOverlayBadge(
                            leadingText: privacyCopy.overlayLeadingText,
                            trailingText: "© OpenStreetMap contributors",
                            icon: .shield,
                            surfacePreference: store.surfaceGlassPreference,
                            overrideReduceTransparency: store.overrideReduceTransparency
                        )
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .padding(.bottom, theme.metrics.spacingMd)
                    }

                    VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                        Text("+\(store.postRide.acceptedHexCount) \(hexWord) · \(store.postRide.acceptedDistanceKm) КМ")
                            .tvTextStyle(theme.typography.displayHero)
                            .foregroundStyle(theme.colors.accentAmber)
                            .fixedSize(horizontal: false, vertical: true)

                        Text("\(store.atlasMap.locationTitle) · Открыто \(store.atlasMap.unlockedPercent)% (\(store.atlasMap.unlockedHexCount) H3)")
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

                        Text(privacyCopy.footerText)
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
                            handleShareTap()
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
                            handleShareTap()
                        }
                        TvSecondaryButton(title: "В АТЛАС") {
                            store.dismissPostcardToAtlas()
                        }
                        .frame(maxWidth: sizing.compactPillMinWidth * 2)
                    }
                }
        }
        #if canImport(UIKit)
        .sheet(item: $shareItem) { item in
            PostcardActivityShareSheet(items: [item.fileURL])
        }
        #endif
    }

    private func handleShareTap() {
        // INVARIANT: Apple 5.1.3 — HealthKit-sourced rides must never be rendered or shared externally.
        guard store.postRide.isSocialShareEligible else { return }
        store.confirmPostcardShare()
        guard store.postRide.exportConfirmed else { return }
        guard let pngURL = Self.renderPostcardPng(store: store, theme: theme) else {
            store.postRide.errorMessage = "Не удалось сформировать PNG-открытку для экспорта."
            return
        }
        shareItem = PostcardShareItem(fileURL: pngURL)
    }

    @MainActor
    internal static func renderPostcardPng(
        store: TraVerseUiStore,
        theme: TvTheme? = nil
    ) -> URL? {
        // INVARIANT: Apple 5.1.3 — block social postcard export when ride is not eligible.
        guard store.postRide.isSocialShareEligible else { return nil }
        let resolvedTheme = theme ?? store.resolvedTheme
        let mapContext = store.makeMapViewportContext(for: .sharePostcard)
        #if canImport(UIKit)
        let mapSnapshot = (store.mapViewportProvider as? LiveMapLibreViewportProvider)?.capturePostcardSnapshotImage()
        let content = PostcardExportCanvasView(
            theme: resolvedTheme,
            mapContext: mapContext,
            acceptedHexCount: store.postRide.acceptedHexCount,
            acceptedDistanceKm: store.postRide.acceptedDistanceKm,
            regionTitle: store.atlasMap.locationTitle,
            unlockedPercent: store.atlasMap.unlockedPercent,
            unlockedHexCount: store.atlasMap.unlockedHexCount,
            isPrivacyZoneMasked: store.atlasMap.privacyZoneMasked,
            privacyZoneName: store.postRide.privacyZoneName,
            mapSnapshotImage: mapSnapshot
        )
        #else
        let content = PostcardExportCanvasView(
            theme: resolvedTheme,
            mapContext: mapContext,
            acceptedHexCount: store.postRide.acceptedHexCount,
            acceptedDistanceKm: store.postRide.acceptedDistanceKm,
            regionTitle: store.atlasMap.locationTitle,
            unlockedPercent: store.atlasMap.unlockedPercent,
            unlockedHexCount: store.atlasMap.unlockedHexCount,
            isPrivacyZoneMasked: store.atlasMap.privacyZoneMasked,
            privacyZoneName: store.postRide.privacyZoneName
        )
        #endif

        let renderer = ImageRenderer(content: content)
        renderer.proposedSize = ProposedViewSize(width: 540, height: 960)
        renderer.scale = 2.0

        let fileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("traverse-postcard-\(UUID().uuidString).png")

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
              let destination = CGImageDestinationCreateWithURL(fileURL as CFURL, "public.png" as CFString, 1, nil) else {
            return nil
        }
        CGImageDestinationAddImage(destination, cgImage, nil)
        guard CGImageDestinationFinalize(destination) else {
            try? FileManager.default.removeItem(at: fileURL)
            return nil
        }
        return fileURL
        #else
        return nil
        #endif
    }

    internal static func russianHexWord(for count: Int) -> String {
        let absCount = abs(count)
        let mod100 = absCount % 100
        if (11...14).contains(mod100) {
            return "ГЕКСОВ"
        }
        switch absCount % 10 {
        case 1: return "ГЕКС"
        case 2, 3, 4: return "ГЕКСА"
        default: return "ГЕКСОВ"
        }
    }
}
