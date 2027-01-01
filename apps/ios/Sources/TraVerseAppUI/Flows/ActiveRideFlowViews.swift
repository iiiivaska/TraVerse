import SwiftUI
import TraVerseDesignSystem
#if canImport(UIKit)
import UIKit
#endif
#if canImport(ImageIO)
import ImageIO
#endif

// MARK: - TraVerse 2.0 0.4s 100% Opaque Active Ride HUD Subviews (Compact Stack Frames)

internal enum ActiveRideHudControlPolicy {
    struct QuickControlSet: Equatable, Sendable {
        let showsRainLockButton: Bool
        let showsSunlightToggle: Bool
        let showsVoiceToggle: Bool
        let controlsEnabled: Bool
    }

    static func quickControls(hasManeuver: Bool, isScreenLocked: Bool) -> QuickControlSet {
        _ = hasManeuver
        return QuickControlSet(
            showsRainLockButton: true,
            showsSunlightToggle: true,
            showsVoiceToggle: true,
            controlsEnabled: !isScreenLocked
        )
    }
}

internal enum PostRideSpeedFormatter {
    static func resolvedAvgSpeedLabel(
        activeAvgSpeedRaw: String,
        acceptedDistanceKmRaw: String,
        durationFormatted: String
    ) -> String {
        let parsedActive = Double(activeAvgSpeedRaw.replacingOccurrences(of: ",", with: ".")) ?? 0
        if parsedActive > 0.1 {
            return "\(String(format: "%.1f", parsedActive).replacingOccurrences(of: ".", with: ",")) км/ч"
        }
        let distKm = Double(acceptedDistanceKmRaw.replacingOccurrences(of: ",", with: ".")) ?? 0
        let parts = durationFormatted.split(separator: ":").compactMap { Double($0) }
        let totalHours: Double
        if parts.count == 2 {
            // TraVerseUiFormatters.formatElapsed formats rides < 1h as MM:SS.
            totalHours = parts[0] / 60.0 + parts[1] / 3600.0
        } else if parts.count == 3 {
            totalHours = parts[0] + parts[1] / 60.0 + parts[2] / 3600.0
        } else {
            totalHours = 0
        }
        if distKm > 0.1, totalHours > 0 {
            let computed = min(99.9, distKm / totalHours)
            return "\(String(format: "%.1f", computed).replacingOccurrences(of: ".", with: ",")) км/ч"
        }
        return "0,0 км/ч"
    }
}

internal enum PostRidePrivacyBadgePolicy {
    struct ResolvedState: Equatable, Sendable {
        let isMaskedOnHeroMap: Bool
        let effectiveRadiusMeters: Int?
        let shieldLabel: String?
    }

    static func resolve(
        atlasPrivacyZoneMasked: Bool,
        activePrivacyZoneCount: Int,
        postRideZoneName: String,
        postRideRadiusMeters: Int?,
        providerFirstZoneRadiusMeters: Int?,
        fallbackEditorRadiusMeters: Int?
    ) -> ResolvedState {
        let hasActiveZone = atlasPrivacyZoneMasked && activePrivacyZoneCount > 0
        let isMaskedOnMap = LiveMapLibreViewportProvider.shouldMaskPrivacyZones(
            style: .postRideCelebration,
            privacyZoneMasked: hasActiveZone
        )
        guard isMaskedOnMap else {
            return ResolvedState(isMaskedOnHeroMap: false, effectiveRadiusMeters: nil, shieldLabel: nil)
        }
        let radius = postRideRadiusMeters ?? providerFirstZoneRadiusMeters ?? fallbackEditorRadiusMeters
        let label = PostRideShareCardView.compactPrivacyFooterText(
            isPrivacyZoneMasked: true,
            privacyZoneName: postRideZoneName,
            privacyZoneRadiusMeters: radius
        )
        return ResolvedState(isMaskedOnHeroMap: true, effectiveRadiusMeters: radius, shieldLabel: label)
    }
}

private struct HudUtilityQuickControls: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    let hasManeuver: Bool

    var body: some View {
        let isSunlight = theme.isOpaqueSurfaceRequired
        let controls = ActiveRideHudControlPolicy.quickControls(
            hasManeuver: hasManeuver,
            isScreenLocked: store.activeRide.isScreenLocked
        )
        let controlShape = Capsule()
        let borderColor = isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle
        let borderWidth: TvDimension = isSunlight ? 1.5 : 1.0

        HStack(spacing: theme.metrics.spacingSm) {
            if controls.showsRainLockButton {
                Button {
                    store.setRideScreenLocked(true)
                } label: {
                    TvIconView(
                        .rainDrop,
                        size: theme.metrics.spacingLg,
                        color: store.activeRide.isScreenLocked ? theme.colors.inkMuted : theme.colors.inkPrimary,
                        weight: .semibold
                    )
                    .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                    .background(theme.colors.surfaceHudCard, in: controlShape)
                    .overlay(controlShape.strokeBorder(borderColor, lineWidth: borderWidth))
                }
                .buttonStyle(.plain)
                .disabled(!controls.controlsEnabled)
                .accessibilityLabel("Включить защиту от дождя")
            }

            if controls.showsSunlightToggle {
                Button {
                    TvHaptics.trigger(.selection)
                    let nextRoute: TraVerseScreenRoute = store.currentRoute == .rideHudActiveSunlight
                        ? .rideHudActiveNight
                        : .rideHudActiveSunlight
                    store.navigate(to: nextRoute)
                } label: {
                    Image(systemName: isSunlight ? "sun.max.fill" : "moon.fill")
                        .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .semibold))
                        .foregroundStyle(isSunlight ? theme.colors.inkInverse : theme.colors.inkPrimary)
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                        .background(isSunlight ? theme.colors.inkPrimary : theme.colors.surfaceHudCard, in: controlShape)
                        .overlay(controlShape.strokeBorder(borderColor, lineWidth: borderWidth))
                }
                .buttonStyle(.plain)
                .disabled(!controls.controlsEnabled)
                .accessibilityLabel(isSunlight ? "Режим яркого солнца включён" : "Включить режим яркого солнца")
            }

            if controls.showsVoiceToggle {
                Button {
                    TvHaptics.trigger(.selection)
                    store.toggleRideVoiceGuidance()
                } label: {
                    Image(systemName: store.activeRide.isVoiceGuidanceEnabled ? "speaker.wave.2.fill" : "speaker.slash.fill")
                        .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .semibold))
                        .foregroundStyle(store.activeRide.isVoiceGuidanceEnabled ? theme.colors.inkPrimary : theme.colors.inkSecondary)
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                        .background(theme.colors.surfaceHudCard, in: controlShape)
                        .overlay(controlShape.strokeBorder(borderColor, lineWidth: borderWidth))
                }
                .buttonStyle(.plain)
                .disabled(!controls.controlsEnabled)
                .accessibilityLabel(store.activeRide.isVoiceGuidanceEnabled ? "Выключить озвучку" : "Включить озвучку")
            }
        }
    }
}

private struct HudManeuverOrFreeRideTopBar: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore

    var body: some View {
        let bannerShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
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
            let isSunlight = theme.isOpaqueSurfaceRequired

            VStack(alignment: .leading, spacing: theme.metrics.spacingXs + theme.metrics.spacingXs * 0.5) {
                HStack(spacing: theme.metrics.spacingMd) {
                    ZStack {
                        TvIconView(
                            store.activeRide.maneuverIcon,
                            size: theme.metrics.touchMin,
                            color: theme.colors.hudManeuverArrow,
                            weight: .bold
                        )
                        if roundaboutExit > 0 {
                            Text("\(roundaboutExit)")
                                .tvTextStyle(theme.typography.captionMetric)
                                .fontWeight(.bold)
                                .foregroundStyle(theme.colors.hudManeuverInk)
                        }
                    }
                    .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)

                    VStack(alignment: .leading, spacing: theme.metrics.spacingXs * 0.5) {
                        Text(distanceText)
                            .tvTextStyle(theme.typography.hudManeuverDistance)
                            .monospacedDigit()
                            .foregroundStyle(theme.colors.hudManeuverInk)
                            .lineLimit(1)
                            .minimumScaleFactor(0.65)

                        Text(streetText)
                            .tvTextStyle(theme.typography.bodyMedium)
                            .foregroundStyle(theme.colors.hudManeuverInk.opacity(isSunlight ? 1.0 : 0.90))
                            .lineLimit(1)
                            .truncationMode(.tail)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.horizontal, theme.metrics.spacingLg)
                .padding(.vertical, theme.metrics.spacingMd)
                .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudPrimary + theme.metrics.spacingLg)
                .background(theme.colors.hudManeuverBg, in: bannerShape)

                HStack(spacing: theme.metrics.spacingSm) {
                    if let thenText = store.activeRide.thenManeuverText, !thenText.isEmpty {
                        HudThenManeuverPill(
                            text: thenText,
                            icon: store.activeRide.thenManeuverIcon ?? .straight
                        )
                    } else {
                        Spacer(minLength: 0)
                    }

                    Spacer(minLength: theme.metrics.spacingXs)

                    HudUtilityQuickControls(store: store, hasManeuver: true)
                }
            }
        } else {
            let isSunlight = theme.isOpaqueSurfaceRequired
            let isPaused = store.activeRide.phase == .paused || store.activeRide.isAutoPaused
            let statusTitle: String = store.activeRide.isAutoPaused
                ? "Автопауза"
                : (store.activeRide.phase == .paused ? "Пауза"
                    : ((store.isPhoneGuidanceRide ? store.activeRide.maneuverInstructionText : nil) ?? "Запись идёт"))
            let statusShape = Capsule()
            HStack(spacing: theme.metrics.spacingSm) {
                HStack(spacing: theme.metrics.spacingSm) {
                    Circle()
                        .fill(isPaused ? theme.colors.wearSoon : theme.colors.wearOk)
                        .frame(width: theme.metrics.spacingSm, height: theme.metrics.spacingSm)
                        .accessibilityHidden(true)

                    VStack(alignment: .leading, spacing: 0) {
                        Text(statusTitle)
                            .tvTextStyle(theme.typography.bodySecondary)
                            .fontWeight(.semibold)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .lineLimit(2)
                        if !isPaused && statusTitle != "Запись идёт" {
                            Text("Запись идёт")
                                .tvTextStyle(theme.typography.bodyCaption)
                                .foregroundStyle(theme.colors.inkSecondary)
                        }
                    }
                }
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(minHeight: theme.metrics.touchMin)
                .background(theme.colors.surfaceHudCard, in: statusShape)
                .overlay(statusShape.strokeBorder(isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle, lineWidth: isSunlight ? 1.5 : 1.0))

                Spacer(minLength: theme.metrics.spacingXs)

                HudUtilityQuickControls(store: store, hasManeuver: false)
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
        let isSunlight = theme.isOpaqueSurfaceRequired
        let shape = Capsule()
        let bgColor = isSunlight ? theme.colors.inkPrimary : theme.colors.surfaceHudCard
        let fgColor = isSunlight ? theme.colors.inkInverse : theme.colors.inkPrimary

        HStack(spacing: theme.metrics.spacingSm) {
            TvIconView(icon, size: theme.metrics.spacingMd + theme.metrics.spacingXs, color: fgColor, weight: .bold)
            Text(text)
                .tvTextStyle(theme.typography.captionMetric)
                .fontWeight(.semibold)
                .monospacedDigit()
                .foregroundStyle(fgColor)
                .lineLimit(1)
        }
        .padding(.horizontal, theme.metrics.spacingMd)
        .frame(minHeight: theme.metrics.spacing2xl + theme.metrics.spacingXs)
        .background(bgColor, in: shape)
        .overlay(shape.strokeBorder(isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle, lineWidth: isSunlight ? 1.5 : 0.5))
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

private struct HudCockpitTelemetryDeck: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject var store: TraVerseUiStore

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let isSunlight = theme.isOpaqueSurfaceRequired
        let isPaused = store.activeRide.phase == .paused
        let isFinalizing = store.activeRide.phase == .finalizing
        let speedText = store.activeRide.liveSpeedKmhFormatted.replacingOccurrences(of: ".", with: ",")
        let distText = store.activeRide.distanceKmFormatted.replacingOccurrences(of: ".", with: ",")
        let gainInt = Int(max(0.0, store.activeRide.elevationGainMeters).rounded())
        let hexCount = Int(store.activeRide.newHexesFormatted) ?? 0
        let hexWord = PostRideShareCardView.russianHexWordLowercase(for: hexCount)
        let buttonShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let heroSpeedSize: TvDimension = theme.metrics.touchHudPrimary - theme.metrics.spacingXs

        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            if store.activeRide.isPendingFinishUndoActive {
                HudFinishUndoBanner(
                    secondsRemaining: store.activeRide.pendingFinishUndoSecondsRemaining,
                    onUndo: { store.cancelPendingRideFinishUndo() },
                    onConfirmNow: { store.finishActiveRide() }
                )
            }

            // Hero 60pt Tabular Speed + New Hexes Delta (21:1 in Sunlight HUD)
            HStack(alignment: .firstTextBaseline, spacing: theme.metrics.spacingSm) {
                Text(speedText)
                    .font(theme.typography.symbolFont(size: heroSpeedSize, weight: .heavy))
                    .monospacedDigit()
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)

                Text("км/ч")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .fontWeight(.semibold)
                    .foregroundStyle(theme.colors.inkSecondary)

                Spacer(minLength: theme.metrics.spacingSm)

                HStack(spacing: theme.metrics.spacingXs) {
                    TvIconView(.hexagon, size: theme.metrics.spacingMd, color: theme.colors.accentSecondary, weight: .semibold, filled: true)
                    Text("+\(hexCount) \(hexWord)")
                        .tvTextStyle(theme.typography.bodyMedium)
                        .fontWeight(.bold)
                        .monospacedDigit()
                        .foregroundStyle(theme.colors.accentSecondary)
                        .lineLimit(1)
                }
                .padding(.horizontal, theme.metrics.spacingMd)
                .padding(.vertical, theme.metrics.spacingXs + sizing.borderStrong)
                .background(theme.colors.accentSecondarySoft, in: Capsule())
            }

            // Clean 3-up compact metrics (zero nested card boxes)
            HStack(spacing: theme.metrics.spacingMd) {
                cockpitStatColumn(value: "\(distText) км", label: "Дистанция")
                cockpitStatColumn(value: store.activeRide.elapsedFormatted, label: "Время")
                cockpitStatColumn(value: "↑ \(gainInt) м", label: "Набор")
            }

            if store.activeRide.isScreenLocked {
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
                .frame(height: theme.metrics.touchHudSecondary)
            } else {
                HStack(spacing: theme.metrics.spacingSm + sizing.borderStrong) {
                    Button {
                        TvHaptics.trigger(.mediumImpact)
                        store.toggleRidePause()
                    } label: {
                        ViewThatFits(in: .horizontal) {
                            HStack(spacing: theme.metrics.spacingSm) {
                                TvIconView(
                                    isPaused ? .play : .pause,
                                    size: theme.metrics.spacingLg,
                                    color: theme.colors.inkPrimary,
                                    weight: .semibold
                                )
                                Text(isPaused ? "Продолжить" : "Пауза")
                                    .tvTextStyle(theme.typography.buttonLabel)
                                    .foregroundStyle(theme.colors.inkPrimary)
                                    .fixedSize(horizontal: true, vertical: false)
                            }
                            Text(isPaused ? "Продолжить" : "Пауза")
                                .tvTextStyle(theme.typography.buttonLabel)
                                .foregroundStyle(theme.colors.inkPrimary)
                                .lineLimit(1)
                                .minimumScaleFactor(0.7)
                        }
                        .frame(maxWidth: .infinity)
                        .frame(height: sizing.primaryCtaHeight)
                        .background(theme.colors.surfaceSunken, in: buttonShape)
                        .overlay(
                            buttonShape.strokeBorder(
                                isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle,
                                lineWidth: isSunlight ? sizing.borderMedium : sizing.hairline
                            )
                        )
                    }
                    .buttonStyle(.plain)
                    .frame(maxWidth: theme.metrics.touchHudPrimary + theme.metrics.touchMin + theme.metrics.spacingSm)
                    .disabled(isFinalizing)
                    .accessibilityLabel(isPaused ? "Продолжить поездку" : "Пауза поездки")

                    HudDangerHoldFinishButton(
                        title: "Финиш",
                        hint: "Удерживайте 1,5 с",
                        holdingTitle: "Завершаем…",
                        holdDurationSeconds: TvMotion.holdConfirm.durationSeconds,
                        enabled: !isFinalizing && !store.activeRide.isPendingFinishUndoActive,
                        overrideReduceMotion: reduceMotion
                    ) {
                        store.finishActiveRideWithUndoWindow()
                    }
                }
            }
        }
        .padding(.horizontal, theme.metrics.safeAreaSide)
        .padding(.top, theme.metrics.spacingMd)
        .padding(.bottom, theme.metrics.spacingMd)
        .background(theme.colors.surfacePrimary)
        .overlay(alignment: .top) {
            Rectangle()
                .fill(isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle)
                .frame(height: isSunlight ? sizing.borderMedium : sizing.hairline)
        }
    }

    private func cockpitStatColumn(value: String, label: String) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingXs * 0.5) {
            Text(value)
                .tvTextStyle(theme.typography.metricInline)
                .fontWeight(.bold)
                .monospacedDigit()
                .foregroundStyle(theme.colors.inkPrimary)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Text(label)
                .tvTextStyle(theme.typography.captionMetric)
                .foregroundStyle(theme.colors.inkSecondary)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

internal enum HudDangerHoldFinishPolicy {
    enum Transition: Equatable, Sendable {
        case startHold
        case cancelHold
        case resetAndCancel
    }

    static func resolveTransition(
        phase: TvHoldGesturePhase,
        enabled: Bool,
        hasConfirmedCurrentGesture: Bool
    ) -> Transition {
        switch phase {
        case .insideBounds:
            return (enabled && !hasConfirmedCurrentGesture) ? .startHold : .cancelHold
        case .outsideBounds:
            return .cancelHold
        case .idle:
            return .resetAndCancel
        }
    }
}

private struct HudDangerHoldFinishButton: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
    // INVARIANT: @GestureState automatically resets to .idle on iOS system gesture cancellation
    // (Notification Center, Control Center, incoming call), guaranteeing holdTask cancellation.
    @GestureState private var gesturePhase: TvHoldGesturePhase = .idle
    @State private var buttonSize: CGSize = .zero
    @State private var holdProgress: Double = 0
    @State private var hasConfirmedCurrentGesture = false
    @State private var holdGeneration = 0
    @State private var holdTask: Task<Void, Never>?

    let title: String
    let hint: String
    let holdingTitle: String
    let holdDurationSeconds: Double
    let enabled: Bool
    let overrideReduceMotion: Bool
    let onComplete: () -> Void

    private var isActivelyHolding: Bool {
        gesturePhase == .insideBounds && enabled && !hasConfirmedCurrentGesture
    }

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let isSunlight = theme.isOpaqueSurfaceRequired
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let reduceMotion = overrideReduceMotion || systemReduceMotion
        let fgColor = enabled ? theme.colors.statusDanger : theme.colors.inkMuted
        let bgColor = isSunlight ? theme.colors.surfacePrimary : theme.colors.statusDangerSoft
        let borderColor = enabled
            ? (isSunlight ? theme.colors.statusDanger : theme.colors.statusDanger.opacity(0.32))
            : theme.colors.borderSubtle
        let borderWidth = isSunlight ? sizing.borderStrong : sizing.hairline

        VStack(spacing: theme.metrics.spacingXs) {
            HStack(spacing: theme.metrics.spacingXs) {
                TvIconView(.finishFlag, size: theme.metrics.spacingLg, color: fgColor, weight: .semibold)
                Text(title)
                    .tvTextStyle(theme.typography.buttonLabel)
                    .fontWeight(.bold)
            }
            ZStack {
                Text(hint).opacity(isActivelyHolding ? 0 : 1)
                Text(holdingTitle).opacity(isActivelyHolding ? 1 : 0)
            }
            .tvTextStyle(theme.typography.captionMetric)
        }
        .foregroundStyle(fgColor)
        .multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true)
        .padding(.horizontal, theme.metrics.spacingSm)
        .padding(.vertical, theme.metrics.spacingXs)
        .frame(maxWidth: .infinity, minHeight: sizing.primaryCtaHeight)
        .background {
            GeometryReader { geo in
                Rectangle()
                    .fill(theme.colors.statusDangerSoft)
                    .frame(
                        width: isActivelyHolding && holdProgress > 0
                            ? geo.size.width * CGFloat(min(max(holdProgress, 0), 1))
                            : 0
                    )
                    .onAppear { buttonSize = geo.size }
                    .onChange(of: geo.size) { newSize in
                        buttonSize = newSize
                    }
            }
            .background(bgColor)
            .clipShape(shape)
        }
        .overlay(shape.strokeBorder(borderColor, lineWidth: borderWidth))
        .contentShape(shape)
        .gesture(
            DragGesture(minimumDistance: 0)
                .updating($gesturePhase) { value, state, _ in
                    state = TvHoldActionMath.resolveGesturePhase(
                        isGestureActive: true,
                        location: value.location,
                        boundsSize: buttonSize
                    )
                }
                .onEnded { _ in
                    hasConfirmedCurrentGesture = false
                    cancelHold()
                }
        )
        .onChange(of: gesturePhase) { phase in
            switch HudDangerHoldFinishPolicy.resolveTransition(
                phase: phase,
                enabled: enabled,
                hasConfirmedCurrentGesture: hasConfirmedCurrentGesture
            ) {
            case .startHold:
                startHold(reduceMotion: reduceMotion)
            case .cancelHold:
                cancelHold()
            case .resetAndCancel:
                hasConfirmedCurrentGesture = false
                cancelHold()
            }
        }
        .onChange(of: enabled) { isEnabled in
            if !isEnabled {
                hasConfirmedCurrentGesture = false
                cancelHold()
            }
        }
        .onDisappear {
            hasConfirmedCurrentGesture = false
            cancelHold()
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(title)
        .accessibilityHint(hint)
        .accessibilityAddTraits(.isButton)
        .accessibilityAction {
            guard enabled else { return }
            TvHaptics.trigger(.heavyImpact)
            onComplete()
        }
    }

    private func startHold(reduceMotion: Bool) {
        guard holdTask == nil, enabled, !hasConfirmedCurrentGesture else { return }
        holdGeneration &+= 1
        let generation = holdGeneration
        holdProgress = 0
        TvHaptics.trigger(.lightImpact)
        let duration = max(0.35, holdDurationSeconds)
        if !reduceMotion {
            withAnimation(.linear(duration: duration)) {
                holdProgress = 1.0
            }
        } else {
            holdProgress = 1.0
        }
        holdTask = Task { @MainActor in
            do {
                try await Task.sleep(nanoseconds: UInt64(duration * 1_000_000_000))
            } catch {
                return
            }
            guard !Task.isCancelled,
                  holdGeneration == generation,
                  gesturePhase == .insideBounds,
                  enabled,
                  !hasConfirmedCurrentGesture else { return }
            hasConfirmedCurrentGesture = true
            holdTask = nil
            holdProgress = 0
            TvHaptics.trigger(.heavyImpact)
            onComplete()
        }
    }

    private func cancelHold() {
        holdGeneration &+= 1
        holdTask?.cancel()
        holdTask = nil
        holdProgress = 0
    }
}

private struct ActiveRideHudShellView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    let isNight: Bool

    var body: some View {
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        // INVARIANT: Active Ride HUD hides Tab Dock; Sunlight mode disables glass blur with >= 12:1 contrast & 1.5pt borders.
        VStack(spacing: 0) {
            ZStack(alignment: .top) {
                TraVerseMapViewportBackdrop(
                    context: store.makeMapViewportContext(for: .sunlightActiveRide, bottomInsetOverride: 0),
                    provider: store.mapViewportProvider
                )
                .ignoresSafeArea(edges: .top)
                .frame(maxWidth: .infinity, maxHeight: .infinity)

                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    HudManeuverOrFreeRideTopBar(store: store)

                    if store.activeRide.isRerouting {
                        HudReroutingBanner()
                    }

                    if store.activeRide.showsWeakGpsWarning {
                        HudGpsWeakBar()
                    }

                    Spacer(minLength: 0)

                    HStack {
                        if store.activeRide.isAutoPaused {
                            HudAutoPauseBadge()
                        }
                        Spacer(minLength: 0)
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
                        }
                    }
                }
                .padding(.horizontal, theme.metrics.safeAreaSide)
                .padding(.top, theme.metrics.spacingXs)
                .padding(.bottom, theme.metrics.spacingMd)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            if let errorMessage = store.activeRide.errorMessage {
                TvToast(message: errorMessage, tone: .error)
                    .padding(.horizontal, theme.metrics.safeAreaSide)
                    .padding(.vertical, theme.metrics.spacingXs)
                    .background(theme.colors.surfacePrimary)
            }

            HudCockpitTelemetryDeck(store: store)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(theme.colors.surfacePrimary)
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

private struct PostRidePrivacyShieldPill: View {
    @Environment(\.tvTheme) private var theme
    let text: String
    let isMasked: Bool

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let shape = Capsule()
        HStack(spacing: theme.metrics.spacingXs + sizing.borderStrong) {
            Image(systemName: "shield.lefthalf.filled")
                .font(theme.typography.symbolFont(size: theme.metrics.spacingMd + sizing.hairline, weight: .semibold))
                .foregroundStyle(isMasked ? theme.colors.statusOk : theme.colors.inkTertiary)
            Text(text)
                .tvTextStyle(theme.typography.captionMetric)
                .fontWeight(.semibold)
                .monospacedDigit()
                .foregroundStyle(theme.colors.inkPrimary)
                .lineLimit(1)
        }
        .padding(.horizontal, theme.metrics.spacingMd)
        .padding(.vertical, theme.metrics.spacingXs + sizing.borderStrong)
        .background(theme.colors.surfaceGlass, in: shape)
        .overlay(shape.strokeBorder(theme.colors.surfaceGlassBorder, lineWidth: sizing.hairline))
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
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let localizedDist = store.postRide.acceptedDistanceKm.replacingOccurrences(of: ".", with: ",")
        let gainInt = Int(max(0.0, store.postRide.elevationGainMeters).rounded())
        let providerRadius = (store.mapViewportProvider as? LiveMapLibreViewportProvider)?
            .maskedPrivacyZones
            .first
            .map { Int($0.radiusMeters.rounded()) }
        let privacyBadge = PostRidePrivacyBadgePolicy.resolve(
            atlasPrivacyZoneMasked: store.atlasMap.privacyZoneMasked,
            activePrivacyZoneCount: store.postRide.activePrivacyZoneCount,
            postRideZoneName: store.postRide.privacyZoneName,
            postRideRadiusMeters: store.postRide.privacyZoneRadiusMeters,
            providerFirstZoneRadiusMeters: providerRadius,
            fallbackEditorRadiusMeters: store.privacyZone.radiusMeters
        )
        let heroDistSize: TvDimension = theme.metrics.spacing2xl + theme.metrics.spacingMd

        ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: theme.metrics.spacingLg) {
                // Full-bleed top map hero with sharp hexagonal cutouts + honest Privacy Zone masking & Shield Badge
                ZStack(alignment: .bottomTrailing) {
                    TraVerseMapViewportBackdrop(
                        context: store.makeMapViewportContext(for: .postRideCelebration, bottomInsetOverride: 0),
                        provider: store.mapViewportProvider
                    )
                    .frame(maxWidth: .infinity, minHeight: sizing.mapShortHeroHeight, maxHeight: sizing.mapShortHeroHeight)
                    .scaleEffect(didRevealCorridor ? 1.0 : 0.99)
                    .opacity(didRevealCorridor ? 1.0 : 0.80)

                    if privacyBadge.isMaskedOnHeroMap, let shieldLabel = privacyBadge.shieldLabel {
                        PostRidePrivacyShieldPill(text: shieldLabel, isMasked: true)
                            .padding(theme.metrics.spacingMd)
                    }
                }

                VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                    VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                        Text(store.postRide.rideTitle.isEmpty
                             ? (store.postRidePresentationRegionTitle.map { "Заезд · \($0)" } ?? "Заезд")
                             : store.postRide.rideTitle)
                            .tvTextStyle(theme.typography.titleScreen)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .lineLimit(2)
                        if let regionTitle = store.postRidePresentationRegionTitle {
                            Text(regionTitle)
                                .tvTextStyle(theme.typography.bodySecondary)
                                .monospacedDigit()
                                .foregroundStyle(theme.colors.inkSecondary)
                        }
                    }

                    Text("\(localizedDist) км")
                        .font(theme.typography.symbolFont(size: heroDistSize, weight: .bold))
                        .monospacedDigit()
                        .foregroundStyle(theme.colors.inkPrimary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)

                    // Clean 3-up metrics strip (no nested box soup)
                    HStack(spacing: theme.metrics.spacingMd) {
                        summaryStatItem(value: store.postRide.durationFormatted, label: "В пути")
                        summaryStatItem(
                            value: Self.resolvedAvgSpeedLabel(
                                activeAvgSpeedRaw: store.activeRide.avgSpeedKmhFormatted,
                                acceptedDistanceKmRaw: store.postRide.acceptedDistanceKm,
                                durationFormatted: store.postRide.durationFormatted
                            ),
                            label: "Средняя"
                        )
                        summaryStatItem(value: "↑ \(gainInt) м", label: "Набор")
                    }
                    .padding(theme.metrics.spacingLg)
                    .background(theme.colors.surfacePrimary, in: cardShape)
                    .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))

                    if let overdue = store.postRide.overdueMaintenanceMessage {
                        Button {
                            TvHaptics.trigger(.selection)
                            store.selectTab(.garage)
                        } label: {
                            HStack(spacing: theme.metrics.spacingSm) {
                                Image(systemName: "wrench.and.screwdriver.fill")
                                    .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                                    .foregroundStyle(theme.colors.statusWarn)
                                Text(overdue)
                                    .tvTextStyle(theme.typography.bodySecondary)
                                    .fontWeight(.medium)
                                    .foregroundStyle(theme.colors.inkPrimary)
                                    .lineLimit(2)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                TvIconView(.chevronForward, size: theme.metrics.spacingMd, color: theme.colors.inkTertiary, weight: .semibold)
                            }
                            .padding(.horizontal, theme.metrics.spacingMd)
                            .padding(.vertical, theme.metrics.spacingMd)
                            .frame(minHeight: theme.metrics.touchMin)
                            .background(theme.colors.statusWarnSoft, in: RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous))
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }

                    ConfirmedRideProgressCard(content: .init(progress: store.confirmedPostRideProgress))

                    VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                        Text("Название поездки")
                            .tvTextStyle(theme.typography.captionMetric)
                            .foregroundStyle(theme.colors.inkSecondary)

                        TextField("Например, Вечерняя петля по набережным", text: $draftTitle)
                            .tvTextStyle(theme.typography.bodyPrimary)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .padding(.horizontal, theme.metrics.spacingMd)
                            .frame(minHeight: theme.metrics.touchMin)
                            .background(theme.colors.surfaceSunken, in: RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous))
                            .onSubmit {
                                Task { _ = await store.savePostRideCelebrationMetadata(title: draftTitle, bikeId: selectedBikeId) }
                            }
                    }
                    .padding(theme.metrics.spacingLg)
                    .background(theme.colors.surfacePrimary, in: cardShape)
                    .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))

                    if store.postRide.integrity == .userOverriddenDescent {
                        TvToast(message: "Спуск подтверждён райдером · хвост возвращён в трек", tone: .info)
                    }

                    if let errorMessage = store.postRide.errorMessage {
                        TvToast(message: errorMessage, tone: .error)
                    }
                }
                .padding(.horizontal, theme.metrics.safeAreaSide)
                .padding(.bottom, theme.metrics.spacingLg)
            }
        }
        .ignoresSafeArea(edges: .top)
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
        .background(theme.colors.surfaceCanvas)
        .onAppear {
            draftTitle = store.postRide.rideTitle
            selectedBikeId = store.postRide.selectedBikeId
                ?? store.bikeGarage.selectedBikeId
                ?? store.bikeGarage.bikes.first(where: { $0.bike.isDefault })?.id
                ?? store.bikeGarage.bikes.first?.id
            TvHaptics.trigger(.success)
            withAnimation(.easeOut(duration: 0.32)) {
                didRevealCorridor = true
            }
        }
    }

    private func summaryStatItem(value: String, label: String) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
            Text(value)
                .tvTextStyle(theme.typography.metricInline)
                .fontWeight(.bold)
                .monospacedDigit()
                .foregroundStyle(theme.colors.inkPrimary)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
            Text(label)
                .tvTextStyle(theme.typography.captionMetric)
                .foregroundStyle(theme.colors.inkSecondary)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private static func resolvedAvgSpeedLabel(
        activeAvgSpeedRaw: String,
        acceptedDistanceKmRaw: String,
        durationFormatted: String
    ) -> String {
        PostRideSpeedFormatter.resolvedAvgSpeedLabel(
            activeAvgSpeedRaw: activeAvgSpeedRaw,
            acceptedDistanceKmRaw: acceptedDistanceKmRaw,
            durationFormatted: durationFormatted
        )
    }
}

private struct PostRideActionBar: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    let showPostcardButton: Bool
    let onOpenPostcard: () -> Void
    let onDismissToMap: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let buttonShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let stackActions = dynamicTypeSize.isAccessibilitySize
        let actions = stackActions
            ? AnyLayout(VStackLayout(spacing: theme.metrics.spacingSm))
            : AnyLayout(HStackLayout(spacing: theme.metrics.spacingSm))

        VStack(spacing: 0) {
            Rectangle()
                .fill(theme.colors.borderSubtle)
                .frame(height: sizing.hairline)

            actions {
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
                                .multilineTextAlignment(.center)
                        }
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .padding(.vertical, theme.metrics.spacingXs)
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
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, theme.metrics.spacingLg)
                        .padding(.vertical, theme.metrics.spacingXs)
                        .frame(maxWidth: showPostcardButton && !stackActions ? nil : .infinity, minHeight: theme.metrics.touchHudSecondary)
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
                        value: "\(store.postRide.acceptedDistanceKm) КМ"
                    )

                    let quarantineMessage: String = {
                        if let tailKm = store.postRide.quarantinedTailKm,
                           let speedKmh = store.postRide.quarantinedSpeedKmh {
                            return "Последние \(tailKm) км (ср. \(speedKmh) км/ч по ровному профилю SRTM) исключены из Fog of War. Основной заезд (\(store.postRide.acceptedDistanceKm) км) полностью сохранён."
                        }
                        return "Исключено подозрительных сегментов: \(max(1, store.postRide.quarantinedSegmentCount)). Основной заезд (\(store.postRide.acceptedDistanceKm) км) полностью сохранён."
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

@MainActor
final class PostcardShareItem: NSObject, Identifiable {
    let frame: PostcardFrame?
    private weak var store: TraVerseUiStore?
    private let rideID: String?
    private var fileURL: URL?
    private var revoked = false

    init(fileURL: URL, frame: PostcardFrame?, store: TraVerseUiStore) {
        self.fileURL = fileURL
        self.frame = frame
        self.store = store
        rideID = store.postRide.completedRideId ?? store.activeRide.completedRideId
    }

    func validatedURL() -> URL? {
        guard !revoked, fileURL != nil else { return nil }
        guard let store, store.currentRoute == .postRideShareCard,
              (store.postRide.completedRideId ?? store.activeRide.completedRideId) == rideID,
              store.postRide.isSocialShareEligible, store.postRide.exportConfirmed,
              PostRideShareCardView.matchesFrame(frame, store: store, verifyMask: true) else {
            discard()
            return nil
        }
        return fileURL
    }

    func discard() {
        revoked = true
        guard let fileURL else { return }
        do {
            try FileManager.default.removeItem(at: fileURL)
            self.fileURL = nil
        } catch let error as CocoaError where error.code == .fileNoSuchFile {
            self.fileURL = nil
        } catch {
            // Keep the path for a later dismissal or deinit retry, never for sharing.
        }
    }

    deinit {
        if let fileURL { try? FileManager.default.removeItem(at: fileURL) }
    }
}

#if canImport(UIKit)
extension PostcardShareItem: UIActivityItemSource {
    nonisolated func activityViewControllerPlaceholderItem(_ activityViewController: UIActivityViewController) -> Any {
        Data()
    }

    nonisolated func activityViewController(
        _ activityViewController: UIActivityViewController, dataTypeIdentifierForActivityType activityType: UIActivity.ActivityType?
    ) -> String {
        "public.png"
    }

    nonisolated func activityViewController(
        _ activityViewController: UIActivityViewController, itemForActivityType activityType: UIActivity.ActivityType?
    ) -> Any? {
        guard Thread.isMainThread else {
            Task { @MainActor in self.discard() }
            return nil
        }
        // UIKit may prefetch even a typed item. A consumer must not depend on the lifetime of our file.
        let png: Data? = MainActor.assumeIsolated {
            guard let url = validatedURL() else { return nil }
            guard let data = try? Data(contentsOf: url), !data.isEmpty, validatedURL() == url else {
                discard()
                return nil
            }
            return data
        }
        return png
    }
}

private struct PostcardActivityShareSheet: UIViewControllerRepresentable {
    let item: PostcardShareItem

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: [item], applicationActivities: nil)
        controller.completionWithItemsHandler = { [item] _, _, _, _ in
            Task { @MainActor in item.discard() }
        }
        return controller
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
#endif

private struct PostcardFooterView: View {
    @Environment(\.tvTheme) private var theme
    let confirmedNewHexCount: Int?
    let acceptedDistanceKm: String
    let regionCaption: String
    let durationFormatted: String
    let elevationGainMeters: Double
    let privacyFooterLabel: String
    let isPrivacyMasked: Bool

    var body: some View {
        let formattedDistance = acceptedDistanceKm.replacingOccurrences(of: ".", with: ",")
        let gainInt = Int(max(0.0, elevationGainMeters).rounded())
        let heroSize: TvDimension = theme.metrics.spacing2xl + theme.metrics.spacingMd

        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            Text("\(formattedDistance) км")
                .font(theme.typography.symbolFont(size: heroSize, weight: .bold))
                .monospacedDigit()
                .foregroundStyle(theme.colors.inkPrimary)
                .lineLimit(1)

            HStack(spacing: theme.metrics.spacingSm) {
                if let metric = PostRideShareCardView.confirmedOpeningLabel(confirmedNewHexCount) {
                    Text(metric)
                        .tvTextStyle(theme.typography.bodyMedium)
                        .fontWeight(.semibold)
                        .monospacedDigit()
                        .foregroundStyle(theme.colors.accentSecondary)
                }
                Text("\(durationFormatted) · ↑ \(gainInt) м")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .monospacedDigit()
                    .foregroundStyle(theme.colors.inkSecondary)
            }
            .lineLimit(1)

            Text(regionCaption)
                .tvTextStyle(theme.typography.bodySecondary)
                .monospacedDigit()
                .foregroundStyle(theme.colors.inkSecondary)
                .lineLimit(1)

            HStack(spacing: theme.metrics.spacingXs) {
                Text("TraVerse · traverse.bike")
                    .tvTextStyle(theme.typography.captionMetric)
                    .fontWeight(.semibold)
                    .foregroundStyle(theme.colors.inkTertiary)
                Spacer(minLength: theme.metrics.spacingSm)
                Text("© OpenStreetMap")
                    .tvTextStyle(theme.typography.captionMetric)
                    .foregroundStyle(theme.colors.inkTertiary)
                    .lineLimit(1)
            }
            .padding(.top, theme.metrics.spacingXs)
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            LinearGradient(
                colors: [
                    theme.colors.surfacePrimary.opacity(0.0),
                    theme.colors.surfacePrimary.opacity(0.92),
                    theme.colors.surfacePrimary,
                ],
                startPoint: .top,
                endPoint: .bottom
            )
        )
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
    let confirmedNewHexCount: Int?
    let acceptedDistanceKm: String
    let regionTitle: String
    let regionCaption: String
    let durationFormatted: String
    let elevationGainMeters: Double
    let isPrivacyZoneMasked: Bool
    let privacyZoneName: String
    let privacyZoneRadiusMeters: Int?
    let mapSnapshotImage: Image?
    static let canvasSize = CGSize(width: 540, height: 960)

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: sizing.floatingTabBarRadius, style: .continuous)
        let privacyFooter = PostRideShareCardView.compactPrivacyFooterText(
            isPrivacyZoneMasked: isPrivacyZoneMasked,
            privacyZoneName: privacyZoneName,
            privacyZoneRadiusMeters: privacyZoneRadiusMeters
        )

        ZStack(alignment: .bottom) {
            Group {
                if let mapSnapshotImage {
                    Color.clear.overlay {
                        mapSnapshotImage
                            .resizable()
                            .scaledToFill()
                    }
                } else {
                    TraVerseMapViewportBackdrop(context: mapContext, provider: nil)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .clipped()

            VStack {
                HStack {
                    Text(regionTitle)
                        .tvTextStyle(theme.typography.bodySecondary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .padding(.vertical, theme.metrics.spacingXs + sizing.borderStrong)
                        .background(theme.colors.surfaceGlass, in: Capsule())
                        .overlay(Capsule().strokeBorder(theme.colors.surfaceGlassBorder, lineWidth: sizing.hairline))
                    Spacer(minLength: theme.metrics.spacingSm)
                    PostRidePrivacyShieldPill(text: privacyFooter, isMasked: isPrivacyZoneMasked)
                }
                .padding(theme.metrics.spacingLg)
                Spacer(minLength: 0)
            }

            PostcardFooterView(
                confirmedNewHexCount: confirmedNewHexCount,
                acceptedDistanceKm: acceptedDistanceKm,
                regionCaption: regionCaption,
                durationFormatted: durationFormatted,
                elevationGainMeters: elevationGainMeters,
                privacyFooterLabel: privacyFooter,
                isPrivacyMasked: isPrivacyZoneMasked
            )
        }
        .frame(width: Self.canvasSize.width, height: Self.canvasSize.height)
        .background(theme.colors.surfacePrimary)
        .clipShape(cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
        .tvTheme(theme)
    }
}

public struct PostRideShareCardView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore
    @State private var shareItem: PostcardShareItem?
    @State private var readyFrame: PostcardFrame?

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

                ZStack(alignment: .bottom) {
                    TraVerseMapViewportBackdrop(
                        context: store.makeMapViewportContext(for: .sharePostcard, bottomInsetOverride: 0),
                        provider: store.mapViewportProvider
                    )
                    .frame(maxWidth: .infinity, minHeight: sizing.mapHeroHeight + theme.metrics.spacing2xl, maxHeight: sizing.mapHeroHeight + theme.metrics.spacing2xl)
                    .clipped()

                    VStack {
                        HStack {
                            Text(store.atlasMap.locationTitle)
                                .tvTextStyle(cardTheme.typography.bodySecondary)
                                .fontWeight(.semibold)
                                .foregroundStyle(cardTheme.colors.inkPrimary)
                                .padding(.horizontal, cardTheme.metrics.spacingMd)
                                .padding(.vertical, cardTheme.metrics.spacingXs + sizing.borderStrong)
                                .background(cardTheme.colors.surfaceGlass, in: Capsule())
                                .overlay(Capsule().strokeBorder(cardTheme.colors.surfaceGlassBorder, lineWidth: sizing.hairline))
                            Spacer(minLength: cardTheme.metrics.spacingSm)
                            PostRidePrivacyShieldPill(text: privacyFooter, isMasked: hasActivePrivacyZone)
                        }
                        .padding(cardTheme.metrics.spacingMd)
                        Spacer(minLength: 0)
                    }

                    PostcardFooterView(
                        confirmedNewHexCount: store.postRide.activePrivacyZoneCount == 0 ? store.confirmedPostRideProgress?.confirmedExportNewHexCount : nil,
                        acceptedDistanceKm: store.postRide.acceptedDistanceKm,
                        regionCaption: store.postcardAtlasRegionCaption,
                        durationFormatted: store.postRide.durationFormatted,
                        elevationGainMeters: store.postRide.elevationGainMeters,
                        privacyFooterLabel: privacyFooter,
                        isPrivacyMasked: hasActivePrivacyZone
                    )
                }
                .tvTheme(cardTheme)
                .clipShape(RoundedRectangle(cornerRadius: sizing.floatingTabBarRadius, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: sizing.floatingTabBarRadius, style: .continuous)
                        .strokeBorder(cardTheme.colors.borderSubtle, lineWidth: sizing.hairline)
                )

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
            #if canImport(MapLibre) && canImport(UIKit)
            if let provider = store.mapViewportProvider as? LiveMapLibreViewportProvider {
                shareActions.onReceive(provider.postcardFrames) { _ in
                    let frame = provider.currentPostcardFrame
                    if let shareItem, shareItem.frame != frame { dismissShare(shareItem) }
                    if readyFrame != frame { readyFrame = frame }
                }
            } else {
                shareActions
            }
            #else
            shareActions
            #endif
        }
        .background(theme.colors.surfaceBase)
        #if canImport(UIKit)
        .sheet(item: $shareItem) { item in
            PostcardActivityShareSheet(item: item)
                .onAppear {
                    if item.validatedURL() == nil { dismissShare(item) }
                }
                .onDisappear { dismissShare(item) }
        }
        .onChange(of: store.currentRoute) { route in
            if route != .postRideShareCard, let shareItem { dismissShare(shareItem) }
        }
        .onChange(of: store.postRide.completedRideId ?? store.activeRide.completedRideId) { _ in
            if let shareItem { dismissShare(shareItem) }
        }
        .onChange(of: canShare) { allowed in
            if !allowed, let shareItem { dismissShare(shareItem) }
        }
        #endif
    }

    private func dismissShare(_ item: PostcardShareItem) {
        item.discard()
        guard shareItem === item else { return }
        shareItem = nil
        store.postRide.exportConfirmed = false
    }

    private var canShare: Bool {
        store.postRide.isSocialShareEligible && !store.postRide.isPreparingExport
            && (store.appGraph == nil || store.postRide.isExportPreviewReady)
            && Self.matchesFrame(readyFrame, store: store)
    }

    private var shareActions: some View {
        PostcardShareActionBar(
            isEnabled: store.postRide.isSocialShareEligible,
            isLoading: store.postRide.isSocialShareEligible && !canShare,
            onShare: handleShareTap,
            onDismissToMap: { store.dismissPostcardToAtlas() }
        )
    }

    @MainActor
    fileprivate static func matchesFrame(
        _ frame: PostcardFrame?, store: TraVerseUiStore, verifyMask: Bool = false
    ) -> Bool {
        #if canImport(MapLibre) && canImport(UIKit)
        if let provider = store.mapViewportProvider as? LiveMapLibreViewportProvider {
            let context = store.makeMapViewportContext(for: .sharePostcard, bottomInsetOverride: 0)
            guard let frame, frame == provider.currentPostcardFrame,
                  frame.masked == context.privacyZoneMasked,
                  frame.fogVisible == context.isFogOverlayVisible,
                  provider.maskedPrivacyZones.count == store.postRide.activePrivacyZoneCount else { return false }
            return !verifyMask || provider.validatePostcard(frame)
        }
        #endif
        return store.appGraph == nil && store.mapViewportProvider == nil
            && !store.atlasMap.privacyZoneMasked && store.postRide.activePrivacyZoneCount == 0
    }

    private func handleShareTap() {
        guard shareItem == nil, canShare, Self.matchesFrame(readyFrame, store: store, verifyMask: true) else { return }
        let frame = readyFrame
        store.confirmPostcardShare()
        guard store.postRide.exportConfirmed else { return }
        let selectedTheme: TvTheme = {
            switch store.postRide.postcardThemePreset {
            case .alabaster: return TvTheme.alabasterLight
            case .alpine: return TvTheme.alpineLight
            case .obsidian: return TvTheme.obsidianDark
            }
        }()
        guard let pngURL = Self.renderPostcardPng(store: store, theme: selectedTheme, expectedFrame: frame) else {
            store.postRide.exportConfirmed = false
            if canShare {
                store.postRide.errorMessage = "Не удалось сформировать PNG-открытку для экспорта."
            }
            return
        }
        guard store.postRide.isSocialShareEligible, readyFrame == frame, Self.matchesFrame(frame, store: store) else {
            try? FileManager.default.removeItem(at: pngURL)
            store.postRide.exportConfirmed = false
            return
        }
        shareItem = PostcardShareItem(fileURL: pngURL, frame: frame, store: store)
    }

    @MainActor
    internal static func renderPostcardPng(
        store: TraVerseUiStore,
        theme: TvTheme? = nil,
        mapSnapshotImage: Image? = nil,
        expectedFrame: PostcardFrame? = nil
    ) -> URL? {
        // INVARIANT: Apple 5.1.3 — block social postcard export when ride is not eligible.
        guard store.postRide.isSocialShareEligible else { return nil }
        store.refreshPostcardAtlasCoverage()
        let resolvedTheme = theme ?? store.resolvedTheme
        let mapContext = store.makeMapViewportContext(for: .sharePostcard, bottomInsetOverride: 0)
        let hasActivePrivacyZone = store.atlasMap.privacyZoneMasked && store.postRide.activePrivacyZoneCount > 0
        let activeRadius = hasActivePrivacyZone ? (store.postRide.privacyZoneRadiusMeters ?? store.privacyZone.radiusMeters) : nil
        let confirmedProgress = store.confirmedPostRideProgress
        let confirmedNewHexCount = store.postRide.activePrivacyZoneCount == 0 ? confirmedProgress?.confirmedExportNewHexCount : nil
        #if canImport(MapLibre) && canImport(UIKit)
        let provider = store.mapViewportProvider as? LiveMapLibreViewportProvider
        let frame = expectedFrame ?? provider?.currentPostcardFrame
        guard matchesFrame(frame, store: store) else { return nil }
        let snapshot: Image?
        if let provider {
            guard let image = provider.capturePostcardSnapshotImage() else { return nil }
            snapshot = Image(uiImage: image)
        } else {
            snapshot = mapSnapshotImage
        }
        #else
        let frame = expectedFrame
        guard matchesFrame(frame, store: store) else { return nil }
        let snapshot = mapSnapshotImage
        #endif
        let content = PostcardExportCanvasView(
            theme: resolvedTheme,
            mapContext: mapContext,
            confirmedNewHexCount: confirmedNewHexCount,
            acceptedDistanceKm: store.postRide.acceptedDistanceKm,
            regionTitle: store.atlasMap.locationTitle,
            regionCaption: store.postcardAtlasRegionCaption,
            durationFormatted: store.postRide.durationFormatted,
            elevationGainMeters: store.postRide.elevationGainMeters,
            isPrivacyZoneMasked: hasActivePrivacyZone,
            privacyZoneName: store.postRide.privacyZoneName,
            privacyZoneRadiusMeters: activeRadius,
            mapSnapshotImage: snapshot
        )

        let renderer = ImageRenderer(content: content)
        renderer.proposedSize = ProposedViewSize(
            width: PostcardExportCanvasView.canvasSize.width,
            height: PostcardExportCanvasView.canvasSize.height
        )
        renderer.scale = 2.0
        let fileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("traverse-postcard-\(UUID().uuidString).png")

        #if canImport(UIKit)
        guard let uiImage = renderer.uiImage, let data = uiImage.pngData() else { return nil }
        guard confirmedNewHexCount == nil || store.confirmedPostRideProgress == confirmedProgress,
              store.postRide.isSocialShareEligible, matchesFrame(frame, store: store, verifyMask: true) else { return nil }
        do {
            try data.write(to: fileURL, options: .atomic)
            guard store.postRide.isSocialShareEligible, matchesFrame(frame, store: store, verifyMask: true) else {
                try? FileManager.default.removeItem(at: fileURL)
                return nil
            }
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
        guard CGImageDestinationFinalize(destination),
              confirmedNewHexCount == nil || store.confirmedPostRideProgress == confirmedProgress else {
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

    internal static func confirmedOpeningLabel(_ count: Int?) -> String? {
        guard let count else { return nil }
        return "\(count == 0 ? "" : "+")\(count) \(russianHexWordLowercase(for: count))"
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
