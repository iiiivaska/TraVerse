#if canImport(ActivityKit) && canImport(WidgetKit) && os(iOS)
import ActivityKit
import SwiftUI
import TraVerseDesignSystem
import TraVerseLiveActivityContract
import WidgetKit

@main
struct TraVerseLiveActivityWidgetBundle: WidgetBundle {
    var body: some Widget {
        TraVerseRideLiveActivityWidget()
    }
}

struct TraVerseRideLiveActivityWidget: Widget {
    // INVARIANT: TvTheme.viceDark uses dark hudManeuverBg (#192233) & surfaceHudCard (#141A26),
    // guaranteeing >=14:1 headline contrast and >=7:1 icon contrast on Lock Screen & Dynamic Island.
    private let theme = TvTheme.viceDark

    var body: some WidgetConfiguration {
        ActivityConfiguration(for: RideLiveActivityAttributes.self) { context in
            RideLiveActivityLockScreenView(
                state: context.isStale ? context.state.withoutGuidance() : context.state,
                theme: theme
            )
            .tvTheme(theme)
            .widgetURL(RideLiveActivityState.deepLinkURL)
            .activityBackgroundTint(theme.colors.surfaceHudBase)
            .activitySystemActionForegroundColor(theme.colors.inkPrimary)
        } dynamicIsland: { context in
            let state = context.isStale ? context.state.withoutGuidance() : context.state
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    RideLiveActivityLeadingBadge(state: state, theme: theme)
                        .tvTheme(theme)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    RideLiveActivityChronometerView(state: state, theme: theme)
                        .tvTheme(theme)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    RideLiveActivityMetricTriad(state: state, theme: theme)
                        .padding(.top, theme.metrics.spacingXs)
                        .tvTheme(theme)
                }
            } compactLeading: {
                HStack(spacing: theme.metrics.spacingXs) {
                    TvIconView(
                        RideLiveActivityPresentation.leadingIcon(for: state),
                        size: theme.metrics.spacingMd,
                        color: RideLiveActivityPresentation.statusAccentColor(for: state, theme: theme),
                        weight: .semibold,
                        filled: state.maneuverSymbol == .freeRide
                    )
                    if state.maneuverSymbol == .freeRide && state.phase == .recording {
                        Text("\(state.distanceKmText) км")
                            .font(theme.typography.captionMetric.font)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .lineLimit(1)
                    }
                }
                .accessibilityLabel(state.maneuverInstructionText)
                .tvTheme(theme)
            } compactTrailing: {
                Group {
                    if state.phase != .recording {
                        Text(state.maneuverInstructionText)
                            .font(theme.typography.captionMetric.font)
                            .foregroundStyle(theme.colors.accentAmber)
                            .lineLimit(1)
                    } else if state.maneuverSymbol != .freeRide {
                        Text(state.maneuverDistanceText.isEmpty ? state.maneuverInstructionText : state.maneuverDistanceText)
                            .font(theme.typography.captionMetric.font)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .lineLimit(1)
                    } else {
                        HStack(spacing: theme.metrics.spacingXs) {
                            TvIconView(
                                .hexagon,
                                size: theme.metrics.spacingMd,
                                color: theme.colors.hudMetricAccent,
                                weight: .semibold,
                                filled: true
                            )
                            Text("+\(state.newHexCount)")
                                .font(theme.typography.captionMetric.font)
                                .foregroundStyle(theme.colors.hudMetricAccent)
                                .lineLimit(1)
                        }
                    }
                }
                .tvTheme(theme)
            } minimal: {
                Group {
                    if state.phase != .recording {
                        TvIconView(
                            RideLiveActivityPresentation.leadingIcon(for: state),
                            size: theme.metrics.spacingMd,
                            color: RideLiveActivityPresentation.statusAccentColor(for: state, theme: theme),
                            weight: .bold
                        )
                    } else if state.maneuverSymbol != .freeRide {
                        TvIconView(
                            RideLiveActivityPresentation.leadingIcon(for: state),
                            size: theme.metrics.spacingMd,
                            color: theme.colors.accentAmber,
                            weight: .bold
                        )
                    } else if state.newHexCount > 0 {
                        Text("+\(state.newHexCount)")
                            .font(theme.typography.captionMetric.font)
                            .foregroundStyle(theme.colors.hudMetricAccent)
                            .minimumScaleFactor(0.7)
                            .lineLimit(1)
                    } else {
                        TvIconView(
                            .hexagon,
                            size: theme.metrics.spacingMd,
                            color: theme.colors.hudMetricAccent,
                            weight: .bold,
                            filled: true
                        )
                    }
                }
                .tvTheme(theme)
            }
            .widgetURL(RideLiveActivityState.deepLinkURL)
            .keylineTint(RideLiveActivityPresentation.statusAccentColor(for: state, theme: theme))
        }
    }
}

private enum RideLiveActivityPresentation {
    static func leadingIcon(for state: RideLiveActivityState) -> TvIcon {
        if state.phase == .paused { return .pause }
        if state.phase == .finalizing { return .finishFlag }
        switch state.maneuverSymbol {
        case .freeRide:
            return .bicycle
        case .straight:
            return .straight
        case .slightLeft, .turnLeft, .sharpLeft:
            return .turnLeft
        case .slightRight, .turnRight, .sharpRight:
            return .turnRight
        case .uTurn:
            return .undo
        case .roundabout:
            return .refresh
        case .arrive:
            return .finishFlag
        }
    }

    static func statusAccentColor(for state: RideLiveActivityState, theme: TvTheme) -> Color {
        switch state.phase {
        case .paused:
            return theme.colors.accentAmber
        case .finalizing:
            return theme.colors.inkSecondary
        case .recording:
            return state.maneuverSymbol == .freeRide
                ? theme.colors.accentRecordGreen
                : theme.colors.accentAmber
        }
    }

    static func headerHeadline(for state: RideLiveActivityState) -> String {
        if state.phase == .paused || state.phase == .finalizing {
            return state.maneuverInstructionText
        }
        if !state.maneuverDistanceText.isEmpty {
            return "\(state.maneuverDistanceText) · \(state.maneuverInstructionText)"
        }
        return state.maneuverInstructionText
    }
}

private struct RideLiveActivityLockScreenView: View {
    let state: RideLiveActivityState
    let theme: TvTheme

    var body: some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                RideLiveActivityLeadingBadge(state: state, theme: theme)
                Spacer(minLength: theme.metrics.spacingSm)
                RideLiveActivityChronometerView(state: state, theme: theme)
            }

            RideLiveActivityMetricTriad(state: state, theme: theme)
        }
        .padding(theme.metrics.spacingMd)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct RideLiveActivityLeadingBadge: View {
    let state: RideLiveActivityState
    let theme: TvTheme

    var body: some View {
        let accent = RideLiveActivityPresentation.statusAccentColor(for: state, theme: theme)
        HStack(spacing: theme.metrics.spacingXs) {
            TvIconView(
                RideLiveActivityPresentation.leadingIcon(for: state),
                size: theme.metrics.spacingLg,
                color: accent,
                weight: .semibold
            )
            VStack(alignment: .leading, spacing: 0) {
                Text(RideLiveActivityPresentation.headerHeadline(for: state))
                    .font(theme.typography.buttonLabel.font)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                if state.phase == .recording && state.maneuverSymbol != .freeRide {
                    Text("Запись заезда")
                        .font(theme.typography.bodyCaption.font)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .lineLimit(1)
                }
            }
        }
        .padding(.horizontal, theme.metrics.spacingSm)
        .padding(.vertical, theme.metrics.spacingXs)
        .background(
            RoundedRectangle(cornerRadius: theme.metrics.radiusPill)
                .fill(theme.colors.surfaceHudCard)
        )
    }
}

private struct RideLiveActivityChronometerView: View {
    let state: RideLiveActivityState
    let theme: TvTheme

    var body: some View {
        VStack(alignment: .trailing, spacing: 0) {
            if state.phase == .recording {
                // INVARIANT: Native OS chronometer ticks without 1Hz app wakeups.
                Text(timerInterval: state.chronometerBaseDate...Date.distantFuture, countsDown: false)
                    .font(theme.typography.metricInline.font)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .multilineTextAlignment(.trailing)
                    .monospacedDigit()
                    .lineLimit(1)
            } else {
                Text(state.elapsedStaticText)
                    .font(theme.typography.metricInline.font)
                    .foregroundStyle(theme.colors.accentAmber)
                    .multilineTextAlignment(.trailing)
                    .monospacedDigit()
                    .lineLimit(1)
            }
        }
    }
}

private struct RideLiveActivityMetricTriad: View {
    let state: RideLiveActivityState
    let theme: TvTheme

    var body: some View {
        HStack(spacing: theme.metrics.spacingSm) {
            metricCell(
                title: "Скорость",
                value: state.speedKmhText,
                unit: "км/ч",
                valueColor: theme.colors.inkPrimary,
                leadingIcon: nil
            )
            metricCell(
                title: "Дистанция",
                value: state.distanceKmText,
                unit: "км",
                valueColor: theme.colors.inkPrimary,
                leadingIcon: nil
            )
            metricCell(
                title: "Новые гексы",
                value: "+\(state.newHexCount)",
                unit: "",
                valueColor: theme.colors.hudMetricAccent,
                leadingIcon: .hexagon
            )
        }
    }

    private func metricCell(
        title: String,
        value: String,
        unit: String,
        valueColor: Color,
        leadingIcon: TvIcon?
    ) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
            Text(title)
                .font(theme.typography.bodyCaption.font)
                .foregroundStyle(theme.colors.inkSecondary)
                .lineLimit(1)

            HStack(alignment: .firstTextBaseline, spacing: theme.metrics.spacingXs) {
                if let leadingIcon {
                    TvIconView(
                        leadingIcon,
                        size: theme.metrics.spacingMd,
                        color: valueColor,
                        weight: .semibold,
                        filled: true
                    )
                }
                Text(value)
                    .font(theme.typography.metricInline.font)
                    .foregroundStyle(valueColor)
                    .monospacedDigit()
                    .lineLimit(1)
                if !unit.isEmpty {
                    Text(unit)
                        .font(theme.typography.bodyCaption.font)
                        .foregroundStyle(theme.colors.inkTertiary)
                        .lineLimit(1)
                }
            }
        }
        .padding(.horizontal, theme.metrics.spacingSm)
        .padding(.vertical, theme.metrics.spacingXs)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: theme.metrics.radiusSm)
                .fill(theme.colors.surfaceHudCard)
        )
    }
}
#endif
