import SwiftUI
import UniformTypeIdentifiers
import TraVerseAppCore
import TraVerseDesignSystem
#if canImport(UIKit)
import UIKit
#endif

#if canImport(UIKit)
private struct ActivityShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
#endif

// MARK: - Modular Anti-Slop Map Subviews (Compact Stack Frames for iOS 1 MB Debug Stack Safety)

private struct AtlasTopStatusCapsule: View {
    @Environment(\.tvTheme) private var theme
    let title: String
    let isDegraded: Bool
    let degradedHint: String?
    let surfacePreference: TvSurfaceGlassPreference
    let overrideReduceTransparency: Bool?
    let onTap: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        Button(action: onTap) {
            HStack(spacing: theme.metrics.spacingSm) {
                Text(title)
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)

                if isDegraded {
                    Circle()
                        .fill(theme.colors.accentSecondary)
                        .frame(width: theme.metrics.spacingSm, height: theme.metrics.spacingSm)
                        .accessibilityHidden(true)
                }
            }
            .padding(.horizontal, theme.metrics.spacingLg)
            .padding(.vertical, theme.metrics.spacingSm)
            .frame(minHeight: theme.metrics.touchMin)
            .tvSurfaceGlass(
                role: .floatingControl,
                cornerRadius: theme.metrics.radiusPill,
                preference: surfacePreference,
                overrideReduceTransparency: overrideReduceTransparency
            )
            .overlay(
                Capsule()
                    .strokeBorder(theme.colors.surfaceGlassStroke, lineWidth: sizing.hairline)
            )
        }
        .buttonStyle(.plain)
        .accessibilityLabel(degradedHint.map { "\(title). \($0)" } ?? title)
    }
}

private struct AtlasThumbZoneControls: View {
    @Environment(\.tvTheme) private var theme
    let trackingMode: MapCameraTrackingMode
    let showCompass: Bool
    let surfacePreference: TvSurfaceGlassPreference
    let overrideReduceTransparency: Bool?
    let onOpenLayers: () -> Void
    let onTapCompass: () -> Void
    let onTapTracking: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let isFollowing = trackingMode != .freePan
        let trackingIcon: TvIcon = trackingMode == .followHeadingUp ? .compass : .recenter

        VStack(spacing: theme.metrics.spacingSm + sizing.borderStrong) {
            if showCompass {
                circleGlassButton(
                    icon: .compass,
                    color: theme.colors.accentPrimary,
                    filled: false,
                    accessibilityLabel: "Сбросить компас на север",
                    action: onTapCompass
                )
            }

            circleGlassButton(
                icon: .layers,
                color: theme.colors.inkPrimary,
                filled: false,
                accessibilityLabel: "Слои карты и оформление",
                action: onOpenLayers
            )

            circleGlassButton(
                icon: trackingIcon,
                color: isFollowing ? theme.colors.accentPrimary : theme.colors.inkPrimary,
                filled: isFollowing,
                accessibilityLabel: trackingMode == .followHeadingUp ? "Режим по курсу" : "Моя геопозиция",
                action: onTapTracking
            )
        }
    }

    private func circleGlassButton(
        icon: TvIcon,
        color: Color,
        filled: Bool,
        accessibilityLabel: String,
        action: @escaping () -> Void
    ) -> some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        return Button(action: action) {
            TvIconView(icon, size: theme.metrics.spacingLg + sizing.borderStrong, color: color, weight: .medium, filled: filled)
                .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                .tvSurfaceGlass(
                    role: .floatingControl,
                    cornerRadius: theme.metrics.radiusPill,
                    preference: surfacePreference,
                    overrideReduceTransparency: overrideReduceTransparency
                )
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibilityLabel)
    }
}

private struct AtlasPeekSheetContent: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    let onOpenRouteBuilder: () -> Void
    let onExpandToHalf: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let buttonShape = RoundedRectangle(cornerRadius: sizing.cardMediumRadius, style: .continuous)
        let previewHexes = max(0, store.atlasMap.manualRouteNewHexCount > 0 ? store.atlasMap.manualRouteNewHexCount : 18)

        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            HStack(spacing: theme.metrics.spacingSm) {
                Button(action: onOpenRouteBuilder) {
                    HStack(spacing: theme.metrics.spacingSm) {
                        TvIconView(.route, size: theme.metrics.spacingLg + sizing.borderStrong, color: theme.colors.inkPrimary, weight: .semibold)
                        Text("Маршрут")
                            .tvTextStyle(theme.typography.buttonLabel)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                    .background(theme.colors.surfaceElevated, in: buttonShape)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Построить маршрут")

                Button {
                    TvHaptics.trigger(.heavyImpact)
                    store.startQuestRide(questTitle: store.atlasMap.questTitleLight)
                } label: {
                    HStack(spacing: theme.metrics.spacingSm) {
                        TvIconView(.play, size: theme.metrics.spacingLg, color: theme.colors.inkOnAccent, weight: .semibold)
                        Text("Поехать")
                            .tvTextStyle(theme.typography.buttonLabel)
                            .foregroundStyle(theme.colors.inkOnAccent)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                    .background(theme.colors.accentPrimary, in: buttonShape)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Начать поездку")
            }

            Button(action: onExpandToHalf) {
                HStack(spacing: theme.metrics.spacingSm) {
                    Text("Свежий круг в туман · \(store.atlasMap.smartLoopPreset.labelRu) · +\(previewHexes) новых гексов")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                        .frame(maxWidth: .infinity, alignment: .leading)

                    TvIconView(.chevronForward, size: theme.metrics.spacingMd + sizing.borderStrong, color: theme.colors.inkTertiary, weight: .semibold)
                }
                .frame(minHeight: theme.metrics.spacingXl)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Открыть подбор петли в туман")
        }
    }
}

private struct AtlasExpandedLoopSheetContent: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    let isFull: Bool

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let ctaShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let title = store.atlasMap.smartLoopSectorTitle ?? store.atlasMap.questTitleLight

        ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                    Text(title)
                        .tvTextStyle(theme.typography.titleScreen)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                        .frame(maxWidth: .infinity, alignment: .leading)

                    Button {
                        TvHaptics.trigger(.selection)
                        store.cycleSmartLoopSector()
                    } label: {
                        HStack(spacing: theme.metrics.spacingXs) {
                            TvIconView(.refresh, size: theme.metrics.spacingMd + sizing.borderStrong, color: theme.colors.inkPrimary, weight: .medium)
                            Text("Другой сектор")
                                .tvTextStyle(theme.typography.bodySecondary)
                                .foregroundStyle(theme.colors.inkPrimary)
                                .lineLimit(1)
                        }
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .frame(minHeight: theme.metrics.touchMin)
                        .background(theme.colors.surfaceElevated, in: pillShape)
                    }
                    .buttonStyle(.plain)
                    .disabled(store.atlasMap.isRoutingInProgress)
                    .accessibilityLabel("Подобрать петлю в другом секторе")
                }

                HStack(spacing: theme.metrics.spacingSm) {
                    ForEach(LoopDistancePreset.allCases) { preset in
                        let isSelected = store.atlasMap.smartLoopPreset == preset
                        Button {
                            TvHaptics.trigger(.selection)
                            store.selectSmartLoopPreset(preset)
                        } label: {
                            Text(preset.labelRu)
                                .tvTextStyle(theme.typography.metricInline)
                                .foregroundStyle(isSelected ? theme.colors.inkOnAccent : theme.colors.inkPrimary)
                                .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                                .background(
                                    isSelected ? theme.colors.accentPrimary : theme.colors.surfaceElevated,
                                    in: pillShape
                                )
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                    }
                }

                if !store.atlasMap.reliefElevationSamplesMeters.isEmpty {
                    VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                        if let km = store.atlasMap.elevationScrubDistanceKm,
                           let elev = store.atlasMap.elevationScrubMeters {
                            let gradeText: String = {
                                guard let g = store.atlasMap.elevationScrubGradePercent else { return "" }
                                return String(format: " · %+.1f%%", g).replacingOccurrences(of: ".", with: ",")
                            }()
                            Text("\(String(format: "%.1f", km).replacingOccurrences(of: ".", with: ",")) км · \(Int(elev.rounded())) м\(gradeText)")
                                .tvTextStyle(theme.typography.metricInline)
                                .foregroundStyle(theme.colors.accentPrimary)
                        }
                        TraVerseElevationProfileChart(
                            peakLabel: store.atlasMap.reliefPeakLabel,
                            elevationSamples: store.atlasMap.reliefElevationSamplesMeters,
                            scrubFraction: store.atlasMap.elevationScrubFraction,
                            onScrubFraction: { store.scrubElevationProfile(fraction: $0) }
                        )
                    }
                }

                if isFull {
                    AtlasRoutingPreferencesPanel(store: store)
                }

                if let error = store.atlasMap.errorMessage ?? store.atlasMap.manualRouteToastMessage {
                    TvToast(message: error, tone: .info)
                }

                Button {
                    TvHaptics.trigger(.heavyImpact)
                    store.startQuestRide(questTitle: title)
                } label: {
                    HStack(spacing: theme.metrics.spacingSm) {
                        if store.atlasMap.isRoutingInProgress {
                            ProgressView()
                                .tint(theme.colors.inkOnAccent)
                        } else {
                            TvIconView(.play, size: theme.metrics.spacingLg, color: theme.colors.inkOnAccent, weight: .semibold)
                        }
                        Text(store.atlasMap.isRoutingInProgress ? "Подбираем петлю…" : "Поехать по маршруту")
                            .tvTextStyle(theme.typography.buttonLabel)
                            .foregroundStyle(theme.colors.inkOnAccent)
                    }
                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudSecondary)
                    .background(theme.colors.accentPrimary, in: ctaShape)
                }
                .buttonStyle(.plain)
                .disabled(store.atlasMap.isRoutingInProgress)
            }
        }
    }
}

private struct AtlasRoutingPreferencesPanel: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let prefs = store.atlasMap.routingPreferences

        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            segmentRow(
                label: "Дороги",
                items: TraVerseRoadPreference.allCases,
                selected: prefs.roadPreference,
                titleFor: \.labelRu,
                shape: shape,
                onSelect: { store.setRoadPreference($0) }
            )

            segmentRow(
                label: "Приоритет",
                items: TraVerseRouteOptimization.allCases,
                selected: prefs.optimization,
                titleFor: \.labelRu,
                shape: shape,
                onSelect: { store.setRouteOptimization($0) }
            )
        }
    }

    private func segmentRow<Item: Identifiable & Equatable>(
        label: String,
        items: [Item],
        selected: Item,
        titleFor: @escaping (Item) -> String,
        shape: RoundedRectangle,
        onSelect: @escaping (Item) -> Void
    ) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
            Text(label)
                .tvTextStyle(theme.typography.captionMetric)
                .foregroundStyle(theme.colors.inkSecondary)

            HStack(spacing: theme.metrics.spacingXs) {
                ForEach(items) { item in
                    let isSelected = item == selected
                    Button {
                        TvHaptics.trigger(.selection)
                        onSelect(item)
                    } label: {
                        Text(titleFor(item))
                            .tvTextStyle(theme.typography.bodySecondary)
                            .fontWeight(isSelected ? .semibold : .regular)
                            .foregroundStyle(isSelected ? theme.colors.inkPrimary : theme.colors.inkSecondary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                            .background(
                                isSelected ? theme.colors.surfaceCard : Color.clear,
                                in: shape
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                }
            }
            .padding(theme.metrics.spacingXs)
            .background(theme.colors.surfaceElevated, in: shape)
        }
    }
}

private struct AtlasRouteBuilderTopBar: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    let onClose: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)

        HStack(spacing: theme.metrics.spacingSm) {
            Button(action: onClose) {
                TvIconView(.close, size: theme.metrics.spacingLg, color: theme.colors.inkPrimary, weight: .semibold)
                    .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Закрыть конструктор маршрута")

            Text(telemetryHeadline)
                .tvTextStyle(theme.typography.bodySecondary)
                .foregroundStyle(theme.colors.inkPrimary)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .frame(maxWidth: .infinity, alignment: .center)

            Button {
                TvHaptics.trigger(.lightImpact)
                store.undoExactWaypoint()
            } label: {
                TvIconView(
                    .undo,
                    size: theme.metrics.spacingLg,
                    color: store.atlasMap.canUndoExactWaypoint ? theme.colors.inkPrimary : theme.colors.inkTertiary,
                    weight: .medium
                )
                .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
            }
            .buttonStyle(.plain)
            .disabled(!store.atlasMap.canUndoExactWaypoint)
            .accessibilityLabel("Отменить последнюю точку")
        }
        .padding(.horizontal, theme.metrics.spacingXs)
        .frame(minHeight: theme.metrics.touchMin)
        .tvSurfaceGlass(
            role: .floatingControl,
            cornerRadius: theme.metrics.radiusPill,
            preference: store.surfaceGlassPreference,
            overrideReduceTransparency: store.overrideReduceTransparency
        )
        .overlay(
            Capsule()
                .strokeBorder(theme.colors.surfaceGlassStroke, lineWidth: sizing.hairline)
        )
        .padding(.horizontal, theme.metrics.safeAreaSide)
    }

    private var telemetryHeadline: String {
        if store.atlasMap.isRoutingInProgress {
            return "Прокладываем веломаршрут…"
        }
        if store.atlasMap.manualRouteHasComputedRoute {
            let km = String(format: "%.1f", store.atlasMap.manualRouteDistanceKm).replacingOccurrences(of: ".", with: ",")
            let gainPart = store.atlasMap.manualRouteHasDemData
                ? " · +\(Int(store.atlasMap.manualRouteElevationGainMeters.rounded())) м"
                : ""
            let hexPart = " · +\(store.atlasMap.manualRouteNewHexCount) гексов"
            return "\(km) км\(gainPart)\(hexPart)"
        }
        if store.atlasMap.exactWaypoints.isEmpty {
            return "Нажмите на карту, чтобы добавить точки"
        }
        return "Точек: \(store.atlasMap.exactWaypoints.count) · поставьте ещё точку"
    }
}

private struct AtlasRouteBuilderBottomSheet: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    let onExportGpx: () -> Void

    var body: some View {
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let ctaShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let hasPoints = !store.atlasMap.exactWaypoints.isEmpty
        let hasRoute = store.atlasMap.manualRouteHasComputedRoute
        let isRouting = store.atlasMap.isRoutingInProgress

        TvTactileDock(
            showGrabHandle: false,
            surfacePreference: store.surfaceGlassPreference,
            overrideReduceTransparency: store.overrideReduceTransparency
        ) {
            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                HStack {
                    Spacer(minLength: 0)
                    Capsule()
                        .fill(theme.colors.inkPrimary.opacity(0.20))
                        .frame(
                            width: theme.metrics.spacing2xl + theme.metrics.spacingMd,
                            height: theme.metrics.spacingXs
                        )
                    Spacer(minLength: 0)
                }
                .accessibilityHidden(true)

                if let toast = store.atlasMap.manualRouteToastMessage ?? store.atlasMap.errorMessage {
                    TvToast(message: toast, tone: store.atlasMap.manualRouteToastIsError ? .error : .info)
                }

                HStack(spacing: theme.metrics.spacingSm) {
                    Text("Умная петля")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)

                    Spacer(minLength: theme.metrics.spacingXs)

                    ForEach(LoopDistancePreset.allCases) { preset in
                        let isSelected = store.atlasMap.smartLoopPreset == preset && store.atlasMap.smartLoopSectorTitle != nil
                        Button {
                            TvHaptics.trigger(.selection)
                            store.selectSmartLoopPreset(preset)
                        } label: {
                            Text(preset.labelRu)
                                .tvTextStyle(theme.typography.bodySecondary)
                                .fontWeight(isSelected ? .semibold : .regular)
                                .foregroundStyle(isSelected ? theme.colors.inkOnAccent : theme.colors.inkPrimary)
                                .padding(.horizontal, theme.metrics.spacingSm)
                                .frame(minHeight: theme.metrics.touchMin)
                                .background(isSelected ? theme.colors.accentPrimary : theme.colors.surfaceElevated, in: pillShape)
                        }
                        .buttonStyle(.plain)
                    }

                    Button {
                        TvHaptics.trigger(.selection)
                        store.toggleExactRouteLoop()
                    } label: {
                        TvIconView(
                            .loop,
                            size: theme.metrics.spacingLg,
                            color: store.atlasMap.manualRouteReturnToOrigin ? theme.colors.inkOnAccent : theme.colors.inkPrimary,
                            weight: .medium
                        )
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                        .background(
                            store.atlasMap.manualRouteReturnToOrigin ? theme.colors.accentPrimary : theme.colors.surfaceElevated,
                            in: pillShape
                        )
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Замкнуть петлю")
                }

                AtlasRoutingPreferencesPanel(store: store)

                HStack(spacing: theme.metrics.spacingSm) {
                    Button {
                        TvHaptics.trigger(.lightImpact)
                        store.clearExactRoute(restoreAutoQuest: false)
                    } label: {
                        TvIconView(
                            .trash,
                            size: theme.metrics.spacingLg,
                            color: hasPoints ? theme.colors.inkPrimary : theme.colors.inkTertiary,
                            weight: .medium
                        )
                        .frame(width: theme.metrics.touchHudSecondary, height: theme.metrics.touchHudSecondary)
                        .background(theme.colors.surfaceElevated, in: ctaShape)
                    }
                    .buttonStyle(.plain)
                    .disabled(!hasPoints)
                    .accessibilityLabel("Очистить все точки")

                    Button(action: onExportGpx) {
                        TvIconView(
                            .share,
                            size: theme.metrics.spacingLg,
                            color: (hasRoute && !isRouting) ? theme.colors.inkPrimary : theme.colors.inkTertiary,
                            weight: .medium
                        )
                        .frame(width: theme.metrics.touchHudSecondary, height: theme.metrics.touchHudSecondary)
                        .background(theme.colors.surfaceElevated, in: ctaShape)
                    }
                    .buttonStyle(.plain)
                    .disabled(!hasRoute || isRouting)
                    .accessibilityLabel("Поделиться GPX")

                    Button {
                        TvHaptics.trigger(.heavyImpact)
                        store.startManualRouteRide()
                    } label: {
                        HStack(spacing: theme.metrics.spacingSm) {
                            if isRouting {
                                ProgressView()
                                    .tint(theme.colors.inkOnAccent)
                            } else {
                                TvIconView(.play, size: theme.metrics.spacingLg, color: theme.colors.inkOnAccent, weight: .semibold)
                            }
                            Text("Поехать")
                                .tvTextStyle(theme.typography.buttonLabel)
                                .foregroundStyle((hasRoute && !isRouting) ? theme.colors.inkOnAccent : theme.colors.inkMuted)
                        }
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudSecondary)
                        .background(
                            (hasRoute && !isRouting) ? theme.colors.accentPrimary : theme.colors.surfaceElevated,
                            in: ctaShape
                        )
                    }
                    .buttonStyle(.plain)
                    .disabled(!hasRoute || isRouting)
                    .accessibilityLabel("Поехать по построенному маршруту")
                }

                if hasPoints {
                    Text("Удерживайте точку для переноса · Тап удаляет")
                        .tvTextStyle(theme.typography.captionMetric)
                        .foregroundStyle(theme.colors.inkTertiary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                }
            }
            .padding(.bottom, theme.metrics.spacingLg)
        }
    }
}

private struct AtlasLayersSheetView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject var store: TraVerseUiStore
    let onDismiss: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        VStack(alignment: .leading, spacing: theme.metrics.spacingLg) {
            HStack {
                Text("Слои карты")
                    .tvTextStyle(theme.typography.titleScreen)
                    .foregroundStyle(theme.colors.inkPrimary)
                Spacer()
                Button(action: onDismiss) {
                    TvIconView(.close, size: theme.metrics.spacingLg, color: theme.colors.inkSecondary, weight: .semibold)
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                        .background(theme.colors.surfaceElevated, in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Закрыть слои карты")
            }

            VStack(spacing: 0) {
                layerToggleRow(
                    title: "Туман войны",
                    isOn: Binding(
                        get: { store.atlasMap.isFogOverlayVisible },
                        set: { store.setFogOverlayVisible($0) }
                    )
                )
                Divider().background(theme.colors.borderSeparator)
                layerToggleRow(
                    title: "Велодорожки",
                    isOn: Binding(
                        get: { store.atlasMap.isCyclewaysLayerVisible },
                        set: { store.setCyclewaysLayerVisible($0) }
                    )
                )
                Divider().background(theme.colors.borderSeparator)
                layerToggleRow(
                    title: "Рельеф и высоты",
                    isOn: Binding(
                        get: { store.atlasMap.isContoursLayerVisible },
                        set: { store.setContoursLayerVisible($0) }
                    )
                )
                Divider().background(theme.colors.borderSeparator)
                layerToggleRow(
                    title: "Объёмные здания",
                    isOn: Binding(
                        get: { store.atlasMap.isBuildings3DLayerVisible },
                        set: { store.setBuildings3DLayerVisible($0) }
                    )
                )
            }
            .padding(.horizontal, theme.metrics.spacingLg)
            .background(theme.colors.surfaceCard, in: cardShape)

            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("Оформление")
                    .tvTextStyle(theme.typography.sectionTitle)
                    .foregroundStyle(theme.colors.inkPrimary)

                HStack(spacing: theme.metrics.spacingSm) {
                    ForEach(TraVerseVisualThemeSelection.allCases) { option in
                        themeSwatchButton(option: option, sizing: sizing)
                    }
                }
            }

            Spacer(minLength: 0)
        }
        .padding(theme.metrics.spacingLg)
        .background(theme.colors.surfaceBase)
        .tvTheme(theme)
    }

    private func layerToggleRow(title: String, isOn: Binding<Bool>) -> some View {
        Toggle(isOn: isOn) {
            Text(title)
                .tvTextStyle(theme.typography.bodyPrimary)
                .foregroundStyle(theme.colors.inkPrimary)
        }
        .tint(theme.colors.accentPrimary)
        .frame(minHeight: theme.metrics.touchMin)
    }

    private func themeSwatchButton(option: TraVerseVisualThemeSelection, sizing: TraVerseUiLayoutMetrics) -> some View {
        let isSelected = store.visualThemeSelection == option
        let swatchShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let previewTheme: TvTheme = {
            switch option {
            case .auto: return TvTheme.resolve(preset: .cube, mode: .atlasLight)
            case .cube: return TvTheme.cubeLight
            case .horizon: return TvTheme.horizonLight
            case .vice: return TvTheme.viceDark
            }
        }()

        return Button {
            TvHaptics.trigger(.lightImpact)
            withAnimation(TvMotion.resolvedEaseInOut(TvMotion.themeCrossfade, reduceMotion: reduceMotion)) {
                store.setVisualThemeSelection(option)
            }
        } label: {
            VStack(spacing: theme.metrics.spacingXs) {
                ZStack {
                    swatchShape.fill(previewTheme.mapFog.ground.color)
                    Capsule()
                        .fill(previewTheme.colors.mapRouteCasing)
                        .frame(width: theme.metrics.spacing2xl + theme.metrics.spacingSm, height: theme.metrics.spacingSm + sizing.borderStrong)
                    Capsule()
                        .fill(previewTheme.colors.mapPlannedRoute)
                        .frame(width: theme.metrics.spacing2xl, height: theme.metrics.spacingXs + sizing.hairline)
                }
                .frame(height: theme.metrics.touchMin)
                .overlay(
                    swatchShape.strokeBorder(
                        isSelected ? theme.colors.accentPrimary : theme.colors.borderControl,
                        lineWidth: isSelected ? sizing.borderStrong : sizing.hairline
                    )
                )

                Text(option.displayNameRu)
                    .tvTextStyle(theme.typography.captionMetric)
                    .foregroundStyle(isSelected ? theme.colors.accentPrimary : theme.colors.inkSecondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }
}

// MARK: - Main Atlas Shell View (>= 85% Live MapLibre Canvas)

private struct AtlasHomeShellView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject var store: TraVerseUiStore
    @State private var sheetDetent: TvSheetDetent = .peek
    @State private var isLayersSheetPresented = false
    @State private var exportedGpxURL: URL?

    var body: some View {
        let isRouteBuilder = store.atlasMap.isManualRouteBuilderActive
        let isGpsDegraded = store.atlasMap.gpsSignalQuality.isDegraded
            || store.atlasMap.locationAuthorization == .denied
            || store.atlasMap.locationAuthorization == .restricted
        let isOutsidePack = store.atlasMap.isUserOutsideInstalledPackBounds
        let topTitle = "\(store.atlasMap.locationTitle) · открыто \(store.atlasMap.formattedUnlockedPercentRu)"

        GeometryReader { proxy in
            let sizing = TraVerseUiLayoutMetrics(theme: theme)
            let tabBarBottomOffset: TvDimension = store.showsBottomTabBar
                ? sizing.floatingTabBarHeight + theme.metrics.spacingSm + theme.metrics.spacingSm + sizing.borderStrong
                : 0
            let effectiveSheetContainerHeight = max(
                proxy.size.height - tabBarBottomOffset,
                theme.metrics.touchHudPrimary + theme.metrics.touchHudSecondary
            )
            let sheetHeight = TvMapDetentMetrics.height(
                for: sheetDetent,
                containerHeight: Double(effectiveSheetContainerHeight),
                peekMinHeight: Double(theme.metrics.touchHudPrimary + theme.metrics.touchHudSecondary)
            )
            let isFloatingPeekCard = store.showsBottomTabBar && sheetDetent == .peek
            let floatingPeekShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)

            ZStack(alignment: .bottom) {
                TraVerseMapViewportBackdrop(
                    context: store.makeMapViewportContext(for: .atlasCorridor),
                    provider: store.mapViewportProvider,
                    onSelectCoordinate: isRouteBuilder
                        ? { coord in store.handleExactRouteMapTap(at: coord) }
                        : nil
                )
                .ignoresSafeArea(edges: .top)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .overlay(alignment: .top) {
                    VStack(spacing: theme.metrics.spacingSm) {
                        if isRouteBuilder {
                            AtlasRouteBuilderTopBar(store: store) {
                                TvHaptics.trigger(.selection)
                                withAnimation(TvMotion.resolved(TvMotion.routeModeTransition, reduceMotion: reduceMotion)) {
                                    store.setManualRouteBuilderActive(false)
                                }
                            }
                        } else {
                            AtlasTopStatusCapsule(
                                title: topTitle,
                                isDegraded: isGpsDegraded || isOutsidePack,
                                degradedHint: isOutsidePack
                                    ? "Вне загруженной карты города"
                                    : (isGpsDegraded ? store.atlasMap.gpsSignalQuality.badgeLabelRu : nil),
                                surfacePreference: store.surfaceGlassPreference,
                                overrideReduceTransparency: store.overrideReduceTransparency
                            ) {
                                if isOutsidePack {
                                    store.navigate(to: .mapHomeOffline)
                                } else {
                                    store.selectTab(.data)
                                }
                            }
                        }

                        if store.atlasMap.locationAuthorization == .denied || store.atlasMap.locationAuthorization == .restricted {
                            TraVerseLocationDeniedBanner {
                                store.openAppSettings()
                            }
                            .padding(.horizontal, theme.metrics.safeAreaSide)
                        }
                    }
                    .padding(.top, theme.metrics.spacingSm)
                }

                if !isRouteBuilder && sheetDetent != .full {
                    HStack {
                        Spacer()
                        AtlasThumbZoneControls(
                            trackingMode: store.atlasMap.cameraTrackingMode,
                            showCompass: store.atlasMap.shouldShowCompassRose,
                            surfacePreference: store.surfaceGlassPreference,
                            overrideReduceTransparency: store.overrideReduceTransparency,
                            onOpenLayers: {
                                TvHaptics.trigger(.lightImpact)
                                isLayersSheetPresented = true
                            },
                            onTapCompass: {
                                TvHaptics.trigger(.selection)
                                store.resetMapCompassNorth()
                            },
                            onTapTracking: {
                                TvHaptics.trigger(.selection)
                                store.cycleMapCameraTrackingMode()
                            }
                        )
                    }
                    .padding(.trailing, theme.metrics.safeAreaSide)
                    .padding(.bottom, TvDimension(sheetHeight) + tabBarBottomOffset + theme.metrics.spacingMd)
                }

                if isRouteBuilder {
                    AtlasRouteBuilderBottomSheet(store: store) {
                        Task { @MainActor in
                            if let url = await store.exportExactRouteGpx() {
                                exportedGpxURL = url
                            }
                        }
                    }
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                } else {
                    TvMapDetentSheet(
                        detent: $sheetDetent,
                        containerHeight: effectiveSheetContainerHeight,
                        surfacePreference: store.surfaceGlassPreference,
                        overrideReduceTransparency: store.overrideReduceTransparency,
                        onMapBottomPaddingChange: { pad in
                            store.updateMapSheetBottomPadding(Double(pad + tabBarBottomOffset))
                        }
                    ) { activeDetent in
                        if activeDetent == .peek {
                            AtlasPeekSheetContent(
                                store: store,
                                onOpenRouteBuilder: {
                                    TvHaptics.trigger(.selection)
                                    withAnimation(TvMotion.resolved(TvMotion.routeModeTransition, reduceMotion: reduceMotion)) {
                                        store.setManualRouteBuilderActive(true)
                                    }
                                },
                                onExpandToHalf: {
                                    TvHaptics.trigger(.lightImpact)
                                    withAnimation(TvMotion.resolved(TvMotion.sheetDetent, reduceMotion: reduceMotion)) {
                                        sheetDetent = .half
                                    }
                                }
                            )
                        } else {
                            AtlasExpandedLoopSheetContent(store: store, isFull: activeDetent == .full)
                        }
                    }
                    .clipShape(floatingPeekShape)
                    .overlay {
                        if isFloatingPeekCard {
                            floatingPeekShape
                                .strokeBorder(theme.colors.surfaceGlassStroke, lineWidth: sizing.hairline)
                        }
                    }
                    .padding(.horizontal, isFloatingPeekCard ? theme.metrics.spacingMd : 0)
                    .padding(.bottom, tabBarBottomOffset)
                }
            }
        }
        .background(theme.mapFog.ground.color)
        .animation(TvMotion.resolvedEaseInOut(TvMotion.themeCrossfade, reduceMotion: reduceMotion), value: store.visualThemeSelection)
        .onAppear {
            store.updateReduceMotion(reduceMotion)
        }
        .onChange(of: reduceMotion) { newValue in
            store.updateReduceMotion(newValue)
        }
        .sheet(isPresented: $isLayersSheetPresented) {
            AtlasLayersSheetView(store: store) {
                isLayersSheetPresented = false
            }
            .presentationDetents([.medium])
            .presentationDragIndicator(.visible)
        }
        #if canImport(UIKit)
        .sheet(isPresented: Binding(
            get: { exportedGpxURL != nil },
            set: { if !$0 { exportedGpxURL = nil } }
        )) {
            if let url = exportedGpxURL {
                ActivityShareSheet(items: [url])
            }
        }
        #endif
    }
}

public struct MapHomeDefaultView: View {
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        AtlasHomeShellView(store: store)
    }
}

public struct MapHomeDarkView: View {
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        AtlasHomeShellView(store: store)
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
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let manager = store.regionPackManager
        let hasPro = store.effectiveHasProAccess

        TraVerseScrollableColumn {
            TraVerseNavigationBackBar(
                parentLabel: store.backParentTitle,
                title: "Офлайн-карты",
                onBack: { store.navigateBack() }
            )

            if !hasPro, let limitMessage = manager.freeLimitBannerMessage {
                TvStatusBanner(
                    title: "Ограничение бесплатного тарифа",
                    message: limitMessage,
                    tone: .amber
                )
                TvSecondaryButton(title: "Открыть все регионы в Pro") {
                    store.navigate(to: .paywallProOffer)
                }
            }

            if let errorMessage = manager.errorMessage {
                TvToast(message: errorMessage, tone: .error)
            }

            Text("Доступные города")
                .tvTextStyle(theme.typography.sectionTitle)
                .foregroundStyle(theme.colors.inkPrimary)
                .padding(.top, theme.metrics.spacingSm)

            ForEach(manager.packs) { pack in
                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                            Text(pack.displayName)
                                .tvTextStyle(theme.typography.sectionTitle)
                                .foregroundStyle(theme.colors.inkPrimary)
                            Text(pack.isActive ? "\(pack.sizeLabel) · Активная карта" : pack.sizeLabel)
                                .tvTextStyle(theme.typography.bodySecondary)
                                .foregroundStyle(theme.colors.inkSecondary)
                        }
                        Spacer(minLength: theme.metrics.spacingXs)
                        if pack.isActive {
                            TvIconView(.check, size: theme.metrics.spacingLg, color: theme.colors.accentPrimary, weight: .semibold)
                        }
                    }

                    if pack.isDownloading {
                        ProgressView(value: pack.downloadFraction, total: 1.0)
                            .tint(theme.colors.accentPrimary)
                        HStack {
                            Text("Загрузка · \(Int((pack.downloadFraction * 100.0).rounded()))%")
                                .tvTextStyle(theme.typography.bodySecondary)
                                .foregroundStyle(theme.colors.inkSecondary)
                            Spacer()
                            Button("Отменить") {
                                store.cancelManagedRegionPackDownload(packId: pack.packId)
                            }
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.accentTimerRed)
                        }
                    } else if pack.isDownloaded {
                        HStack(spacing: theme.metrics.spacingSm) {
                            if !pack.isActive {
                                TvPrimaryButton(title: "Выбрать") {
                                    Task { await store.activateManagedRegionPack(packId: pack.packId) }
                                }
                            }
                            TvSecondaryButton(title: "Удалить") {
                                pendingDeletePack = pack
                            }
                        }
                    } else {
                        TvPrimaryButton(title: "Скачать · \(pack.sizeLabel)", trailingIcon: .downloadOffline) {
                            Task { await store.downloadManagedRegionPack(packId: pack.packId) }
                        }
                    }
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.surfaceCard, in: cardShape)
            }

            if let gpxError = store.lastGpxExportError {
                TvToast(message: gpxError, tone: .error)
            } else if let gpxStatus = store.lastGpxExportStatus {
                TvToast(message: gpxStatus, tone: .success)
                if let file = store.lastSharedGpxFileURL {
                    ShareLink("Поделиться GPX", item: file)
                }
            }

            TvSecondaryButton(title: "Экспорт маршрута в GPX") { choosingGpxPurpose = true }
                .confirmationDialog("Кому предназначен GPX?", isPresented: $choosingGpxPurpose, titleVisibility: .visible) {
                    Button("На велокомпьютер · полный маршрут") {
                        Task {
                            guard let url = await store.exportQuestGpx() else { return }
                            do {
                                document = try PersonalRouteDocument(url: url)
                                savingPersonalRoute = true
                            } catch { store.lastGpxExportError = "Не удалось открыть файл GPX." }
                        }
                    }
                    Button("Поделиться · скрыть дом") {
                        Task { await store.exportQuestGpx(forSharing: true) }
                    }
                }
        }
        .alert(
            "Удалить карту «\(pendingDeletePack?.displayName ?? "")»?",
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
            Text("Файлы карты (\(target.sizeLabel)) будут удалены с устройства. Ваши поездки и открытые участки сохранятся.")
        }
        .fileExporter(
            isPresented: $savingPersonalRoute,
            document: document,
            contentType: PersonalRouteDocument.contentType,
            defaultFilename: "route.gpx"
        ) { result in
            if case .failure = result { store.lastGpxExportError = "Не удалось сохранить GPX." }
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
            TraVerseMapViewportBackdrop(
                context: store.makeMapViewportContext(for: .coldStartFog),
                provider: store.mapViewportProvider
            )
            .ignoresSafeArea(edges: .top)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .overlay(alignment: .top) {
                TraVerseNavigationBackBar(
                    parentLabel: store.backParentTitle,
                    title: "Первый выезд",
                    onBack: { store.navigateBack() }
                )
                .padding(.horizontal, theme.metrics.safeAreaSide)
                .padding(.top, theme.metrics.spacingMd)
            }

            TvTactileDock(
                showGrabHandle: true,
                surfacePreference: store.surfaceGlassPreference,
                overrideReduceTransparency: store.overrideReduceTransparency
            ) {
                VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                    Text("Город ждёт первого выезда")
                        .tvTextStyle(theme.typography.titleScreen)
                        .foregroundStyle(theme.colors.inkPrimary)

                    Text("Откройте прошлые поездки из файлов или выезжайте на короткую петлю в ближайший туман.")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)

                    TvPrimaryButton(title: "Поехать") {
                        store.startQuestRide()
                    }
                    TvSecondaryButton(title: "Импортировать поездки") {
                        store.navigate(to: .importLocalBulkZip)
                    }
                }
                .padding(.bottom, sizing.compactGap)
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
        ZStack(alignment: .bottom) {
            TraVerseMapViewportBackdrop(
                context: store.makeMapViewportContext(for: .reliefHillshade),
                provider: store.mapViewportProvider
            )
            .ignoresSafeArea(edges: .top)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .overlay(alignment: .top) {
                TraVerseNavigationBackBar(
                    parentLabel: store.backParentTitle,
                    title: "Рельеф и высоты",
                    onBack: { store.navigateBack() }
                )
                .padding(.horizontal, theme.metrics.safeAreaSide)
                .padding(.top, theme.metrics.spacingMd)
            }

            TvTactileDock(
                showGrabHandle: true,
                surfacePreference: store.surfaceGlassPreference,
                overrideReduceTransparency: store.overrideReduceTransparency
            ) {
                VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                    HStack {
                        Text("Профиль высот")
                            .tvTextStyle(theme.typography.sectionTitle)
                            .foregroundStyle(theme.colors.inkPrimary)
                        Spacer()
                        Text(store.atlasMap.reliefElevationGainText)
                            .tvTextStyle(theme.typography.metricInline)
                            .foregroundStyle(theme.colors.accentPrimary)
                    }

                    TraVerseElevationProfileChart(
                        peakLabel: store.atlasMap.reliefPeakLabel,
                        elevationSamples: store.atlasMap.reliefElevationSamplesMeters,
                        scrubFraction: store.atlasMap.elevationScrubFraction,
                        onScrubFraction: { store.scrubElevationProfile(fraction: $0) }
                    )

                    TvPrimaryButton(title: "Поехать по маршруту") {
                        store.startQuestRide(questTitle: store.atlasMap.questTitleLight)
                    }
                }
            }
        }
        .background(theme.colors.surfaceBase)
    }
}
