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
            let roundaboutExit = store.activeRide.roundaboutExitCount

            VStack(spacing: theme.metrics.spacingXs) {
                HStack(spacing: theme.metrics.spacingMd) {
                    ZStack {
                        TvIconView(
                            store.activeRide.maneuverIcon,
                            size: theme.metrics.spacing2xl,
                            color: theme.colors.hudManeuverArrow,
                            weight: .semibold
                        )
                        if roundaboutExit > 0 {
                            Text("\(roundaboutExit)")
                                .tvTextStyle(theme.typography.captionMetric)
                                .fontWeight(.bold)
                                .foregroundStyle(theme.colors.hudManeuverInk)
                        }
                    }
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

                if let thenText = store.activeRide.thenManeuverText, !thenText.isEmpty {
                    HudThenManeuverPill(
                        text: thenText,
                        icon: store.activeRide.thenManeuverIcon ?? .straight
                    )
                }
            }
        } else {
            let isPaused = store.activeRide.phase == .paused || store.activeRide.isAutoPaused
            let statusTitle: String = store.activeRide.isAutoPaused
                ? "Автопауза"
                : (store.activeRide.phase == .paused ? "Пауза" : "Запись идёт")
            HStack(spacing: theme.metrics.spacingSm) {
                Circle()
                    .fill(isPaused ? theme.colors.wearSoon : theme.colors.wearOk)
                    .frame(width: theme.metrics.spacingSm, height: theme.metrics.spacingSm)
                    .accessibilityHidden(true)

                Text(statusTitle)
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

private struct HudThenManeuverPill: View {
    @Environment(\.tvTheme) private var theme
    let text: String
    let icon: TvIcon

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        HStack(spacing: theme.metrics.spacingSm) {
            TvIconView(icon, size: theme.metrics.spacingMd + theme.metrics.spacingXs, color: theme.colors.hudManeuverArrow, weight: .semibold)
            Text(text)
                .tvTextStyle(theme.typography.bodySecondary)
                .fontWeight(.semibold)
                .foregroundStyle(theme.colors.hudManeuverInk)
                .lineLimit(1)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, theme.metrics.spacingMd)
        .frame(maxWidth: .infinity, minHeight: theme.metrics.spacing2xl, maxHeight: theme.metrics.spacing2xl)
        .background(theme.colors.hudManeuverBg.opacity(0.92), in: shape)
    }
}

private struct HudReroutingBanner: View {
    @Environment(\.tvTheme) private var theme

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        HStack(spacing: theme.metrics.spacingSm) {
            ProgressView()
                .tint(theme.colors.inkOnAccent)
            Text("Перестраиваю маршрут…")
                .tvTextStyle(theme.typography.bodySecondary)
                .fontWeight(.semibold)
                .foregroundStyle(theme.colors.inkOnAccent)
                .lineLimit(1)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, theme.metrics.spacingMd)
        .padding(.vertical, theme.metrics.spacingSm)
        .frame(maxWidth: .infinity, minHeight: theme.metrics.spacing2xl)
        .background(theme.colors.accentAmber, in: shape)
    }
}

private struct HudAutoPauseBadge: View {
    @Environment(\.tvTheme) private var theme

    var body: some View {
        let shape = Capsule()
        HStack(spacing: theme.metrics.spacingXs) {
            TvIconView(.pause, size: theme.metrics.spacingMd, color: theme.colors.inkPrimary, weight: .semibold)
            Text("Автопауза")
                .tvTextStyle(theme.typography.captionMetric)
                .fontWeight(.semibold)
                .foregroundStyle(theme.colors.inkPrimary)
        }
        .padding(.horizontal, theme.metrics.spacingMd)
        .padding(.vertical, theme.metrics.spacingXs)
        .background(theme.colors.surfaceHudCard, in: shape)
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
    let avgSpeedKmhText: String
    let elevationGainMeters: Double
    let secondaryMetric: HudDistanceSecondaryMetric
    let hasPlannedRoute: Bool
    let newHexesText: String
    let onTapDistanceCard: () -> Void

    var body: some View {
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let localizedDist = distanceKmText.replacingOccurrences(of: ".", with: ",")
        let localizedRem = remainingGoalKmText.replacingOccurrences(of: ".", with: ",")
        let localizedAvg = avgSpeedKmhText.replacingOccurrences(of: ".", with: ",")
        let gainInt = Int(max(0.0, elevationGainMeters).rounded())
        let cleanHexes = String(Int(newHexesText) ?? 0)

        let secondarySubtitle: String = {
            switch secondaryMetric {
            case .remainingOrDone:
                return hasPlannedRoute && remainingGoalKmText != "--" ? "Осталось \(localizedRem) км" : "Ср. \(localizedAvg) км/ч"
            case .avgSpeed:
                return "Ср. скорость · \(localizedAvg) км/ч"
            case .elevationGain:
                return "Набор · +\(gainInt) м"
            }
        }()

        HStack(spacing: theme.metrics.spacingMd) {
            Button(action: onTapDistanceCard) {
                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text("Дистанция")
                        .tvTextStyle(theme.typography.captionMetric)
                        .foregroundStyle(theme.colors.inkSecondary)

                    Text("\(localizedDist) км")
                        .tvTextStyle(theme.typography.metricLarge)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)

                    Text(secondarySubtitle)
                        .tvTextStyle(theme.typography.captionMetric)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.surfaceHudCard, in: cardShape)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityHint("Нажмите, чтобы переключить среднюю скорость и набор высоты")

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

            if store.activeRide.isRerouting {
                HudReroutingBanner()
            }

            if store.activeRide.isAutoPaused {
                HudAutoPauseBadge()
            }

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
                    avgSpeedKmhText: store.activeRide.avgSpeedKmhFormatted,
                    elevationGainMeters: store.activeRide.elevationGainMeters,
                    secondaryMetric: store.activeRide.distanceCardSecondaryMetric,
                    hasPlannedRoute: store.activeRide.hasActivePlannedRoute,
                    newHexesText: store.activeRide.newHexesFormatted,
                    onTapDistanceCard: {
                        guard !store.activeRide.isScreenLocked else { return }
                        store.cycleHudDistanceSecondaryMetric()
                    }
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

private struct PostRideCelebrationMetricsRow: View {
    @Environment(\.tvTheme) private var theme
    let newHexCount: Int
    let distanceKmText: String
    let durationText: String
    let elevationGainMeters: Double

    var body: some View {
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let localizedDist = distanceKmText.replacingOccurrences(of: ".", with: ",")
        let gainInt = Int(max(0.0, elevationGainMeters).rounded())
        let timeOrGainValue = gainInt > 0 ? "\(durationText) · +\(gainInt) м" : durationText

        HStack(spacing: theme.metrics.spacingSm) {
            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text("Новые участки")
                    .tvTextStyle(theme.typography.captionMetric)
                    .foregroundStyle(theme.colors.inkSecondary)
                Text("+\(newHexCount)")
                    .tvTextStyle(theme.typography.metricLarge)
                    .monospacedDigit()
                    .foregroundStyle(theme.colors.accentPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
            }
            .padding(theme.metrics.spacingMd)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceElevated, in: cardShape)

            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text("Дистанция")
                    .tvTextStyle(theme.typography.captionMetric)
                    .foregroundStyle(theme.colors.inkSecondary)
                Text("\(localizedDist) км")
                    .tvTextStyle(theme.typography.metricLarge)
                    .monospacedDigit()
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
            }
            .padding(theme.metrics.spacingMd)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceElevated, in: cardShape)

            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text("Время / +м")
                    .tvTextStyle(theme.typography.captionMetric)
                    .foregroundStyle(theme.colors.inkSecondary)
                Text(timeOrGainValue)
                    .tvTextStyle(theme.typography.metricInline)
                    .monospacedDigit()
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            .padding(theme.metrics.spacingMd)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceElevated, in: cardShape)
        }
    }
}

private struct PostRideCelebrationView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    @State private var draftTitle: String = ""
    @State private var selectedBikeId: String? = nil
    @State private var didRevealCorridor = false

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let beforePct = String(format: "%.1f%%", store.postRide.cityPercentBeforeTenths).replacingOccurrences(of: ".", with: ",")
        let afterPct = String(format: "%.1f%%", store.postRide.cityPercentAfterTenths).replacingOccurrences(of: ".", with: ",")

        ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                ZStack(alignment: .topLeading) {
                    TraVerseMapViewportBackdrop(
                        context: store.makeMapViewportContext(for: .atlasCorridor, bottomInsetOverride: 0),
                        provider: store.mapViewportProvider
                    )
                    .frame(maxWidth: .infinity, minHeight: sizing.mapShortHeroHeight, maxHeight: sizing.mapShortHeroHeight)
                    .clipShape(cardShape)
                    .scaleEffect(didRevealCorridor ? 1.0 : 0.98)
                    .opacity(didRevealCorridor ? 1.0 : 0.75)

                    HStack(spacing: theme.metrics.spacingXs) {
                        TvIconView(.hexagon, size: theme.metrics.spacingMd, color: theme.colors.accentPrimary, weight: .semibold, filled: true)
                        Text("\(store.atlasMap.locationTitle) \(beforePct) → \(afterPct)")
                            .tvTextStyle(theme.typography.metricInline)
                            .monospacedDigit()
                            .foregroundStyle(theme.colors.inkPrimary)
                    }
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .padding(.vertical, theme.metrics.spacingSm)
                    .tvSurfaceGlass(
                        role: .floatingControl,
                        cornerRadius: theme.metrics.radiusPill,
                        preference: store.surfaceGlassPreference,
                        overrideReduceTransparency: store.overrideReduceTransparency
                    )
                    .padding(theme.metrics.spacingMd)
                }

                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text("Отличный выезд!")
                        .tvTextStyle(theme.typography.titleLarge)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Text("Новые улицы добавлены в ваш офлайн-Атлас.")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                }

                PostRideCelebrationMetricsRow(
                    newHexCount: store.postRide.acceptedHexCount,
                    distanceKmText: store.postRide.acceptedDistanceKm,
                    durationText: store.postRide.durationFormatted,
                    elevationGainMeters: store.postRide.elevationGainMeters
                )

                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    Text("Название поездки")
                        .tvTextStyle(theme.typography.captionMetric)
                        .foregroundStyle(theme.colors.inkSecondary)

                    TextField("Например, Утренний гравел по набережным", text: $draftTitle)
                        .tvTextStyle(theme.typography.bodyPrimary)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .frame(minHeight: theme.metrics.touchMin)
                        .background(theme.colors.surfaceElevated, in: RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous))
                        .onSubmit {
                            Task { _ = await store.savePostRideCelebrationMetadata(title: draftTitle, bikeId: selectedBikeId) }
                        }

                    if !store.bikeGarage.bikes.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: theme.metrics.spacingSm) {
                                ForEach(store.bikeGarage.bikes) { item in
                                    let isSelected = selectedBikeId == item.id
                                    Button {
                                        TvHaptics.trigger(.selection)
                                        selectedBikeId = item.id
                                        Task { _ = await store.savePostRideCelebrationMetadata(title: draftTitle, bikeId: item.id) }
                                    } label: {
                                        HStack(spacing: theme.metrics.spacingSm) {
                                            TvIconView(
                                                .bicycle,
                                                size: theme.metrics.spacingMd,
                                                color: isSelected ? theme.colors.accentPrimary : theme.colors.inkSecondary,
                                                weight: isSelected ? .semibold : .medium
                                            )
                                            Text(item.bike.name)
                                                .tvTextStyle(theme.typography.bodySecondary)
                                                .fontWeight(isSelected ? .semibold : .regular)
                                                .foregroundStyle(isSelected ? theme.colors.accentPrimary : theme.colors.inkPrimary)
                                                .lineLimit(1)
                                        }
                                        .padding(.horizontal, theme.metrics.spacingMd)
                                        .frame(minHeight: theme.metrics.touchMin)
                                        .background(isSelected ? theme.colors.accentPrimaryTint : theme.colors.surfaceElevated, in: pillShape)
                                        .overlay(
                                            pillShape.strokeBorder(
                                                isSelected ? theme.colors.accentPrimary : theme.colors.borderSubtle,
                                                lineWidth: isSelected ? sizing.hairline * 2 : sizing.hairline
                                            )
                                        )
                                    }
                                    .buttonStyle(.plain)
                                    .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                                }
                            }
                        }
                    }
                }
                .padding(theme.metrics.spacingMd)
                .background(theme.colors.surfaceCard, in: cardShape)

                if let overdue = store.postRide.overdueMaintenanceMessage {
                    TvStatusBanner(
                        title: "Обслуживание велосипеда",
                        message: overdue,
                        tone: .amber
                    )
                }

                if store.postRide.integrity == .userOverriddenDescent {
                    TvToast(message: "Спуск подтверждён райдером · хвост возвращён в трек", tone: .info)
                }

                if let errorMessage = store.postRide.errorMessage {
                    TvToast(message: errorMessage, tone: .error)
                }
            }
            .padding(.horizontal, theme.metrics.safeAreaSide)
            .padding(.top, theme.metrics.spacingMd)
            .padding(.bottom, theme.metrics.spacingMd)
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            PostRideActionBar(
                showPostcardButton: store.postRide.isSocialShareEligible,
                onOpenPostcard: {
                    Task {
                        _ = await store.savePostRideCelebrationMetadata(title: draftTitle, bikeId: selectedBikeId)
                        store.navigate(to: .postRideShareCard)
                    }
                },
                onDismissToMap: {
                    Task {
                        _ = await store.savePostRideCelebrationMetadata(title: draftTitle, bikeId: selectedBikeId)
                        store.dismissPostcardToAtlas()
                    }
                }
            )
        }
        .background(theme.colors.surfaceBase)
        .onAppear {
            draftTitle = store.postRide.rideTitle
            selectedBikeId = store.postRide.selectedBikeId
                ?? store.bikeGarage.selectedBikeId
                ?? store.bikeGarage.bikes.first(where: { $0.bike.isDefault })?.id
                ?? store.bikeGarage.bikes.first?.id
            TvHaptics.trigger(.success)
            withAnimation(.easeOut(duration: 0.35)) {
                didRevealCorridor = true
            }
        }
    }
}

private struct PostRideActionBar: View {
    @Environment(\.tvTheme) private var theme
    let showPostcardButton: Bool
    let onOpenPostcard: () -> Void
    let onDismissToMap: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let buttonShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        VStack(spacing: 0) {
            Rectangle()
                .fill(theme.colors.borderSubtle)
                .frame(height: sizing.hairline)

            HStack(spacing: theme.metrics.spacingSm) {
                if showPostcardButton {
                    Button {
                        TvHaptics.trigger(.mediumImpact)
                        onOpenPostcard()
                    } label: {
                        HStack(spacing: theme.metrics.spacingSm) {
                            TvIconView(.share, size: theme.metrics.spacingMd, color: theme.colors.inkOnAccent, weight: .semibold)
                            Text("Открытка 9:16")
                                .tvTextStyle(theme.typography.bodyPrimary)
                                .fontWeight(.semibold)
                                .foregroundStyle(theme.colors.inkOnAccent)
                                .lineLimit(1)
                        }
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudSecondary)
                        .background(theme.colors.accentPrimary, in: buttonShape)
                    }
                    .buttonStyle(.plain)
                }

                Button {
                    TvHaptics.trigger(.selection)
                    onDismissToMap()
                } label: {
                    Text("На карту")
                        .tvTextStyle(theme.typography.bodyPrimary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .lineLimit(1)
                        .padding(.horizontal, theme.metrics.spacingLg)
                        .frame(maxWidth: showPostcardButton ? nil : .infinity, minHeight: theme.metrics.touchHudSecondary)
                        .background(theme.colors.surfaceElevated, in: buttonShape)
                        .overlay(buttonShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, theme.metrics.safeAreaSide)
            .padding(.top, theme.metrics.spacingMd)
            .padding(.bottom, theme.metrics.spacingSm)
        }
        .background(theme.colors.surfaceBase)
    }
}

private struct PostRideQuarantineReviewView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore

    var body: some View {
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

                    if let errorMessage = store.postRide.errorMessage {
                        TvToast(message: errorMessage, tone: .error)
                    }

                    TvPrimaryButton(title: "ОТКРЫТКА 9:16") {
                        store.navigate(to: .postRideShareCard)
                    }
                }
            }
        }
        .background(theme.colors.surfaceBase)
    }
}

public struct PostRideAntiCheatView: View {
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        // Show anti-cheat quarantine card ONLY when hasQuarantinedSegments == true; clean rides open emotional Post-Ride Celebration.
        if store.postRide.hasQuarantinedSegments {
            PostRideQuarantineReviewView(store: store)
        } else {
            PostRideCelebrationView(store: store)
        }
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

private struct PostcardFooterView: View {
    @Environment(\.tvTheme) private var theme
    let acceptedHexCount: Int
    let acceptedDistanceKm: String
    let regionTitle: String
    let unlockedPercentRu: String
    let privacyFooterLabel: String
    let isPrivacyMasked: Bool

    var body: some View {
        let hexWord = PostRideShareCardView.russianHexWordLowercase(for: acceptedHexCount)
        let formattedDistance = acceptedDistanceKm.replacingOccurrences(of: ".", with: ",")

        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            Text("+\(acceptedHexCount) \(hexWord) · \(formattedDistance) км")
                .tvTextStyle(theme.typography.titleLarge)
                .fontWeight(.bold)
                .monospacedDigit()
                .foregroundStyle(theme.colors.accentPrimary)
                .fixedSize(horizontal: false, vertical: true)

            Text("\(regionTitle) · открыто \(unlockedPercentRu)")
                .tvTextStyle(theme.typography.headingH2)
                .foregroundStyle(theme.colors.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)

            Text("TraVerse · traverse.bike")
                .tvTextStyle(theme.typography.bodyCaption)
                .foregroundStyle(theme.colors.inkSecondary)

            HStack(spacing: theme.metrics.spacingXs) {
                TvIconView(
                    .shield,
                    size: theme.metrics.spacingMd,
                    color: isPrivacyMasked ? theme.colors.accentPrimary : theme.colors.inkMuted,
                    weight: .medium
                )
                Text(privacyFooterLabel)
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(theme.colors.inkMuted)
                    .lineLimit(1)
                Spacer(minLength: theme.metrics.spacingSm)
                Text("© OpenStreetMap")
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(theme.colors.inkMuted)
                    .lineLimit(1)
            }
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceDock)
    }
}

private struct PostcardShareActionBar: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    let isEnabled: Bool
    let isLoading: Bool
    let onShare: () -> Void
    let onDismissToMap: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let buttonShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        VStack(spacing: 0) {
            Rectangle()
                .fill(theme.colors.borderSubtle)
                .frame(height: sizing.hairline)

            Group {
                if dynamicTypeSize.isAccessibilitySize {
                    VStack(spacing: theme.metrics.spacingSm) {
                        shareButton(buttonShape: buttonShape)
                        mapButton(buttonShape: buttonShape, sizing: sizing, fullWidth: true)
                    }
                } else {
                    HStack(spacing: theme.metrics.spacingSm) {
                        shareButton(buttonShape: buttonShape)
                        mapButton(buttonShape: buttonShape, sizing: sizing, fullWidth: false)
                    }
                }
            }
            .padding(.horizontal, theme.metrics.safeAreaSide)
            .padding(.top, theme.metrics.spacingMd)
            .padding(.bottom, theme.metrics.spacingSm)
        }
        .background(theme.colors.surfaceBase)
    }

    private func shareButton(buttonShape: RoundedRectangle) -> some View {
        Button {
            TvHaptics.trigger(.mediumImpact)
            onShare()
        } label: {
            HStack(spacing: theme.metrics.spacingSm) {
                if isLoading {
                    ProgressView()
                        .tint(theme.colors.inkOnAccent)
                } else {
                    TvIconView(.share, size: theme.metrics.spacingMd, color: theme.colors.inkOnAccent, weight: .semibold)
                }
                Text("Поделиться")
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .fontWeight(.semibold)
                    .foregroundStyle(theme.colors.inkOnAccent)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudSecondary)
            .background(isEnabled ? theme.colors.accentPrimary : theme.colors.surfaceElevated, in: buttonShape)
            .opacity(isEnabled ? 1.0 : 0.55)
        }
        .buttonStyle(.plain)
        .disabled(!isEnabled || isLoading)
    }

    private func mapButton(buttonShape: RoundedRectangle, sizing: TraVerseUiLayoutMetrics, fullWidth: Bool) -> some View {
        Button {
            TvHaptics.trigger(.selection)
            onDismissToMap()
        } label: {
            Text("На карту")
                .tvTextStyle(theme.typography.bodyPrimary)
                .fontWeight(.semibold)
                .foregroundStyle(theme.colors.inkPrimary)
                .lineLimit(1)
                .padding(.horizontal, theme.metrics.spacingLg)
                .frame(maxWidth: fullWidth ? .infinity : nil, minHeight: theme.metrics.touchHudSecondary)
                .background(theme.colors.surfaceElevated, in: buttonShape)
                .overlay(buttonShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
        }
        .buttonStyle(.plain)
    }
}

private struct PostcardExportCanvasView: View {
    let theme: TvTheme
    let mapContext: TraVerseMapViewportContext
    let acceptedHexCount: Int
    let acceptedDistanceKm: String
    let regionTitle: String
    let unlockedPercentRu: String
    let isPrivacyZoneMasked: Bool
    let privacyZoneName: String
    let privacyZoneRadiusMeters: Int?
    #if canImport(UIKit)
    let mapSnapshotImage: UIImage?
    #endif

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let privacyFooter = PostRideShareCardView.compactPrivacyFooterText(
            isPrivacyZoneMasked: isPrivacyZoneMasked,
            privacyZoneName: privacyZoneName,
            privacyZoneRadiusMeters: privacyZoneRadiusMeters
        )

        VStack(spacing: 0) {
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

            PostcardFooterView(
                acceptedHexCount: acceptedHexCount,
                acceptedDistanceKm: acceptedDistanceKm,
                regionTitle: regionTitle,
                unlockedPercentRu: unlockedPercentRu,
                privacyFooterLabel: privacyFooter,
                isPrivacyMasked: isPrivacyZoneMasked
            )
        }
        .background(theme.colors.surfaceBase)
        .clipShape(cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
        .tvTheme(theme)
    }
}

public struct PostRideShareCardView: View {
    @Environment(\.tvTheme) private var theme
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

    public static func compactPrivacyFooterText(
        isPrivacyZoneMasked: Bool,
        privacyZoneName: String,
        privacyZoneRadiusMeters: Int? = nil
    ) -> String {
        if isPrivacyZoneMasked {
            if let radiusMeters = privacyZoneRadiusMeters {
                return "\(privacyZoneName) скрыт · \(PrivacyZoneUiSnapshot.formatRadiusRu(Double(radiusMeters)))"
            }
            return "\(privacyZoneName) скрыт"
        }
        return "Зона «\(privacyZoneName)» не настроена"
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let hasActivePrivacyZone = store.atlasMap.privacyZoneMasked && store.postRide.activePrivacyZoneCount > 0
        let activeRadius = hasActivePrivacyZone ? (store.postRide.privacyZoneRadiusMeters ?? store.privacyZone.radiusMeters) : nil
        let privacyFooter = Self.compactPrivacyFooterText(
            isPrivacyZoneMasked: hasActivePrivacyZone,
            privacyZoneName: store.postRide.privacyZoneName,
            privacyZoneRadiusMeters: activeRadius
        )
        let cardTheme: TvTheme = {
            switch store.postRide.postcardThemePreset {
            case .alabaster: return TvTheme.alabasterLight
            case .alpine: return TvTheme.alpineLight
            case .obsidian: return TvTheme.obsidianDark
            }
        }()

        ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                TraVerseNavigationBackBar(
                    parentLabel: store.backParentTitle,
                    title: "Открытка 9:16",
                    trailingBadge: nil,
                    onBack: { store.navigateBack() }
                )

                PostcardStylePresetPicker(
                    selected: store.postRide.postcardThemePreset,
                    onSelect: { store.setPostRidePostcardThemePreset($0) }
                )

                VStack(spacing: 0) {
                    TraVerseMapViewportBackdrop(
                        context: store.makeMapViewportContext(for: .sharePostcard, bottomInsetOverride: 0),
                        provider: store.mapViewportProvider
                    )
                    .frame(maxWidth: .infinity, minHeight: sizing.postcardMapHeight, maxHeight: sizing.postcardMapHeight)
                    .clipped()

                    PostcardFooterView(
                        acceptedHexCount: store.postRide.acceptedHexCount,
                        acceptedDistanceKm: store.postRide.acceptedDistanceKm,
                        regionTitle: store.atlasMap.locationTitle,
                        unlockedPercentRu: store.atlasMap.formattedUnlockedPercentRu,
                        privacyFooterLabel: privacyFooter,
                        isPrivacyMasked: hasActivePrivacyZone
                    )
                }
                .tvTheme(cardTheme)
                .clipShape(cardShape)
                .overlay(cardShape.strokeBorder(cardTheme.colors.borderSubtle, lineWidth: sizing.hairline))

                if !store.postRide.isSocialShareEligible {
                    TvStatusBanner(
                        title: "Ограничение Apple Health",
                        message: "Треки, импортированные из Apple Health, нельзя публиковать во внешние соцсети.",
                        tone: .info
                    )
                } else if let errorMessage = store.postRide.errorMessage {
                    TvToast(message: errorMessage, tone: .info)
                }
            }
            .padding(.horizontal, theme.metrics.safeAreaSide)
            .padding(.vertical, theme.metrics.spacingMd)
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            PostcardShareActionBar(
                isEnabled: store.postRide.isSocialShareEligible,
                isLoading: store.postRide.isPreparingExport,
                onShare: { handleShareTap() },
                onDismissToMap: { store.dismissPostcardToAtlas() }
            )
        }
        .background(theme.colors.surfaceBase)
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
        let selectedTheme: TvTheme = {
            switch store.postRide.postcardThemePreset {
            case .alabaster: return TvTheme.alabasterLight
            case .alpine: return TvTheme.alpineLight
            case .obsidian: return TvTheme.obsidianDark
            }
        }()
        guard let pngURL = Self.renderPostcardPng(store: store, theme: selectedTheme) else {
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
        let mapContext = store.makeMapViewportContext(for: .sharePostcard, bottomInsetOverride: 0)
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
            unlockedPercentRu: store.atlasMap.formattedUnlockedPercentRu,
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
            unlockedPercentRu: store.atlasMap.formattedUnlockedPercentRu,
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

    internal static func russianHexWordLowercase(for count: Int) -> String {
        russianHexWord(for: count).lowercased()
    }
}

private struct PostcardStylePresetPicker: View {
    @Environment(\.tvTheme) private var theme
    let selected: TvVisualPreset
    let onSelect: (TvVisualPreset) -> Void

    private static let presets: [(TvVisualPreset, String)] = [
        (.alabaster, "Alabaster"),
        (.alpine, "Alpine"),
        (.obsidian, "Obsidian"),
    ]

    var body: some View {
        let itemShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let containerShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd + theme.metrics.spacingXs, style: .continuous)

        HStack(spacing: theme.metrics.spacingXs) {
            ForEach(Self.presets, id: \.0) { preset, title in
                let isSelected = preset == selected
                Button {
                    TvHaptics.trigger(.selection)
                    onSelect(preset)
                } label: {
                    Text(title)
                        .tvTextStyle(theme.typography.bodySecondary)
                        .fontWeight(isSelected ? .semibold : .regular)
                        .foregroundStyle(isSelected ? theme.colors.inkOnAccent : theme.colors.inkSecondary)
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                        .background(isSelected ? theme.colors.accentPrimary : Color.clear, in: itemShape)
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(isSelected ? [.isSelected] : [])
            }
        }
        .padding(theme.metrics.spacingXs)
        .background(theme.colors.surfaceElevated, in: containerShape)
    }
}
