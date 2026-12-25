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
                Image(systemName: "magnifyingglass")
                    .font(theme.typography.symbolFont(size: theme.metrics.spacingMd + sizing.borderStrong, weight: .semibold))
                    .foregroundStyle(theme.colors.inkSecondary)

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
        .accessibilityLabel(degradedHint.map { "\(title). \($0). Офлайн-поиск" } ?? "\(title). Офлайн-поиск")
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
        // B8: Honest 3-state 2D/3D camera cycle icon: location.fill (2D) -> location.north.line.fill (3D 50°) -> location (2D overview).
        let trackingSymbol: String = {
            switch trackingMode {
            case .followNorthUp: return "location.fill"
            case .followHeadingUp: return "location.north.line.fill"
            case .freePan: return "location"
            }
        }()
        let trackingA11y: String = {
            switch trackingMode {
            case .followNorthUp: return "Режим 2D по позиции"
            case .followHeadingUp: return "Режим 3D по курсу 50 градусов"
            case .freePan: return "Обзор 2D"
            }
        }()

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

            Button(action: onTapTracking) {
                Image(systemName: trackingSymbol)
                    .font(theme.typography.symbolFont(size: theme.metrics.spacingLg + sizing.borderStrong, weight: .medium))
                    .foregroundStyle(isFollowing ? theme.colors.accentPrimary : theme.colors.inkPrimary)
                    .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                    .tvSurfaceGlass(
                        role: .floatingControl,
                        cornerRadius: theme.metrics.radiusPill,
                        preference: surfacePreference,
                        overrideReduceTransparency: overrideReduceTransparency
                    )
            }
            .buttonStyle(.plain)
            .accessibilityLabel(trackingA11y)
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
        // B7: Never show hardcoded "+18 новых гексов" fallback — only real computed hex count or clean distance summary.
        let computedHexes = max(0, store.atlasMap.manualRouteNewHexCount)
        let peekSummaryLine: String = computedHexes > 0
            ? "Свежий круг в туман · \(store.atlasMap.smartLoopPreset.labelRu) · +\(computedHexes) новых гексов"
            : "Свежий круг в туман · \(store.atlasMap.smartLoopPreset.labelRu)"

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
                    Text(peekSummaryLine)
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

private struct AtlasBikeSwitcherChip: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let activeName: String = {
            if let selected = store.bikeGarage.bikes.first(where: { $0.id == store.bikeGarage.selectedBikeId }) {
                return selected.bike.name
            }
            return store.bikeGarage.valhallaProfile.displayName
        }()

        Menu {
            if store.bikeGarage.bikes.isEmpty {
                Text(store.bikeGarage.valhallaProfile.displayName)
            } else {
                ForEach(store.bikeGarage.bikes) { item in
                    Button {
                        store.selectActiveGarageBike(bikeId: item.id)
                    } label: {
                        Text("\(item.bike.name) · \(item.bike.valhallaProfile.displayName)")
                    }
                }
            }
        } label: {
            HStack(spacing: theme.metrics.spacingSm) {
                TvIconView(.bicycle, size: theme.metrics.spacingMd, color: theme.colors.accentPrimary, weight: .semibold)
                Text(activeName)
                    .tvTextStyle(theme.typography.captionMetric)
                    .fontWeight(.semibold)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                Image(systemName: "chevron.down")
                    .font(theme.typography.symbolFont(size: theme.metrics.spacingSm + theme.metrics.spacingXs, weight: .semibold))
                    .foregroundStyle(theme.colors.inkTertiary)
            }
            .padding(.horizontal, theme.metrics.spacingMd)
            .frame(minHeight: theme.metrics.touchMin)
            .background(theme.colors.surfaceElevated, in: shape)
        }
        .accessibilityLabel("Выбрать велосипед: \(activeName)")
    }
}

private struct SavedRoutesListView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    let onImportGpxTap: () -> Void
    let onNavigateRoute: () -> Void

    var body: some View {
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)

        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            Button(action: onImportGpxTap) {
                HStack(spacing: theme.metrics.spacingSm) {
                    TvIconView(.downloadOffline, size: theme.metrics.spacingLg, color: theme.colors.accentPrimary, weight: .semibold)
                    Text("Импорт GPX-маршрута")
                        .tvTextStyle(theme.typography.buttonLabel)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Spacer(minLength: 0)
                    TvIconView(.chevronForward, size: theme.metrics.spacingMd, color: theme.colors.inkTertiary, weight: .semibold)
                }
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                .background(theme.colors.surfaceElevated, in: cardShape)
            }
            .buttonStyle(.plain)

            if let toast = store.atlasMap.manualRouteToastMessage {
                TvToast(message: toast, tone: store.atlasMap.manualRouteToastIsError ? .error : .info)
            }

            if store.atlasMap.savedRoutes.isEmpty {
                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text("Нет сохранённых маршрутов")
                        .tvTextStyle(theme.typography.bodyPrimary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Text("Сохраните петлю, маршрут из конструктора или импортируйте GPX для офлайн-навигации.")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(theme.metrics.spacingMd)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.surfaceElevated, in: cardShape)
            } else {
                ForEach(store.atlasMap.savedRoutes) { route in
                    SavedRouteRowView(
                        route: route,
                        onToggleFavorite: { store.toggleSavedRouteFavorite(id: route.id) },
                        onDelete: { store.deleteSavedRoute(id: route.id) },
                        onLoad: {
                            TvHaptics.trigger(.selection)
                            store.loadSavedRouteForNavigation(route, startImmediately: false)
                            onNavigateRoute()
                        },
                        onStart: {
                            TvHaptics.trigger(.heavyImpact)
                            store.loadSavedRouteForNavigation(route, startImmediately: true)
                        }
                    )
                }
            }
        }
    }
}

private struct SavedRouteRowView: View {
    @Environment(\.tvTheme) private var theme
    let route: SavedRouteRecord
    let onToggleFavorite: () -> Void
    let onDelete: () -> Void
    let onLoad: () -> Void
    let onStart: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let kmText = String(format: "%.1f км", route.distanceKm).replacingOccurrences(of: ".", with: ",")
        let gainPart = route.elevationGainMeters >= 1.0 ? " · +\(Int(route.elevationGainMeters.rounded())) м" : ""

        HStack(spacing: theme.metrics.spacingSm) {
            Button(action: onToggleFavorite) {
                Image(systemName: route.isFavorite ? "star.fill" : "star")
                    .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                    .foregroundStyle(route.isFavorite ? theme.colors.accentAmber : theme.colors.inkTertiary)
                    .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(route.isFavorite ? "Убрать из избранного" : "В избранное")

            Button(action: onLoad) {
                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text(route.title)
                        .tvTextStyle(theme.typography.bodyPrimary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .lineLimit(1)
                    Text("\(kmText)\(gainPart) · ~\(route.estimatedMinutes) мин")
                        .tvTextStyle(theme.typography.captionMetric)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .buttonStyle(.plain)

            Button(action: onStart) {
                TvIconView(.play, size: theme.metrics.spacingMd + theme.metrics.spacingXs, color: theme.colors.inkOnAccent, weight: .semibold)
                    .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                    .background(theme.colors.accentPrimary, in: shape)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Поехать по маршруту \(route.title)")

            Button(action: onDelete) {
                TvIconView(.trash, size: theme.metrics.spacingMd + theme.metrics.spacingXs, color: theme.colors.inkSecondary, weight: .medium)
                    .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Удалить маршрут \(route.title)")
        }
        .padding(.horizontal, theme.metrics.spacingSm)
        .padding(.vertical, theme.metrics.spacingXs)
        .background(theme.colors.surfaceElevated, in: shape)
    }
}

private struct OfflineSearchSheetView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    let onDismiss: () -> Void

    var body: some View {
        let inputShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            HStack(spacing: theme.metrics.spacingSm) {
                Text("Офлайн-поиск · \(store.atlasMap.locationTitle)")
                    .tvTextStyle(theme.typography.titleScreen)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                Spacer()
                Button(action: onDismiss) {
                    TvIconView(.close, size: theme.metrics.spacingLg, color: theme.colors.inkSecondary, weight: .semibold)
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                        .background(theme.colors.surfaceElevated, in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Закрыть поиск")
            }

            HStack(spacing: theme.metrics.spacingSm) {
                Image(systemName: "magnifyingglass")
                    .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                    .foregroundStyle(theme.colors.inkSecondary)

                TextField(
                    "Улица, парк, район или река…",
                    text: Binding(
                        get: { store.atlasMap.offlineSearchQuery },
                        set: { store.performOfflineSearch(query: $0) }
                    )
                )
                .tvTextStyle(theme.typography.bodyPrimary)
                .foregroundStyle(theme.colors.inkPrimary)
                .autocorrectionDisabled()

                if !store.atlasMap.offlineSearchQuery.isEmpty {
                    Button {
                        store.performOfflineSearch(query: "")
                    } label: {
                        TvIconView(.close, size: theme.metrics.spacingMd, color: theme.colors.inkTertiary, weight: .semibold)
                            .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Очистить поиск")
                }
            }
            .padding(.horizontal, theme.metrics.spacingMd)
            .frame(minHeight: theme.metrics.touchMin)
            .background(theme.colors.surfaceElevated, in: inputShape)

            ScrollView(showsIndicators: false) {
                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    if store.atlasMap.offlineSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Text("100% офлайн-индекс из карты города · поддерживает кириллицу и ё/е.")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkSecondary)
                            .padding(.top, theme.metrics.spacingSm)
                    } else if store.atlasMap.offlineSearchResults.isEmpty {
                        Text("Ничего не найдено в текущем регионе.")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkSecondary)
                            .padding(.top, theme.metrics.spacingSm)
                    } else {
                        ForEach(store.atlasMap.offlineSearchResults) { result in
                            OfflineSearchResultRow(
                                result: result,
                                pillShape: pillShape,
                                onShow: {
                                    TvHaptics.trigger(.selection)
                                    store.flyToSearchResult(result)
                                    onDismiss()
                                },
                                onAddPin: {
                                    TvHaptics.trigger(.mediumImpact)
                                    store.addSearchResultAsWaypoint(result)
                                    onDismiss()
                                }
                            )
                        }
                    }
                }
            }
        }
        .padding(theme.metrics.spacingLg)
        .background(theme.colors.surfaceBase)
        .tvTheme(theme)
        .onAppear {
            store.ensureOfflineGazetteerLoaded()
        }
    }
}

private struct OfflineSearchResultRow: View {
    @Environment(\.tvTheme) private var theme
    let result: GazetteerSearchResult
    let pillShape: RoundedRectangle
    let onShow: () -> Void
    let onAddPin: () -> Void

    var body: some View {
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let isExplored = result.isExplored == true
        let statusLabel = isExplored ? "Открыто" : "В тумане"
        let distPart: String = {
            guard let meters = result.distanceFromCameraMeters, meters.isFinite else { return "" }
            if meters >= 1_000.0 {
                return " · \(String(format: "%.1f км", meters / 1_000.0).replacingOccurrences(of: ".", with: ","))"
            }
            return " · \(Int(meters.rounded())) м"
        }()

        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            HStack(spacing: theme.metrics.spacingSm) {
                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text(result.entry.nameRu)
                        .tvTextStyle(theme.typography.bodyPrimary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .lineLimit(1)
                    Text("\(result.entry.kind.labelRu)\(distPart)")
                        .tvTextStyle(theme.typography.captionMetric)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                Text(statusLabel)
                    .tvTextStyle(theme.typography.captionMetric)
                    .fontWeight(.semibold)
                    .foregroundStyle(isExplored ? theme.colors.wearOk : theme.colors.inkSecondary)
                    .padding(.horizontal, theme.metrics.spacingSm)
                    .padding(.vertical, theme.metrics.spacingXs)
                    .background(isExplored ? theme.colors.wearOkTint : theme.colors.surfaceCard, in: pillShape)
            }

            HStack(spacing: theme.metrics.spacingSm) {
                Button(action: onShow) {
                    Text("Показать")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                        .background(theme.colors.surfaceCard, in: cardShape)
                }
                .buttonStyle(.plain)

                Button(action: onAddPin) {
                    Text("+ Точка")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkOnAccent)
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                        .background(theme.colors.accentPrimary, in: cardShape)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(theme.metrics.spacingMd)
        .background(theme.colors.surfaceElevated, in: cardShape)
    }
}

private struct AtlasExpandedLoopSheetContent: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    let isFull: Bool
    let onImportGpxTap: () -> Void
    let onCollapseToPeek: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let ctaShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let title = store.atlasMap.smartLoopSectorTitle ?? store.atlasMap.questTitleLight

        ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                HStack(spacing: theme.metrics.spacingXs) {
                    ForEach(AtlasExpandedSheetTab.allCases) { tab in
                        let isSelected = store.atlasMap.activeSheetTab == tab
                        Button {
                            TvHaptics.trigger(.selection)
                            store.selectActiveSheetTab(tab)
                        } label: {
                            Text(tab.labelRu)
                                .tvTextStyle(theme.typography.bodySecondary)
                                .fontWeight(isSelected ? .semibold : .regular)
                                .foregroundStyle(isSelected ? theme.colors.inkPrimary : theme.colors.inkSecondary)
                                .lineLimit(1)
                                .minimumScaleFactor(0.85)
                                .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                                .background(isSelected ? theme.colors.surfaceCard : Color.clear, in: pillShape)
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                    }
                }
                .padding(theme.metrics.spacingXs)
                .background(theme.colors.surfaceElevated, in: pillShape)

                if store.atlasMap.activeSheetTab == .savedRoutes {
                    SavedRoutesListView(
                        store: store,
                        onImportGpxTap: onImportGpxTap,
                        onNavigateRoute: onCollapseToPeek
                    )
                } else {
                    HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                        Text(title)
                            .tvTextStyle(theme.typography.titleScreen)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.85)
                            .frame(maxWidth: .infinity, alignment: .leading)

                        Button {
                            _ = store.saveCurrentRouteToLibrary()
                        } label: {
                            Image(systemName: "bookmark")
                                .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                                .foregroundStyle(theme.colors.inkPrimary)
                                .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                                .background(theme.colors.surfaceElevated, in: pillShape)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Сохранить маршрут")

                        Button {
                            TvHaptics.trigger(.selection)
                            store.cycleSmartLoopSector()
                        } label: {
                            HStack(spacing: theme.metrics.spacingXs) {
                                TvIconView(.refresh, size: theme.metrics.spacingMd + sizing.borderStrong, color: theme.colors.inkPrimary, weight: .medium)
                                Text("Сектор")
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

                    // B6: Strategy toggle (В туман / Быстрая разведка) + Bike Switcher chip matching Android parity.
                    HStack(spacing: theme.metrics.spacingSm) {
                        HStack(spacing: theme.metrics.spacingXs) {
                            ForEach(FogLoopStrategy.allCases) { strategy in
                                let isSelected = store.atlasMap.smartLoopStrategy == strategy
                                Button {
                                    TvHaptics.trigger(.selection)
                                    store.setSmartLoopStrategy(strategy)
                                } label: {
                                    Text(strategy == .maxNewHexes ? "В туман" : "Быстрая разведка")
                                        .tvTextStyle(theme.typography.captionMetric)
                                        .fontWeight(isSelected ? .semibold : .regular)
                                        .foregroundStyle(isSelected ? theme.colors.inkPrimary : theme.colors.inkSecondary)
                                        .lineLimit(1)
                                        .minimumScaleFactor(0.8)
                                        .padding(.horizontal, theme.metrics.spacingSm)
                                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                                        .background(isSelected ? theme.colors.surfaceCard : Color.clear, in: pillShape)
                                }
                                .buttonStyle(.plain)
                                .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                            }
                        }
                        .padding(theme.metrics.spacingXs)
                        .background(theme.colors.surfaceElevated, in: pillShape)

                        AtlasBikeSwitcherChip(store: store)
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
    let onOpenSearch: () -> Void
    let onClose: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)

        HStack(spacing: theme.metrics.spacingXs) {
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

            Button(action: onOpenSearch) {
                Image(systemName: "magnifyingglass")
                    .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                    .foregroundStyle(theme.colors.inkPrimary)
                    .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Поиск места для добавления точки")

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

private struct AtlasRoutePinChipsRow: View {
    @Environment(\.tvTheme) private var theme
    let waypoints: [PlannedWaypoint]
    let onRemove: (String) -> Void

    var body: some View {
        let chipShape = Capsule()
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: theme.metrics.spacingXs) {
                ForEach(Array(waypoints.enumerated()), id: \.element.id) { idx, pin in
                    Button {
                        TvHaptics.trigger(.lightImpact)
                        onRemove(pin.id)
                    } label: {
                        HStack(spacing: theme.metrics.spacingXs) {
                            Text("\(idx + 1)")
                                .tvTextStyle(theme.typography.captionMetric)
                                .fontWeight(.bold)
                                .foregroundStyle(theme.colors.inkOnAccent)
                                .frame(width: theme.metrics.spacingLg, height: theme.metrics.spacingLg)
                                .background(theme.colors.accentPrimary, in: Circle())
                            TvIconView(.close, size: theme.metrics.spacingSm + theme.metrics.spacingXs, color: theme.colors.inkSecondary, weight: .semibold)
                        }
                        .padding(.horizontal, theme.metrics.spacingSm)
                        .frame(minHeight: theme.metrics.touchMin)
                        .background(theme.colors.surfaceElevated, in: chipShape)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Удалить точку \(idx + 1)")
                }
            }
        }
    }
}

private struct AtlasRouteBuilderElevationPanel: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
            Button {
                TvHaptics.trigger(.selection)
                store.atlasMap.isRouteBuilderElevationExpanded.toggle()
            } label: {
                HStack(spacing: theme.metrics.spacingSm) {
                    TvIconView(.elevation, size: theme.metrics.spacingMd + theme.metrics.spacingXs, color: theme.colors.accentPrimary, weight: .semibold)
                    Text("Профиль высот · \(store.atlasMap.reliefElevationGainText)")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Spacer()
                    Image(systemName: store.atlasMap.isRouteBuilderElevationExpanded ? "chevron.up" : "chevron.down")
                        .font(theme.typography.symbolFont(size: theme.metrics.spacingMd, weight: .semibold))
                        .foregroundStyle(theme.colors.inkSecondary)
                }
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(minHeight: theme.metrics.touchMin)
                .background(theme.colors.surfaceElevated, in: shape)
            }
            .buttonStyle(.plain)

            if store.atlasMap.isRouteBuilderElevationExpanded {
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
            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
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

                // B5: Removable pin chips 1..8 + Bike Switcher chip
                if hasPoints {
                    HStack(spacing: theme.metrics.spacingSm) {
                        AtlasRoutePinChipsRow(
                            waypoints: store.atlasMap.exactWaypoints,
                            onRemove: { store.removeExactWaypoint(id: $0) }
                        )
                        AtlasBikeSwitcherChip(store: store)
                    }
                } else {
                    HStack {
                        AtlasBikeSwitcherChip(store: store)
                        Spacer(minLength: 0)
                    }
                }

                // B5: Expandable 60 FPS Elevation Profile syncing isolated elevation-scrub-cursor
                if hasRoute && !store.atlasMap.reliefElevationSamplesMeters.isEmpty {
                    AtlasRouteBuilderElevationPanel(store: store)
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
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchHudSecondary)
                        .background(theme.colors.surfaceElevated, in: ctaShape)
                    }
                    .buttonStyle(.plain)
                    .disabled(!hasPoints)
                    .accessibilityLabel("Очистить все точки")

                    Button {
                        _ = store.saveCurrentRouteToLibrary()
                    } label: {
                        Image(systemName: "bookmark")
                            .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                            .foregroundStyle((hasRoute && !isRouting) ? theme.colors.inkPrimary : theme.colors.inkTertiary)
                            .frame(width: theme.metrics.touchMin, height: theme.metrics.touchHudSecondary)
                            .background(theme.colors.surfaceElevated, in: ctaShape)
                    }
                    .buttonStyle(.plain)
                    .disabled(!hasRoute || isRouting)
                    .accessibilityLabel("Сохранить маршрут")

                    Button(action: onExportGpx) {
                        TvIconView(
                            .share,
                            size: theme.metrics.spacingLg,
                            color: (hasRoute && !isRouting) ? theme.colors.inkPrimary : theme.colors.inkTertiary,
                            weight: .medium
                        )
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchHudSecondary)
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
            case .auto: return TvTheme.resolve(preset: .alabaster, mode: .atlasLight)
            case .alabaster: return TvTheme.alabasterLight
            case .alpine: return TvTheme.alpineLight
            case .obsidian: return TvTheme.obsidianDark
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
    @State private var isOfflineSearchPresented = false
    @State private var isGpxImporterPresented = false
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
                            AtlasRouteBuilderTopBar(
                                store: store,
                                onOpenSearch: {
                                    TvHaptics.trigger(.lightImpact)
                                    isOfflineSearchPresented = true
                                },
                                onClose: {
                                    TvHaptics.trigger(.selection)
                                    withAnimation(TvMotion.resolved(TvMotion.routeModeTransition, reduceMotion: reduceMotion)) {
                                        store.setManualRouteBuilderActive(false)
                                    }
                                }
                            )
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
                                TvHaptics.trigger(.lightImpact)
                                isOfflineSearchPresented = true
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
                            AtlasExpandedLoopSheetContent(
                                store: store,
                                isFull: activeDetent == .full,
                                onImportGpxTap: {
                                    isGpxImporterPresented = true
                                },
                                onCollapseToPeek: {
                                    withAnimation(TvMotion.resolved(TvMotion.sheetDetent, reduceMotion: reduceMotion)) {
                                        sheetDetent = .peek
                                    }
                                }
                            )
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
            #if DEBUG
            let args = ProcessInfo.processInfo.arguments
            if args.contains("--qa-open-search") {
                isOfflineSearchPresented = true
            }
            if args.contains("--qa-sheet-half") {
                sheetDetent = .half
            }
            #endif
        }
        .onChange(of: reduceMotion) { newValue in
            store.updateReduceMotion(newValue)
        }
        .sheet(isPresented: $isOfflineSearchPresented) {
            OfflineSearchSheetView(store: store) {
                isOfflineSearchPresented = false
            }
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
        .fileImporter(
            isPresented: $isGpxImporterPresented,
            allowedContentTypes: [UTType(filenameExtension: "gpx") ?? .xml],
            allowsMultipleSelection: false
        ) { result in
            if case .success(let urls) = result, let fileURL = urls.first {
                let accessed = fileURL.startAccessingSecurityScopedResource()
                defer { if accessed { fileURL.stopAccessingSecurityScopedResource() } }
                if let data = try? Data(contentsOf: fileURL) {
                    _ = store.importGpxRouteForNavigation(data: data)
                }
            }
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
