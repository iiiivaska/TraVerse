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

extension AtlasMapUiSnapshot {
    var atlasStatusHint: String? {
        if isUserOutsideInstalledPackBounds { return "Вне загруженной карты города" }
        if locationAuthorization == .denied || locationAuthorization == .restricted {
            return "Доступ к GPS отключён"
        }
        return gpsSignalQuality.isDegraded ? gpsSignalQuality.badgeLabelRu : nil
    }
}

private struct AtlasViewportStatusKey: EnvironmentKey {
    static let defaultValue: AtlasViewportStatus? = nil
}

extension EnvironmentValues {
    var atlasViewportStatus: AtlasViewportStatus? {
        get { self[AtlasViewportStatusKey.self] }
        set { self[AtlasViewportStatusKey.self] = newValue }
    }
}

private struct AtlasTopStatusCapsule: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.atlasViewportStatus) private var viewedRegion
    let fallbackTitle: String
    let isDegraded: Bool
    let degradedHint: String?
    let surfacePreference: TvSurfaceGlassPreference
    let overrideReduceTransparency: Bool?
    let onTap: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let status = viewedRegion ?? AtlasViewportStatus(title: fallbackTitle, fraction: nil)
        let dotColor = isDegraded ? theme.colors.statusWarn : theme.colors.accentSecondary
        let searchCircleSize = theme.metrics.spacing2xl + theme.metrics.spacingSm

        Button(action: onTap) {
            HStack(spacing: theme.metrics.spacingSm) {
                Circle()
                    .fill(dotColor)
                    .frame(width: theme.metrics.spacingSm, height: theme.metrics.spacingSm)
                    .accessibilityHidden(true)

                Text(status.title)
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .fontWeight(.semibold)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)

                Text("·")
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .foregroundStyle(theme.colors.inkTertiary)
                    .accessibilityHidden(true)

                Text(status.progress)
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .fontWeight(.semibold)
                    .monospacedDigit()
                    .foregroundStyle(theme.colors.accentPrimary)
                    .lineLimit(1)
                    .layoutPriority(1)

                Spacer(minLength: theme.metrics.spacingSm)

                ZStack {
                    Circle()
                        .fill(theme.colors.surfaceSunken)
                        .frame(width: searchCircleSize, height: searchCircleSize)
                    Image(systemName: "magnifyingglass")
                        .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .semibold))
                        .foregroundStyle(theme.colors.inkPrimary)
                }
                .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
            }
            .padding(.leading, theme.metrics.spacingMd + sizing.borderStrong)
            .padding(.trailing, theme.metrics.spacingXs)
            .frame(minHeight: theme.metrics.touchMin + theme.metrics.spacingXs)
            .tvMachinedGlass(
                role: .floatingControl,
                cornerRadius: theme.metrics.radiusPill,
                preference: surfacePreference,
                overrideReduceTransparency: overrideReduceTransparency
            )
        }
        .buttonStyle(.plain)
        .padding(.horizontal, theme.metrics.safeAreaSide)
        .accessibilityLabel(Text(status.label(hint: degradedHint)))
        .accessibilityValue(Text(status.accessibilityValue))
    }
}

private struct AtlasThumbZoneControls: View {
    @Environment(\.tvTheme) private var theme
    let trackingMode: MapCameraTrackingMode
    let is3DActive: Bool
    let isReliefActive: Bool
    let showCompass: Bool
    let surfacePreference: TvSurfaceGlassPreference
    let overrideReduceTransparency: Bool?
    let onOpenLayers: () -> Void
    let onToggle3D: () -> Void
    let onTapCompass: () -> Void
    let onTapTracking: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let isFollowing = trackingMode != .freePan
        let trackingSymbol: String = {
            switch trackingMode {
            case .followNorthUp: return "location.fill"
            case .followHeadingUp: return "location.north.line.fill"
            case .freePan: return "location"
            }
        }()
        let trackingA11y: String = {
            switch trackingMode {
            case .followNorthUp: return "По моей геопозиции"
            case .followHeadingUp: return "Следование по курсу"
            case .freePan: return "Центрировать карту"
            }
        }()

        VStack(spacing: theme.metrics.spacingSm) {
            if showCompass {
                Button(action: onTapCompass) {
                    TvIconView(.compass, size: theme.metrics.spacingLg + sizing.borderStrong, color: theme.colors.accentPrimary, weight: .medium)
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                        .tvMachinedGlass(
                            role: .floatingControl,
                            cornerRadius: theme.metrics.radiusPill,
                            preference: surfacePreference,
                            overrideReduceTransparency: overrideReduceTransparency
                        )
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Сбросить компас на север")
            }

            // Unified vertical Liquid Glass Controls Stack (44 x 140pt, R: 22, 0.5pt hairline dividers)
            VStack(spacing: 0) {
                Button(action: onOpenLayers) {
                    ZStack(alignment: .topTrailing) {
                        Image(systemName: "square.3.layers.3d")
                            .font(theme.typography.symbolFont(size: theme.metrics.spacingLg + sizing.borderStrong, weight: .medium))
                            .foregroundStyle(isReliefActive ? theme.colors.accentPrimary : theme.colors.inkPrimary)
                        if isReliefActive {
                            Circle()
                                .fill(theme.colors.accentPrimary)
                                .frame(width: theme.metrics.spacingXs + sizing.hairline, height: theme.metrics.spacingXs + sizing.hairline)
                                .offset(x: theme.metrics.spacingXs, y: -theme.metrics.spacingXs * 0.5)
                        }
                    }
                    .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin + sizing.borderStrong)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Слои карты и оформление")

                Rectangle()
                    .fill(theme.colors.borderSubtle)
                    .frame(width: theme.metrics.spacing2xl, height: sizing.hairline)

                Button(action: onToggle3D) {
                    Text(is3DActive ? "3D" : "2D")
                        .tvTextStyle(theme.typography.captionMetric)
                        .fontWeight(.bold)
                        .monospacedDigit()
                        .foregroundStyle(is3DActive ? theme.colors.accentPrimary : theme.colors.inkPrimary)
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin + sizing.borderStrong)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(is3DActive ? "Переключить на 2D" : "Переключить на 3D")

                Rectangle()
                    .fill(theme.colors.borderSubtle)
                    .frame(width: theme.metrics.spacing2xl, height: sizing.hairline)

                Button(action: onTapTracking) {
                    Image(systemName: trackingSymbol)
                        .font(theme.typography.symbolFont(size: theme.metrics.spacingLg + sizing.borderStrong, weight: .medium))
                        .foregroundStyle(isFollowing ? theme.colors.accentPrimary : theme.colors.inkPrimary)
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin + sizing.borderStrong)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(trackingA11y)
            }
            .frame(width: theme.metrics.touchMin)
            .tvMachinedGlass(
                role: .floatingControl,
                cornerRadius: sizing.controlsStackRadius,
                preference: surfacePreference,
                overrideReduceTransparency: overrideReduceTransparency
            )
        }
    }
}

private struct AtlasPeekSheetContent: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    let onOpenRouteBuilder: () -> Void
    let onExpandToHalf: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        // Concentric geometry: Sheet R_top = 32pt with 16pt padding -> inner buttons R = 16pt (radiusLg).
        let buttonShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let computedHexes = max(0, store.atlasMap.manualRouteNewHexCount)
        let peekSummaryLine: String = computedHexes > 0
            ? "Петля в туман · \(store.atlasMap.smartLoopPreset.labelRu) · +\(computedHexes) \(TraVerseUiStore.russianNewHexPhrase(for: computedHexes))"
            : "Петля в туман · \(store.atlasMap.smartLoopPreset.labelRu) · \(store.atlasMap.locationTitle)"

        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            // Keep visual row at 20pt (24 + 20 + 12 + 48 = 104pt <= 116pt peek detent) while extending invisible 44pt hit-box upward into grab-handle area.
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
            .accessibilityHidden(true)
            .overlay(alignment: .bottom) {
                Button(action: onExpandToHalf) {
                    Color.clear
                        .frame(maxWidth: .infinity)
                        .frame(height: theme.metrics.touchMin)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Открыть подбор петли в туман")
                .accessibilityValue(peekSummaryLine)
            }

            HStack(spacing: theme.metrics.spacingSm + sizing.borderStrong) {
                Button(action: onOpenRouteBuilder) {
                    HStack(spacing: theme.metrics.spacingSm) {
                        TvIconView(.route, size: theme.metrics.spacingLg, color: theme.colors.inkPrimary, weight: .semibold)
                        Text("Маршрут")
                            .tvTextStyle(theme.typography.buttonLabel)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin + theme.metrics.spacingXs)
                    .background(theme.colors.surfaceSunken, in: buttonShape)
                    .overlay(buttonShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Построить маршрут")

                Button {
                    TvHaptics.trigger(.heavyImpact)
                    store.startUnplannedRide()
                } label: {
                    HStack(spacing: theme.metrics.spacingSm) {
                        TvIconView(.play, size: theme.metrics.spacingLg, color: theme.colors.inkOnAccent, weight: .semibold)
                        Text("Запись")
                            .tvTextStyle(theme.typography.buttonLabel)
                            .foregroundStyle(theme.colors.inkOnAccent)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin + theme.metrics.spacingXs)
                    .background(theme.colors.accentPrimary, in: buttonShape)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Начать запись без маршрута")
            }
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

private enum OfflineSearchCategoryFilter: String, CaseIterable, Identifiable {
    case all
    case inFog
    case parks
    case water

    var id: String { rawValue }
    var titleRu: String {
        switch self {
        case .all: return "Все"
        case .inFog: return "В тумане"
        case .parks: return "Парки"
        case .water: return "Набережные"
        }
    }
}

private struct OfflineSearchSheetView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    @State private var selectedFilter: OfflineSearchCategoryFilter = .all
    let onDismiss: () -> Void

    private var filteredResults: [GazetteerSearchResult] {
        let base = store.atlasMap.offlineSearchResults
        switch selectedFilter {
        case .all: return base
        case .inFog: return base.filter { $0.isExplored != true }
        case .parks: return base.filter { $0.entry.kind == .park }
        case .water: return base.filter { $0.entry.kind == .water }
        }
    }

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let inputShape = RoundedRectangle(cornerRadius: sizing.cardMediumRadius, style: .continuous)
        let chipShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let tagShape = RoundedRectangle(cornerRadius: theme.metrics.spacingSm, style: .continuous)

        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            HStack(spacing: theme.metrics.spacingSm) {
                Text("Офлайн-поиск · \(store.atlasMap.locationTitle)")
                    .tvTextStyle(theme.typography.titleScreen)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)
                Spacer()
                Button(action: onDismiss) {
                    Text("Отмена")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.accentPrimary)
                        .frame(minWidth: theme.metrics.touchMin, minHeight: theme.metrics.touchMin)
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
            .frame(minHeight: theme.metrics.touchMin + theme.metrics.spacingXs)
            .background(theme.colors.surfaceSunken, in: inputShape)
            .overlay(inputShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: theme.metrics.spacingSm) {
                    ForEach(OfflineSearchCategoryFilter.allCases) { filter in
                        let isSelected = selectedFilter == filter
                        Button {
                            TvHaptics.trigger(.selection)
                            selectedFilter = filter
                        } label: {
                            Text(filter.titleRu)
                                .tvTextStyle(theme.typography.captionMetric)
                                .fontWeight(.semibold)
                                .foregroundStyle(isSelected ? theme.colors.accentPrimary : theme.colors.inkPrimary)
                                .padding(.horizontal, theme.metrics.spacingMd)
                                .frame(minHeight: theme.metrics.spacing2xl + theme.metrics.spacingXs)
                                .background(
                                    isSelected ? theme.colors.accentPrimarySoft : theme.colors.surfaceSunken,
                                    in: chipShape
                                )
                                .overlay(
                                    chipShape.strokeBorder(
                                        isSelected ? theme.colors.accentPrimary : theme.colors.borderSubtle,
                                        lineWidth: isSelected ? sizing.borderMedium : sizing.hairline
                                    )
                                )
                                .frame(minWidth: theme.metrics.touchMin, minHeight: theme.metrics.touchMin)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                    }
                }
            }

            ScrollView(showsIndicators: false) {
                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    if store.atlasMap.offlineSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Text("Офлайн-база \(store.atlasMap.locationTitle) · поиск улиц, парков и набережных без интернета.")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkSecondary)
                            .padding(.top, theme.metrics.spacingSm)
                    } else if filteredResults.isEmpty {
                        Text("Ничего не найдено по выбранному фильтру.")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkSecondary)
                            .padding(.top, theme.metrics.spacingSm)
                    } else {
                        ForEach(filteredResults) { result in
                            OfflineSearchResultRow(
                                result: result,
                                tagShape: tagShape,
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

                    Text("Офлайн-база · \(store.atlasMap.locationTitle)")
                        .tvTextStyle(theme.typography.captionMetric)
                        .foregroundStyle(theme.colors.inkTertiary)
                        .padding(.top, theme.metrics.spacingSm)
                }
            }
        }
        .padding(theme.metrics.spacingLg)
        .background(theme.colors.surfaceCanvas)
        .tvTheme(theme)
        .onAppear {
            store.setOfflineSearchActive(true)
            store.ensureOfflineGazetteerLoaded()
        }
        .onDisappear {
            store.setOfflineSearchActive(false)
        }
    }
}

private struct OfflineSearchResultRow: View {
    @Environment(\.tvTheme) private var theme
    let result: GazetteerSearchResult
    let tagShape: RoundedRectangle
    let onShow: () -> Void
    let onAddPin: () -> Void

    private var categorySymbol: String {
        switch result.entry.kind {
        case .park: return "tree"
        case .water: return "water.waves"
        case .placeCity, .placeDistrict: return "building.2"
        case .street: return "mappin.and.ellipse"
        }
    }

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let iconShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd - sizing.borderStrong, style: .continuous)
        let actionShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let isExplored = result.isExplored == true
        let statusLabel = isExplored ? "Открыто" : "В тумане"
        let distPart: String = {
            guard let meters = result.distanceFromCameraMeters, meters.isFinite else { return "" }
            if meters >= 1_000.0 {
                return " · \(String(format: "%.1f км", meters / 1_000.0).replacingOccurrences(of: ".", with: ","))"
            }
            return " · \(Int(meters.rounded())) м"
        }()

        HStack(alignment: .center, spacing: theme.metrics.spacingMd) {
            ZStack {
                iconShape.fill(theme.colors.surfaceSunken)
                Image(systemName: categorySymbol)
                    .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                    .foregroundStyle(theme.colors.inkSecondary)
            }
            .frame(width: theme.metrics.spacing2xl + theme.metrics.spacingSm, height: theme.metrics.spacing2xl + theme.metrics.spacingSm)

            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                Text(result.entry.nameRu)
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .fontWeight(.semibold)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(2)
                    .fixedSize(horizontal: false, vertical: true)

                HStack(spacing: theme.metrics.spacingSm) {
                    Text("\(result.entry.kind.labelRu)\(distPart)")
                        .tvTextStyle(theme.typography.captionMetric)
                        .monospacedDigit()
                        .foregroundStyle(theme.colors.inkSecondary)
                        .lineLimit(1)

                    Text(statusLabel)
                        .tvTextStyle(theme.typography.captionMetric)
                        .fontWeight(.semibold)
                        .foregroundStyle(isExplored ? theme.colors.statusOk : theme.colors.accentSecondary)
                        .padding(.horizontal, theme.metrics.spacingSm)
                        .padding(.vertical, sizing.borderStrong)
                        .background(isExplored ? theme.colors.statusOkSoft : theme.colors.accentSecondarySoft, in: tagShape)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            HStack(spacing: theme.metrics.spacingXs) {
                Button(action: onShow) {
                    Image(systemName: "map")
                        .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                        .foregroundStyle(theme.colors.inkPrimary)
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                        .background(theme.colors.surfaceSunken, in: actionShape)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Показать \(result.entry.nameRu) на карте")

                Button(action: onAddPin) {
                    Image(systemName: "plus")
                        .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .semibold))
                        .foregroundStyle(theme.colors.accentPrimary)
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                        .background(theme.colors.accentPrimarySoft, in: actionShape)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Добавить \(result.entry.nameRu) как точку маршрута")
            }
        }
        .padding(.horizontal, theme.metrics.spacingMd)
        .padding(.vertical, theme.metrics.spacingMd)
        .background(theme.colors.surfacePrimary, in: cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
    }
}

private struct AtlasExpandedLoopSheetContent: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    let isFull: Bool
    let onImportGpxTap: () -> Void
    let onCollapseToPeek: () -> Void
    @Binding var draft: AtlasPlannerDraft
    @State private var otherQuests = false

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let ctaShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let title = store.atlasMap.smartLoopSectorTitle ?? store.atlasMap.questTitleLight

        ScrollViewReader { reader in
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
                .id("atlas-planner-top")

                if store.atlasMap.activeSheetTab == .savedRoutes {
                    SavedRoutesListView(
                        store: store,
                        onImportGpxTap: onImportGpxTap,
                        onNavigateRoute: onCollapseToPeek
                    )
                } else if !otherQuests {
                    AtlasOfflineRoutePanel(store: store, draft: $draft)
                    Button("Другие квесты") { otherQuests = true }
                        .frame(minHeight: theme.metrics.touchMin)
                } else {
                    Button("Петля или из A в B") { otherQuests = false }
                        .frame(minHeight: theme.metrics.touchMin)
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
        .onChange(of: store.atlasPreviewSelection) { _ in
            reader.scrollTo("atlas-planner-top", anchor: .top)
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
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let trackShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd + theme.metrics.spacingXs, style: .continuous)

        return VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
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
                            .fontWeight(isSelected ? .semibold : .medium)
                            .foregroundStyle(isSelected ? theme.colors.inkPrimary : theme.colors.inkSecondary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                            .background(
                                isSelected ? theme.colors.surfaceElevated : Color.clear,
                                in: shape
                            )
                            .overlay {
                                if isSelected {
                                    shape
                                        .strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline)
                                }
                            }
                            .shadow(
                                color: isSelected ? theme.colors.inkPrimary.opacity(0.08) : Color.clear,
                                radius: theme.metrics.spacingXs,
                                x: 0,
                                y: sizing.borderStrong * 0.5
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                }
            }
            .padding(theme.metrics.spacingXs)
            .background(theme.colors.surfaceSunken, in: trackShape)
            .overlay(trackShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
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
            let hexCount = store.atlasMap.manualRouteNewHexCount
            let hexPart = " · +\(hexCount) \(TraVerseUiStore.russianHexWord(for: hexCount))"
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

    private static let paletteCards: [(selection: TraVerseVisualThemeSelection, subtitleRu: String, preview: TvTheme)] = [
        (.alabaster, "День", TvTheme.alabasterLight),
        (.alpine, "Топо", TvTheme.alpineLight),
        (.obsidian, "Ночь", TvTheme.obsidianDark),
    ]

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let isAutoSunset = store.visualThemeSelection == .auto

        ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: theme.metrics.spacingLg) {
                HStack {
                    Text("Слои и вид карты")
                        .tvTextStyle(theme.typography.titleScreen)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Spacer()
                    Button(action: onDismiss) {
                        TvIconView(.close, size: theme.metrics.spacingLg, color: theme.colors.inkSecondary, weight: .semibold)
                            .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                            .background(theme.colors.surfaceSunken, in: Circle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Закрыть слои карты")
                }

                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    Text("Стиль карты")
                        .tvTextStyle(theme.typography.sectionTitle)
                        .foregroundStyle(theme.colors.inkPrimary)

                    HStack(spacing: theme.metrics.spacingSm) {
                        ForEach(Self.paletteCards, id: \.selection) { card in
                            paletteCardButton(
                                selection: card.selection,
                                subtitleRu: card.subtitleRu,
                                previewTheme: card.preview,
                                sizing: sizing
                            )
                        }
                    }

                    Toggle(isOn: Binding(
                        get: { isAutoSunset },
                        set: { enabled in
                            TvHaptics.trigger(.selection)
                            withAnimation(TvMotion.resolvedEaseInOut(TvMotion.themeCrossfade, reduceMotion: reduceMotion)) {
                                store.setVisualThemeSelection(enabled ? .auto : .alabaster)
                            }
                        }
                    )) {
                        Text("Авто по заходу солнца")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkPrimary)
                    }
                    .tint(theme.colors.accentPrimary)
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .frame(minHeight: theme.metrics.touchMin)
                    .background(theme.colors.surfacePrimary, in: RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
                            .strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline)
                    )
                }

                VStack(spacing: 0) {
                    layerToggleRow(
                        symbol: "mountain.2",
                        title: "Рельеф и высоты",
                        subtitle: "Светотень и горизонтали",
                        isOn: Binding(
                            get: { store.atlasMap.isReliefMode },
                            set: { store.setReliefModeEnabled($0) }
                        ),
                        sizing: sizing
                    )
                    Rectangle().fill(theme.colors.borderSubtle).frame(height: sizing.hairline).padding(.leading, theme.metrics.touchMin + theme.metrics.spacingMd)
                    layerToggleRow(
                        symbol: "building.2",
                        title: "Объёмные здания",
                        subtitle: nil,
                        isOn: Binding(
                            get: { store.atlasMap.isBuildings3DLayerVisible },
                            set: { store.setBuildings3DLayerVisible($0) }
                        ),
                        sizing: sizing
                    )
                    Rectangle().fill(theme.colors.borderSubtle).frame(height: sizing.hairline).padding(.leading, theme.metrics.touchMin + theme.metrics.spacingMd)
                    layerToggleRow(
                        symbol: "bicycle",
                        title: "Велодорожки",
                        subtitle: nil,
                        isOn: Binding(
                            get: { store.atlasMap.isCyclewaysLayerVisible },
                            set: { store.setCyclewaysLayerVisible($0) }
                        ),
                        sizing: sizing
                    )
                    Rectangle().fill(theme.colors.borderSubtle).frame(height: sizing.hairline).padding(.leading, theme.metrics.touchMin + theme.metrics.spacingMd)
                    layerToggleRow(
                        symbol: "hexagon",
                        title: "Туман войны",
                        subtitle: nil,
                        isOn: Binding(
                            get: { store.atlasMap.isFogOverlayVisible },
                            set: { store.setFogOverlayVisible($0) }
                        ),
                        sizing: sizing
                    )
                }
                .padding(.horizontal, theme.metrics.spacingMd)
                .background(theme.colors.surfacePrimary, in: cardShape)
                .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
            }
            .padding(theme.metrics.spacingLg)
        }
        .background(theme.colors.surfaceCanvas)
        .tvTheme(theme)
    }

    private func layerToggleRow(
        symbol: String,
        title: String,
        subtitle: String?,
        isOn: Binding<Bool>,
        sizing: TraVerseUiLayoutMetrics
    ) -> some View {
        let iconShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd - sizing.borderStrong, style: .continuous)
        return HStack(spacing: theme.metrics.spacingMd) {
            ZStack {
                iconShape.fill(theme.colors.surfaceSunken)
                Image(systemName: symbol)
                    .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                    .foregroundStyle(theme.colors.inkPrimary)
            }
            .frame(width: theme.metrics.spacing2xl, height: theme.metrics.spacing2xl)

            Toggle(isOn: isOn) {
                VStack(alignment: .leading, spacing: sizing.hairline) {
                    Text(title)
                        .tvTextStyle(theme.typography.bodyPrimary)
                        .foregroundStyle(theme.colors.inkPrimary)
                    if let subtitle {
                        Text(subtitle)
                            .tvTextStyle(theme.typography.captionMetric)
                            .foregroundStyle(theme.colors.inkSecondary)
                    }
                }
            }
            .tint(theme.colors.accentPrimary)
        }
        .padding(.vertical, theme.metrics.spacingSm)
        .frame(minHeight: theme.metrics.touchHudSecondary)
    }

    private func paletteCardButton(
        selection: TraVerseVisualThemeSelection,
        subtitleRu: String,
        previewTheme: TvTheme,
        sizing: TraVerseUiLayoutMetrics
    ) -> some View {
        let isSelected = store.visualThemeSelection == selection
            || (store.visualThemeSelection == .auto && store.resolvedVisualPreset == previewTheme.preset)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let swatchShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)

        return Button {
            TvHaptics.trigger(.lightImpact)
            withAnimation(TvMotion.resolvedEaseInOut(TvMotion.themeCrossfade, reduceMotion: reduceMotion)) {
                store.setVisualThemeSelection(selection)
            }
        } label: {
            VStack(spacing: theme.metrics.spacingXs) {
                Canvas { context, size in
                    let w = size.width
                    let h = size.height
                    guard w > 2, h > 2 else { return }
                    context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(previewTheme.mapFog.land.color))
                    context.fill(
                        Path(roundedRect: CGRect(x: w * 0.06, y: h * 0.08, width: w * 0.36, height: h * 0.36), cornerRadius: 5),
                        with: .color(previewTheme.mapFog.park.color)
                    )
                    var river = Path()
                    river.move(to: CGPoint(x: 0, y: h * 0.78))
                    river.addQuadCurve(to: CGPoint(x: w, y: h * 0.44), control: CGPoint(x: w * 0.55, y: h * 0.72))
                    context.stroke(river, with: .color(previewTheme.mapFog.water.color), style: StrokeStyle(lineWidth: 7, lineCap: .round))

                    // Sharp geometric hex frontier corner preview
                    var hex = Path()
                    let cx = w * 0.66
                    let cy = h * 0.52
                    let r = min(w, h) * 0.28
                    for i in 0..<6 {
                        let a = (Double.pi / 3.0) * Double(i) + (Double.pi / 6.0)
                        let pt = CGPoint(x: cx + r * CGFloat(cos(a)), y: cy + r * CGFloat(sin(a)))
                        if i == 0 { hex.move(to: pt) } else { hex.addLine(to: pt) }
                    }
                    hex.closeSubpath()
                    context.stroke(hex, with: .color(previewTheme.mapFog.fogFrontier.color), style: StrokeStyle(lineWidth: 1.8, lineJoin: .miter))

                    var route = Path()
                    route.move(to: CGPoint(x: w * 0.16, y: h * 0.72))
                    route.addQuadCurve(to: CGPoint(x: w * 0.84, y: h * 0.26), control: CGPoint(x: w * 0.46, y: h * 0.24))
                    context.stroke(route, with: .color(previewTheme.colors.accentRouteCasing), style: StrokeStyle(lineWidth: 5.5, lineCap: .round))
                    context.stroke(route, with: .color(previewTheme.colors.accentRoutePrimary), style: StrokeStyle(lineWidth: 3.0, lineCap: .round))
                }
                .frame(height: theme.metrics.touchHudSecondary)
                .clipShape(swatchShape)

                VStack(spacing: 0) {
                    Text(selection.displayNameRu)
                        .tvTextStyle(theme.typography.captionMetric)
                        .fontWeight(.semibold)
                        .foregroundStyle(isSelected ? theme.colors.accentPrimary : theme.colors.inkPrimary)
                        .lineLimit(1)
                    Text(subtitleRu)
                        .tvTextStyle(theme.typography.captionMetric)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .lineLimit(1)
                }
            }
            .padding(theme.metrics.spacingXs + sizing.borderStrong)
            .frame(maxWidth: .infinity)
            .background(theme.colors.surfacePrimary, in: cardShape)
            .overlay(
                cardShape.strokeBorder(
                    isSelected ? theme.colors.accentPrimary : theme.colors.borderSubtle,
                    lineWidth: isSelected ? sizing.borderStrong : sizing.hairline
                )
            )
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(selection.displayNameRu), \(subtitleRu)")
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }
}

// MARK: - Main Atlas Shell View (>= 85% Live MapLibre Canvas)

private struct AtlasHomeShellView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject var store: TraVerseUiStore
    @State private var sheetDetent: TvSheetDetent = .peek
    @State private var plannerDraft = AtlasPlannerDraft()
    @State private var isLayersSheetPresented = false
    @State private var isOfflineSearchPresented = false
    @State private var isGpxImporterPresented = false
    @State private var exportedGpxURL: URL?

    var body: some View {
        let isRouteBuilder = store.atlasMap.isManualRouteBuilderActive
        let statusHint = store.atlasMap.atlasStatusHint
        let is3DActive = store.atlasMap.cameraPitchDeg >= 20.0

        GeometryReader { proxy in
            let sizing = TraVerseUiLayoutMetrics(theme: theme)
            let tabBarBottomOffset: TvDimension = store.showsBottomTabBar
                ? sizing.floatingTabBarHeight + theme.metrics.spacingMd
                : 0
            let effectiveSheetContainerHeight = max(
                (proxy.size.height - tabBarBottomOffset) * (store.hasAtlasPreview ? 0.69 : 1),
                theme.metrics.touchHudPrimary + theme.metrics.touchHudSecondary
            )
            let sheetHeight = TvMapDetentMetrics.height(
                for: sheetDetent,
                containerHeight: Double(effectiveSheetContainerHeight),
                peekMinHeight: Double(theme.metrics.touchHudPrimary + theme.metrics.touchHudSecondary)
            )
            let isFloatingPeekCard = store.showsBottomTabBar && sheetDetent == .peek
            let floatingPeekShape = RoundedRectangle(cornerRadius: sizing.sheetTopRadius, style: .continuous)

            ZStack(alignment: .bottom) {
                TraVerseMapViewportBackdrop(
                    context: store.makeMapViewportContext(for: .atlasCorridor),
                    provider: store.mapViewportProvider,
                    onSelectCoordinate: isRouteBuilder
                        ? { coord in store.handleExactRouteMapTap(at: coord) }
                        : nil
                )
                .ignoresSafeArea()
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
                                fallbackTitle: store.atlasMap.locationTitle,
                                isDegraded: statusHint != nil,
                                degradedHint: statusHint,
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
                    .padding(.top, theme.metrics.spacingXs)
                }

                if !isRouteBuilder && sheetDetent != .full {
                    HStack {
                        Spacer()
                        AtlasThumbZoneControls(
                            trackingMode: store.atlasMap.cameraTrackingMode,
                            is3DActive: is3DActive,
                            isReliefActive: store.atlasMap.isReliefMode,
                            showCompass: store.atlasMap.shouldShowCompassRose,
                            surfacePreference: store.surfaceGlassPreference,
                            overrideReduceTransparency: store.overrideReduceTransparency,
                            onOpenLayers: {
                                TvHaptics.trigger(.lightImpact)
                                isLayersSheetPresented = true
                            },
                            onToggle3D: {
                                TvHaptics.trigger(.selection)
                                store.toggleMap3DPitch()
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
                    .background(
                        GeometryReader { sheetProxy in
                            Color.clear
                                .onAppear {
                                    store.updateMapSheetBottomPadding(Double(sheetProxy.size.height + proxy.safeAreaInsets.bottom))
                                }
                                .onChange(of: sheetProxy.size.height) { newHeight in
                                    store.updateMapSheetBottomPadding(Double(newHeight + proxy.safeAreaInsets.bottom))
                                }
                        }
                    )
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                } else {
                    TvMapDetentSheet(
                        detent: $sheetDetent,
                        containerHeight: effectiveSheetContainerHeight,
                        surfacePreference: store.surfaceGlassPreference,
                        overrideReduceTransparency: store.overrideReduceTransparency,
                        onMapBottomPaddingChange: { pad in
                            guard !store.hasAtlasPreview else { return }
                            let safeBottom = proxy.safeAreaInsets.bottom
                            store.updateMapSheetBottomPadding(Double(pad + tabBarBottomOffset + safeBottom + theme.metrics.spacingXl))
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
                                        store.selectActiveSheetTab(.fogQuests)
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
                                },
                                draft: $plannerDraft
                            )
                        }
                    }
                    .onChange(of: sheetHeight) { height in
                        guard store.hasAtlasPreview else { return }
                        store.updateMapSheetBottomPadding(height + Double(tabBarBottomOffset + proxy.safeAreaInsets.bottom + theme.metrics.spacingXl))
                    }
                    .onChange(of: store.hasAtlasPreview) { active in
                        guard !active else { return }
                        let pad = TvMapDetentMetrics.bottomMapPadding(
                            for: sheetDetent, containerHeight: Double(proxy.size.height - tabBarBottomOffset),
                            peekMinHeight: Double(theme.metrics.touchHudPrimary + theme.metrics.touchHudSecondary)
                        )
                        store.updateMapSheetBottomPadding(pad + Double(tabBarBottomOffset + proxy.safeAreaInsets.bottom + theme.metrics.spacingXl))
                    }
                    .clipShape(floatingPeekShape)
                    .overlay {
                        if isFloatingPeekCard {
                            floatingPeekShape
                                .strokeBorder(theme.colors.surfaceGlassBorder, lineWidth: sizing.hairline)
                        }
                    }
                    .padding(.horizontal, isFloatingPeekCard ? theme.metrics.safeAreaSide : 0)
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
            if args.contains("--qa-open-layers") {
                isLayersSheetPresented = true
            }
            if args.contains("--qa-relief") && !store.atlasMap.isReliefMode {
                store.setReliefModeEnabled(true)
            }
            if args.contains("--qa-3d") && store.atlasMap.cameraPitchDeg < 20.0 {
                store.toggleMap3DPitch()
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
            .presentationDetents([.fraction(0.58), .large])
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
    // Keep the exact offer selected at tap time without storing two catalog entries inline in the View.
    private final class PendingRelease: Sendable {
        let offer: RegionPackUpdateOffer

        init(_ offer: RegionPackUpdateOffer) { self.offer = offer }
    }

    @State private var document: PersonalRouteDocument?
    @State private var savingPersonalRoute = false
    @State private var choosingGpxPurpose = false
    @State private var pendingDeletePack: RegionPackManagerItemSnapshot?
    @State private var pendingRelease: PendingRelease?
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
                            if pack.isHomePack {
                                Text("Домашний регион")
                                    .tvTextStyle(theme.typography.bodySecondary)
                                    .foregroundStyle(theme.colors.inkPrimary)
                            }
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
                        if pack.isActive, let offer = store.releaseOffer, offer.target.entry.packId == pack.packId {
                            TvSecondaryButton(title: offer.title, state: manager.downloadingPackId == nil ? .default : .disabled) {
                                pendingRelease = PendingRelease(offer)
                            }
                        }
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
                        if !pack.isHomePack {
                            TvSecondaryButton(
                                title: "Сделать домашним регионом",
                                state: manager.downloadingPackId == nil ? .default : .disabled
                            ) {
                                store.setManagedHomeRegionPack(packId: pack.packId)
                            }
                            .accessibilityLabel("Сделать домашним регионом: \(pack.displayName)")
                            if !hasPro {
                                Text("На Free домашний регион можно менять раз в 30 дней.")
                                    .tvTextStyle(theme.typography.bodySecondary)
                                    .foregroundStyle(theme.colors.inkSecondary)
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
        .task(id: manager.activePackId) { await store.refreshManagedRelease() }
        .alert(
            pendingRelease?.offer.isRollback == true ? "Вернуть предыдущую карту?" : "Обновить карту?",
            isPresented: Binding(get: { pendingRelease != nil }, set: { if !$0 { pendingRelease = nil } }),
            presenting: pendingRelease?.offer
        ) { offer in
            Button(offer.title) {
                Task {
                    await store.confirmManagedRelease(offer)
                    await store.refreshManagedRelease()
                }
            }
            Button("Отмена", role: .cancel) { pendingRelease = nil }
        } message: { offer in
            Text(offer.isRollback
                 ? "Для региона «\(offer.target.entry.displayName)» будут восстановлены предыдущие данные карты."
                 : "Скачать новые данные для региона «\(offer.target.entry.displayName)»?")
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
