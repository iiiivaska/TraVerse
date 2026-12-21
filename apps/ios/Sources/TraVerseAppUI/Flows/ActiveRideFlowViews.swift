import SwiftUI
import TraVerseDesignSystem
#if canImport(UIKit)
import UIKit
#endif
#if canImport(ImageIO)
import ImageIO
#endif

// MARK: - TraVerse 2.0 0.4s 100% Opaque Active Ride HUD Subviews (Compact Stack Frames)

private struct HudManeuverOrFreeRideTopBar: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore

    var body: some View {
        let bannerShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let hasManeuver = store.activeRide.hasActivePlannedRoute
            || (store.activeRide.maneuverDistanceText?.isEmpty == false)

        if hasManeuver {
            let rawDistance = store.activeRide.maneuverDistanceText
                ?? (store.activeRide.toQuestGoalKmFormatted != "--"
                    ? "\(store.activeRide.toQuestGoalKmFormatted) км"
                    : "По маршруту")
            let distanceText = Self.formatDistanceSentenceCase(rawDistance)
            let rawStreet = store.activeRide.maneuverInstructionText ?? store.atlasMap.questTitleLight
            let streetText = Self.formatInstructionSentenceCase(rawStreet)

            HStack(spacing: theme.metrics.spacingMd) {
                TvIconView(
                    store.activeRide.maneuverIcon,
                    size: theme.metrics.spacing2xl,
                    color: theme.colors.hudManeuverArrow,
                    weight: .semibold
                )
                .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)

                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text(distanceText)
                        .tvTextStyle(theme.typography.hudManeuverDistance)
                        .foregroundStyle(theme.colors.hudManeuverInk)
                        .lineLimit(1)
                        .minimumScaleFactor(0.65)

                    Text(streetText)
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.hudManeuverInk.opacity(0.86))
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                Button {
                    store.toggleHudMiniMap()
                } label: {
                    TvIconView(
                        .map,
                        size: theme.metrics.spacingLg,
                        color: theme.colors.hudManeuverInk,
                        weight: .medium,
                        filled: store.activeRide.isMiniMapVisible
                    )
                    .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                }
                .buttonStyle(.plain)
                .disabled(store.activeRide.isScreenLocked)
                .accessibilityLabel(store.activeRide.isMiniMapVisible ? "Скрыть карту" : "Показать карту")
            }
            .padding(.horizontal, theme.metrics.spacingLg)
            .padding(.vertical, theme.metrics.spacingMd)
            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudPrimary + theme.metrics.spacingMd)
            .background(theme.colors.hudManeuverBg, in: bannerShape)
        } else {
            let isPaused = store.activeRide.phase == .paused
            HStack(spacing: theme.metrics.spacingSm) {
                Circle()
                    .fill(isPaused ? theme.colors.wearSoon : theme.colors.wearOk)
                    .frame(width: theme.metrics.spacingSm, height: theme.metrics.spacingSm)
                    .accessibilityHidden(true)

                Text(isPaused ? "Пауза" : "Запись идёт")
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .fontWeight(.semibold)
                    .foregroundStyle(theme.colors.inkPrimary)

                Spacer()

                Button {
                    store.toggleHudMiniMap()
                } label: {
                    HStack(spacing: theme.metrics.spacingXs) {
                        TvIconView(
                            .map,
                            size: theme.metrics.spacingLg,
                            color: store.activeRide.isMiniMapVisible ? theme.colors.inkOnAccent : theme.colors.inkPrimary,
                            weight: .medium,
                            filled: store.activeRide.isMiniMapVisible
                        )
                        Text("Карта")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .fontWeight(.semibold)
                            .foregroundStyle(store.activeRide.isMiniMapVisible ? theme.colors.inkOnAccent : theme.colors.inkPrimary)
                    }
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .frame(minHeight: theme.metrics.touchMin)
                    .background(
                        store.activeRide.isMiniMapVisible ? theme.colors.accentPrimary : theme.colors.surfaceHudCard,
                        in: pillShape
                    )
                }
                .buttonStyle(.plain)
                .disabled(store.activeRide.isScreenLocked)
                .accessibilityLabel("Переключить мини-карту")
            }
            .frame(minHeight: theme.metrics.touchMin)
        }
    }

    private static func formatDistanceSentenceCase(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return trimmed }
        var normalized = trimmed
            .replacingOccurrences(of: ".", with: ",")
            .replacingOccurrences(of: " КМ", with: " км")
            .replacingOccurrences(of: " М", with: " м")
            .replacingOccurrences(of: " KM", with: " км")
            .replacingOccurrences(of: " M", with: " м")
        if isAllUppercaseText(normalized) {
            normalized = sentenceCasePhrase(normalized)
        }
        return normalized
    }

    private static func formatInstructionSentenceCase(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return trimmed }
        guard isAllUppercaseText(trimmed) else { return trimmed }
        return trimmed
            .components(separatedBy: "·")
            .map { part in
                sentenceCasePhrase(part.trimmingCharacters(in: .whitespacesAndNewlines))
            }
            .joined(separator: " · ")
    }

    private static func isAllUppercaseText(_ text: String) -> Bool {
        let letters = text.unicodeScalars.filter { CharacterSet.letters.contains($0) }
        guard !letters.isEmpty else { return false }
        return letters.allSatisfy { CharacterSet.uppercaseLetters.contains($0) }
    }

    private static func sentenceCasePhrase(_ text: String) -> String {
        let lower = text.lowercased(with: Locale(identifier: "ru_RU"))
        guard let first = lower.first else { return lower }
        return String(first).uppercased(with: Locale(identifier: "ru_RU")) + lower.dropFirst()
    }
}

private struct HudGpsWeakBar: View {
    @Environment(\.tvTheme) private var theme

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        HStack(spacing: theme.metrics.spacingSm) {
            TvIconView(.signalLost, size: theme.metrics.spacingLg, color: theme.colors.accentTimerRed, weight: .semibold)
            Text("Слабый сигнал GPS — запись продолжится на выезде")
                .tvTextStyle(theme.typography.bodySecondary)
                .foregroundStyle(theme.colors.inkPrimary)
                .lineLimit(2)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, theme.metrics.spacingMd)
        .padding(.vertical, theme.metrics.spacingSm)
        .background(theme.colors.accentTimerRedTint, in: shape)
    }
}

private struct HudSpeedHeroCard: View {
    @Environment(\.tvTheme) private var theme
    let speedText: String
    let elapsedText: String

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let localizedSpeed = speedText.replacingOccurrences(of: ".", with: ",")
        let heroSize = theme.metrics.touchHudPrimary + theme.metrics.spacingSm

        VStack(spacing: theme.metrics.spacingSm) {
            Text("Скорость, км/ч")
                .tvTextStyle(theme.typography.captionMetric)
                .foregroundStyle(theme.colors.inkSecondary)

            Text(localizedSpeed)
                .font(theme.typography.symbolFont(size: heroSize, weight: .heavy))
                .fontWidth(.condensed)
                .monospacedDigit()
                .foregroundStyle(theme.colors.inkPrimary)
                .lineLimit(1)
                .minimumScaleFactor(0.7)

            Text(elapsedText)
                .tvTextStyle(theme.typography.metricInline)
                .monospacedDigit()
                .foregroundStyle(theme.colors.hudTimerRed)
                .lineLimit(1)
        }
        .padding(.vertical, theme.metrics.spacingXl)
        .padding(.horizontal, theme.metrics.spacingLg)
        .frame(maxWidth: .infinity)
        .background(theme.colors.surfaceHudCard, in: shape)
        .accessibilityElement(children: .combine)
    }
}

private struct HudClimbCard: View {
    @Environment(\.tvTheme) private var theme
    let gradePercent: Double
    let remainingMeters: Int?

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let climbColor: Color = {
            if gradePercent >= 8.0 { return theme.colors.hudClimbHigh }
            if gradePercent >= 4.0 { return theme.colors.hudClimbMed }
            return theme.colors.hudClimbLow
        }()
        let gradeText = String(format: "+%.1f%%", gradePercent).replacingOccurrences(of: ".", with: ",")
        let remPart = remainingMeters.map { " · осталось \($0) м" } ?? ""
        let fraction = min(max(gradePercent / 12.0, 0.2), 1.0)

        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            HStack(spacing: theme.metrics.spacingSm) {
                TvIconView(.elevation, size: theme.metrics.spacingLg, color: climbColor, weight: .semibold)
                Text("Подъём · \(gradeText)\(remPart)")
                    .tvTextStyle(theme.typography.metricInline)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
            }

            GeometryReader { proxy in
                ZStack(alignment: .leading) {
                    Capsule().fill(theme.colors.surfaceElevated)
                    Capsule()
                        .fill(climbColor)
                        .frame(width: proxy.size.width * fraction)
                }
            }
            .frame(height: theme.metrics.spacingSm)
        }
        .padding(theme.metrics.spacingMd)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceHudCard, in: shape)
    }
}

private struct HudMetricsRow: View {
    @Environment(\.tvTheme) private var theme
    let distanceKmText: String
    let remainingGoalKmText: String
    let hasPlannedRoute: Bool
    let newHexesText: String

    var body: some View {
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let localizedDist = distanceKmText.replacingOccurrences(of: ".", with: ",")
        let localizedRem = remainingGoalKmText.replacingOccurrences(of: ".", with: ",")
        let cleanHexes = String(Int(newHexesText) ?? 0)

        HStack(spacing: theme.metrics.spacingMd) {
            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text("Дистанция")
                    .tvTextStyle(theme.typography.captionMetric)
                    .foregroundStyle(theme.colors.inkSecondary)

                Text("\(localizedDist) км")
                    .tvTextStyle(theme.typography.metricLarge)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)

                Text(hasPlannedRoute && remainingGoalKmText != "--" ? "Осталось \(localizedRem) км" : "Пройдено")
                    .tvTextStyle(theme.typography.captionMetric)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .lineLimit(1)
            }
            .padding(theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceHudCard, in: cardShape)
            .accessibilityElement(children: .combine)

            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text("Новые участки")
                    .tvTextStyle(theme.typography.captionMetric)
                    .foregroundStyle(theme.colors.inkSecondary)

                Text("+\(cleanHexes)")
                    .tvTextStyle(theme.typography.metricLarge)
                    .foregroundStyle(theme.colors.accentPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)

                Text("Открыто за поездку")
                    .tvTextStyle(theme.typography.captionMetric)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .lineLimit(1)
            }
            .padding(theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceHudCard, in: cardShape)
            .accessibilityElement(children: .combine)
        }
    }
}

private struct HudFinishUndoBanner: View {
    @Environment(\.tvTheme) private var theme
    let secondsRemaining: Int
    let onUndo: () -> Void
    let onConfirmNow: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)

        HStack(spacing: theme.metrics.spacingSm) {
            Text("Завершаем через \(secondsRemaining) с")
                .tvTextStyle(theme.typography.bodySecondary)
                .foregroundStyle(theme.colors.inkPrimary)
                .frame(maxWidth: .infinity, alignment: .leading)

            Button(action: onUndo) {
                Text("Отменить завершение")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .fontWeight(.semibold)
                    .foregroundStyle(theme.colors.inkOnAccent)
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .frame(minHeight: theme.metrics.touchMin)
                    .background(theme.colors.accentPrimary, in: pillShape)
            }
            .buttonStyle(.plain)

            Button(action: onConfirmNow) {
                TvIconView(.check, size: theme.metrics.spacingLg, color: theme.colors.inkPrimary, weight: .semibold)
                    .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                    .background(theme.colors.surfaceElevated, in: pillShape)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Завершить сейчас")
        }
        .padding(theme.metrics.spacingMd)
        .background(theme.colors.surfaceHudCard, in: shape)
    }
}

private struct HudGloveControlsPanel: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject var store: TraVerseUiStore

    var body: some View {
        let isPaused = store.activeRide.phase == .paused
        let isLocked = store.activeRide.isScreenLocked
        let isFinalizing = store.activeRide.phase == .finalizing
        let buttonShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let secondaryShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)

        VStack(spacing: theme.metrics.spacingMd) {
            if store.activeRide.isPendingFinishUndoActive {
                HudFinishUndoBanner(
                    secondsRemaining: store.activeRide.pendingFinishUndoSecondsRemaining,
                    onUndo: { store.cancelPendingRideFinishUndo() },
                    onConfirmNow: { store.finishActiveRide() }
                )
            }

            if isLocked {
                TvHoldActionButton(
                    title: "Защита от дождя · удерживайте 1 с",
                    holdingTitle: "Разблокировка…",
                    icon: .lock,
                    holdDurationSeconds: 1.0,
                    enabled: true,
                    overrideReduceMotion: reduceMotion
                ) {
                    store.setRideScreenLocked(false)
                }
                .frame(height: theme.metrics.touchHudPrimary)
            } else {
                HStack(spacing: theme.metrics.spacingMd) {
                    Button {
                        store.setRideScreenLocked(true)
                    } label: {
                        HStack(spacing: theme.metrics.spacingXs) {
                            TvIconView(.rainDrop, size: theme.metrics.spacingLg, color: theme.colors.inkPrimary, weight: .medium)
                            Text("Защита от дождя")
                                .tvTextStyle(theme.typography.bodySecondary)
                                .foregroundStyle(theme.colors.inkPrimary)
                                .lineLimit(1)
                                .minimumScaleFactor(0.85)
                        }
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                        .background(theme.colors.surfaceHudCard, in: secondaryShape)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Включить защиту от дождя")

                    Button {
                        TvHaptics.trigger(.selection)
                        store.toggleRideVoiceGuidance()
                    } label: {
                        HStack(spacing: theme.metrics.spacingXs) {
                            TvIconView(
                                store.activeRide.isVoiceGuidanceEnabled ? .voice : .voiceMuted,
                                size: theme.metrics.spacingLg,
                                color: store.activeRide.isVoiceGuidanceEnabled ? theme.colors.inkPrimary : theme.colors.inkSecondary,
                                weight: .medium
                            )
                            Text(store.activeRide.isVoiceGuidanceEnabled ? "Голос" : "Без звука")
                                .tvTextStyle(theme.typography.bodySecondary)
                                .foregroundStyle(store.activeRide.isVoiceGuidanceEnabled ? theme.colors.inkPrimary : theme.colors.inkSecondary)
                                .lineLimit(1)
                        }
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                        .background(theme.colors.surfaceHudCard, in: secondaryShape)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(store.activeRide.isVoiceGuidanceEnabled ? "Выключить голос" : "Включить голос")
                }

                let pauseBackground = theme.isDarkAppearance ? theme.colors.surfaceElevated : theme.colors.inkPrimary
                let pauseForeground = theme.isDarkAppearance ? theme.colors.inkPrimary : theme.colors.inkInverse

                HStack(spacing: theme.metrics.spacingMd) {
                    Button {
                        TvHaptics.trigger(.mediumImpact)
                        store.toggleRidePause()
                    } label: {
                        HStack(spacing: theme.metrics.spacingSm) {
                            TvIconView(
                                isPaused ? .play : .pause,
                                size: theme.metrics.spacingXl,
                                color: pauseForeground,
                                weight: .semibold
                            )
                            Text(isPaused ? "Продолжить" : "Пауза")
                                .tvTextStyle(theme.typography.buttonLabel)
                                .foregroundStyle(pauseForeground)
                                .lineLimit(1)
                        }
                        .frame(maxWidth: .infinity)
                        .frame(height: theme.metrics.touchHudPrimary)
                        .background(pauseBackground, in: buttonShape)
                    }
                    .buttonStyle(.plain)
                    .disabled(isFinalizing)
                    .accessibilityLabel(isPaused ? "Продолжить поездку" : "Пауза поездки")

                    TvHoldActionButton(
                        title: "Финиш · 1,5с",
                        holdingTitle: "Завершаем…",
                        icon: .finishFlag,
                        holdDurationSeconds: TvMotion.holdConfirm.durationSeconds,
                        enabled: !isFinalizing && !store.activeRide.isPendingFinishUndoActive,
                        overrideReduceMotion: reduceMotion
                    ) {
                        store.finishActiveRideWithUndoWindow()
                    }
                    .frame(height: theme.metrics.touchHudPrimary)
                }
            }
        }
    }
}

private struct ActiveRideHudShellView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    let isNight: Bool

    var body: some View {
        let mapShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        // INVARIANT: Active Ride HUD is 100% opaque (ZERO glass/blur, Tab Bar hidden, glove-sized 64pt controls).
        VStack(spacing: theme.metrics.spacingMd) {
            HudManeuverOrFreeRideTopBar(store: store)

            if store.activeRide.showsWeakGpsWarning {
                HudGpsWeakBar()
            }

            if store.activeRide.isMiniMapVisible {
                ZStack(alignment: .bottomTrailing) {
                    TraVerseMapViewportBackdrop(
                        context: store.makeMapViewportContext(for: .sunlightActiveRide),
                        provider: store.mapViewportProvider
                    )
                    .clipShape(mapShape)

                    if let seconds = store.activeRide.cameraAutoRecenterSeconds {
                        Button {
                            store.recenterHudCameraNow()
                        } label: {
                            HStack(spacing: theme.metrics.spacingXs) {
                                TvIconView(.refresh, size: theme.metrics.spacingMd, color: theme.colors.inkInverse, weight: .semibold)
                                Text("К курсу · \(seconds) с")
                                    .tvTextStyle(theme.typography.captionMetric)
                                    .foregroundStyle(theme.colors.inkInverse)
                            }
                            .padding(.horizontal, theme.metrics.spacingMd)
                            .frame(minHeight: theme.metrics.touchMin)
                            .background(theme.colors.inkPrimary, in: pillShape)
                        }
                        .buttonStyle(.plain)
                        .padding(theme.metrics.spacingSm)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                HudSpeedHeroCard(
                    speedText: store.activeRide.liveSpeedKmhFormatted,
                    elapsedText: store.activeRide.elapsedFormatted
                )
                .padding(.top, theme.metrics.spacingSm)

                if store.activeRide.showsClimbCard, let grade = store.activeRide.currentGradePercent {
                    HudClimbCard(
                        gradePercent: grade,
                        remainingMeters: store.activeRide.climbRemainingMeters
                    )
                }

                HudMetricsRow(
                    distanceKmText: store.activeRide.distanceKmFormatted,
                    remainingGoalKmText: store.activeRide.toQuestGoalKmFormatted,
                    hasPlannedRoute: store.activeRide.hasActivePlannedRoute,
                    newHexesText: store.activeRide.newHexesFormatted
                )

                Spacer(minLength: 0)
            }

            if let errorMessage = store.activeRide.errorMessage {
                TvToast(message: errorMessage, tone: .error)
            }

            HudGloveControlsPanel(store: store)
        }
        .padding(.horizontal, theme.metrics.safeAreaSide)
        .padding(.vertical, theme.metrics.spacingMd)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(theme.colors.surfaceHudBase)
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

                        TvSecondaryButton(title: "Вернуться в HUD") {
                            guard !store.activeRide.isScreenLocked else { return }
                            store.navigate(
                                to: store.resolvedTheme.isDarkAppearance
                                    ? .rideHudActiveNight
                                    : .rideHudActiveSunlight
                            )
                        }
                        .disabled(store.activeRide.isScreenLocked)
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
    let privacyZoneRadiusMeters: Int?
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
            privacyZoneName: privacyZoneName,
            privacyZoneRadiusMeters: privacyZoneRadiusMeters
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
        privacyZoneName: String,
        privacyZoneRadiusMeters: Int? = nil
    ) -> PostcardPrivacyCopy {
        if isPrivacyZoneMasked {
            let radiusSuffix = privacyZoneRadiusMeters.map { " (\(PrivacyZoneUiSnapshot.formatRadiusRu(Double($0))))" } ?? ""
            return PostcardPrivacyCopy(
                headerPillValue: "ДОМ СКРЫТ",
                overlayLeadingText: "Дом скрыт\(radiusSuffix)",
                showMapPrivacyPill: true,
                footerText: "Зона «\(privacyZoneName)» скрыта\(radiusSuffix) · 100% локально"
            )
        }
        return PostcardPrivacyCopy(
            headerPillValue: "АТЛАС · ЛОКАЛЬНО",
            overlayLeadingText: "Зона «Дом» не настроена",
            showMapPrivacyPill: false,
            footerText: "Зона «Дом» не настроена · можно добавить в Настройках"
        )
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let hexWord = Self.russianHexWord(for: store.postRide.acceptedHexCount)
        let hasActivePrivacyZone = store.atlasMap.privacyZoneMasked && store.postRide.activePrivacyZoneCount > 0
        let privacyCopy = Self.privacyCopy(
            isPrivacyZoneMasked: hasActivePrivacyZone,
            privacyZoneName: store.postRide.privacyZoneName,
            privacyZoneRadiusMeters: hasActivePrivacyZone ? (store.postRide.privacyZoneRadiusMeters ?? store.privacyZone.radiusMeters) : nil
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
        let hasActivePrivacyZone = store.atlasMap.privacyZoneMasked && store.postRide.activePrivacyZoneCount > 0
        let activeRadius = hasActivePrivacyZone ? (store.postRide.privacyZoneRadiusMeters ?? store.privacyZone.radiusMeters) : nil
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
            isPrivacyZoneMasked: hasActivePrivacyZone,
            privacyZoneName: store.postRide.privacyZoneName,
            privacyZoneRadiusMeters: activeRadius,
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
            isPrivacyZoneMasked: hasActivePrivacyZone,
            privacyZoneName: store.postRide.privacyZoneName,
            privacyZoneRadiusMeters: activeRadius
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
