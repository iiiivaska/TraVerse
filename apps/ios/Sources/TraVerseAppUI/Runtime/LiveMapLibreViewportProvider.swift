import Combine
import CoreImage
import MapFogEngine
import os
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
#if canImport(UIKit)
import UIKit
#endif

public enum FogViewportCoveragePolicy {
    public static let overscanSpanMultiplier: Double = 2.0
    public static let submissionPadRatio: Double = 1.0
    public static let lodZoomThreshold: Double = 10.0
    public static let zoomRefreshDelta: Double = 1.25

    public static func normalizedLon(_ lon: Double) -> Double {
        guard lon.isFinite else { return 0.0 }
        if (-180.0...180.0).contains(lon) { return lon }
        let wrapped = ((lon + 180.0).truncatingRemainder(dividingBy: 360.0) + 360.0)
            .truncatingRemainder(dividingBy: 360.0) - 180.0
        return (wrapped == -180.0 && lon > 0.0) ? 180.0 : wrapped
    }

    public static func wrappedLonSpan(minLon: Double, maxLon: Double) -> Double {
        if minLon <= maxLon {
            return max(0.0, maxLon - minLon)
        }
        return max(0.0, (180.0 - minLon) + (maxLon + 180.0))
    }

    // Matches C++20 fog_union.cpp antimeridian longitude test (minLon > maxLon splits into [minLon, 180] U [-180, maxLon]).
    public static func containsLongitude(_ lon: Double, minLon: Double, maxLon: Double) -> Bool {
        if minLon <= maxLon {
            return lon >= minLon && lon <= maxLon
        }
        return lon >= minLon || lon <= maxLon
    }

    // Exact directed-arc containment on S^1: returns true iff arc [minLon, maxLon] is fully inside [inMinLon, inMaxLon].
    public static func containsLongitudeInterval(
        minLon: Double,
        maxLon: Double,
        inMinLon: Double,
        inMaxLon: Double
    ) -> Bool {
        let coveredSpan = wrappedLonSpan(minLon: inMinLon, maxLon: inMaxLon)
        if coveredSpan >= 359.999_999 {
            return true
        }
        let visibleSpan = wrappedLonSpan(minLon: minLon, maxLon: maxLon)
        let eastOffset = ((minLon - inMinLon).truncatingRemainder(dividingBy: 360.0) + 360.0)
            .truncatingRemainder(dividingBy: 360.0)
        return eastOffset + visibleSpan <= coveredSpan + 1e-6
    }

    /// Expands a possibly antimeridian-crossing viewport (`minLon > maxLon`) into a `NativeFogViewportBBox`
    /// without swapping `minLon`/`maxLon` (unlike `GeoBoundingBox.init` which clamps `minLon <= maxLon`).
    public static func expandedViewportBounds(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double
    ) -> NativeFogViewportBBox {
        let loLat = min(minLat, maxLat)
        let hiLat = max(minLat, maxLat)
        let latSpan = max(0.002, hiLat - loLat)
        let lonSpan = max(0.002, wrappedLonSpan(minLon: minLon, maxLon: maxLon))
        let latPad = latSpan * overscanSpanMultiplier
        let lonPad = lonSpan * overscanSpanMultiplier
        let outMinLat = max(-85.0, loLat - latPad)
        let outMaxLat = min(85.0, hiLat + latPad)
        if lonSpan + 2.0 * lonPad >= 360.0 {
            return NativeFogViewportBBox(minLat: outMinLat, maxLat: outMaxLat, minLon: -180.0, maxLon: 180.0)
        }
        return NativeFogViewportBBox(
            minLat: outMinLat,
            maxLat: outMaxLat,
            minLon: normalizedLon(minLon - lonPad),
            maxLon: normalizedLon(maxLon + lonPad)
        )
    }

    public static func expandedBounds(for visible: GeoBoundingBox) -> GeoBoundingBox {
        let expanded = expandedViewportBounds(
            minLat: visible.minLat,
            maxLat: visible.maxLat,
            minLon: visible.minLon,
            maxLon: visible.maxLon
        )
        // GeoBoundingBox enforces minLon <= maxLon in init; when expansion wraps across ±180°,
        // widen longitude to full [-180, 180] instead of letting GeoBoundingBox invert to the complement.
        if expanded.minLon > expanded.maxLon {
            return GeoBoundingBox(minLat: expanded.minLat, maxLat: expanded.maxLat, minLon: -180.0, maxLon: 180.0)
        }
        return GeoBoundingBox(
            minLat: expanded.minLat,
            maxLat: expanded.maxLat,
            minLon: expanded.minLon,
            maxLon: expanded.maxLon
        )
    }

    public static func shouldSubmitDuringGesture(
        visible: GeoBoundingBox,
        zoom: Double,
        coveredBounds: GeoBoundingBox?,
        lastZoom: Double?
    ) -> Bool {
        shouldSubmitDuringGesture(
            visible: NativeFogViewportBBox(
                minLat: visible.minLat,
                maxLat: visible.maxLat,
                minLon: visible.minLon,
                maxLon: visible.maxLon
            ),
            zoom: zoom,
            coveredBounds: coveredBounds.map {
                NativeFogViewportBBox(minLat: $0.minLat, maxLat: $0.maxLat, minLon: $0.minLon, maxLon: $0.maxLon)
            },
            lastZoom: lastZoom
        )
    }

    public static func shouldSubmitDuringGesture(
        visible: NativeFogViewportBBox,
        zoom: Double,
        coveredBounds: NativeFogViewportBBox?,
        lastZoom: Double?
    ) -> Bool {
        guard let coveredBounds, let lastZoom else { return true }
        if (zoom < lodZoomThreshold) != (lastZoom < lodZoomThreshold) {
            return true
        }
        if abs(zoom - lastZoom) >= zoomRefreshDelta {
            return true
        }
        let lonUncovered = !containsLongitudeInterval(
            minLon: visible.minLon,
            maxLon: visible.maxLon,
            inMinLon: coveredBounds.minLon,
            inMaxLon: coveredBounds.maxLon
        )
        return visible.minLat < coveredBounds.minLat
            || visible.maxLat > coveredBounds.maxLat
            || lonUncovered
    }
}

public struct MapOverlaySyncPlan: Equatable, Sendable {
    public let reloadStyle: Bool
    public let syncFog: Bool
    public let syncRoute: Bool
    public let syncPrivacyZone: Bool
    public let syncUserLocation: Bool
    public let syncManualHexes: Bool
    public let syncExactWaypoints: Bool
    public let syncElevationScrub: Bool
    public let syncLiveRideOverlay: Bool
    public let syncDemRelief: Bool

    public var needsAnyOverlaySync: Bool {
        syncFog || syncRoute || syncPrivacyZone || syncUserLocation || syncManualHexes || syncExactWaypoints || syncElevationScrub || syncLiveRideOverlay || syncDemRelief
    }

    public init(
        reloadStyle: Bool,
        syncFog: Bool,
        syncRoute: Bool,
        syncPrivacyZone: Bool,
        syncUserLocation: Bool,
        syncManualHexes: Bool = false,
        syncExactWaypoints: Bool = false,
        syncElevationScrub: Bool = false,
        syncLiveRideOverlay: Bool = false,
        syncDemRelief: Bool = false
    ) {
        self.reloadStyle = reloadStyle
        self.syncFog = syncFog
        self.syncRoute = syncRoute
        self.syncPrivacyZone = syncPrivacyZone
        self.syncUserLocation = syncUserLocation
        self.syncManualHexes = syncManualHexes
        self.syncExactWaypoints = syncExactWaypoints
        self.syncElevationScrub = syncElevationScrub
        self.syncLiveRideOverlay = syncLiveRideOverlay
        self.syncDemRelief = syncDemRelief
    }

    public static let allOverlays = MapOverlaySyncPlan(
        reloadStyle: false,
        syncFog: true,
        syncRoute: true,
        syncPrivacyZone: true,
        syncUserLocation: true,
        syncManualHexes: true,
        syncExactWaypoints: true,
        syncElevationScrub: true,
        syncLiveRideOverlay: true,
        syncDemRelief: true
    )

    // INVARIANT: v2.2 — Contours and DEM Relief toggle dynamically on MLNStyle with 240 ms crossfade
    // without reloading styleJSON; only basemap vector layers (cycleways / 3D buildings) require style reload.
    public static func layersVisibilityChanged(
        previous: TraVerseMapViewportContext,
        current: TraVerseMapViewportContext
    ) -> Bool {
        previous.isCyclewaysVisible != current.isCyclewaysVisible
            || previous.isBuildings3DVisible != current.isBuildings3DVisible
    }

    public static func contoursVisibilityChanged(
        previous: TraVerseMapViewportContext,
        current: TraVerseMapViewportContext
    ) -> Bool {
        previous.isContoursVisible != current.isContoursVisible
    }

    public static func compute(
        themeModeChanged: Bool,
        reliefModeChanged: Bool,
        providerChanged: Bool,
        basemapChanged: Bool,
        fogVisibilityChanged: Bool,
        revisionChanged: Bool,
        styleChanged: Bool,
        privacyZoneMaskedChanged: Bool,
        privacyPreviewChanged: Bool,
        privacyRadiusChanged: Bool,
        userLocationChanged: Bool,
        locationAuthorizedChanged: Bool,
        manualHexRevisionChanged: Bool = false,
        themePresetChanged: Bool = false,
        layersVisibilityChanged: Bool = false,
        exactWaypointsRevisionChanged: Bool = false,
        elevationScrubRevisionChanged: Bool = false,
        liveOverlayRevisionChanged: Bool = false,
        demReliefChanged: Bool = false,
        contoursVisibilityChanged: Bool = false
    ) -> MapOverlaySyncPlan {
        let reloadStyle = themePresetChanged || themeModeChanged || layersVisibilityChanged || providerChanged || basemapChanged
        if reloadStyle {
            return MapOverlaySyncPlan(
                reloadStyle: true,
                syncFog: false,
                syncRoute: false,
                syncPrivacyZone: false,
                syncUserLocation: false,
                syncManualHexes: false,
                syncExactWaypoints: false,
                syncElevationScrub: false,
                syncLiveRideOverlay: false,
                syncDemRelief: false
            )
        }
        let syncFog = fogVisibilityChanged || revisionChanged || styleChanged || privacyZoneMaskedChanged
        let syncRoute = revisionChanged || styleChanged || privacyZoneMaskedChanged
        let syncPrivacyZone = styleChanged || privacyPreviewChanged || privacyRadiusChanged
        let syncUserLocation = styleChanged || userLocationChanged || locationAuthorizedChanged || privacyZoneMaskedChanged
        let syncManualHexes = styleChanged || manualHexRevisionChanged
        let syncExactWaypoints = styleChanged || exactWaypointsRevisionChanged
        let syncElevationScrub = styleChanged || elevationScrubRevisionChanged
        let syncLiveRideOverlay = styleChanged || liveOverlayRevisionChanged || privacyZoneMaskedChanged
        let syncDemRelief = reliefModeChanged || demReliefChanged || contoursVisibilityChanged
        return MapOverlaySyncPlan(
            reloadStyle: false,
            syncFog: syncFog,
            syncRoute: syncRoute,
            syncPrivacyZone: syncPrivacyZone,
            syncUserLocation: syncUserLocation,
            syncManualHexes: syncManualHexes,
            syncExactWaypoints: syncExactWaypoints,
            syncElevationScrub: syncElevationScrub,
            syncLiveRideOverlay: syncLiveRideOverlay,
            syncDemRelief: syncDemRelief
        )
    }
}

public enum FogLayerZOrderPolicy {
    public static let buildings3DLayerId = "buildings-3d"
    public static let placeCityLayerId = "place-city"

    public static let groundedBelowBuildings3DLayerIds: Set<String> = [
        "manual-hex-fill",
        "manual-hex-stroke",
        "route-casing",
        "route",
        "live-ride-track-casing",
        "live-ride-track",
        "fog-union-hex-facets",
        "ride-detail-casing",
        "ride-detail-line",
        "ride-detail-motorized",
        "timelapse-track-casing",
        "timelapse-track-line",
    ]

    public static let aboveFogLayerIds: Set<String> = [
        Cartography35DemReliefCache.contoursLabelLayerId,
        "place-neighbourhood",
        "place-suburb",
        "place-city",
        "privacy-zone-fill",
        "privacy-zone-stroke",
        "privacy-zone-center",
        "route-casing-hud-top",
        "route-stroke-xray",
        "live-ride-track-casing-hud-top",
        "live-ride-track-xray",
        "ride-detail-casing-hud-top",
        "ride-detail-line-xray",
        "ride-detail-motorized-xray",
        "timelapse-track-casing-hud-top",
        "timelapse-track-xray",
        "manual-hex-pins",
        "exact-waypoint-pins",
        "elevation-scrub-marker",
        "elevation-scrub-cursor",
        "ride-detail-scrub-marker",
        "user-location-halo",
        "user-location-dot",
        "user-location-directional-puck",
    ]

    public static let abovePrivacyZoneLayerIds: Set<String> = [
        "route-casing-hud-top",
        "route-stroke-xray",
        "live-ride-track-casing-hud-top",
        "live-ride-track-xray",
        "ride-detail-casing-hud-top",
        "ride-detail-line-xray",
        "ride-detail-motorized-xray",
        "timelapse-track-casing-hud-top",
        "timelapse-track-xray",
        "elevation-scrub-marker",
        "elevation-scrub-cursor",
        "ride-detail-scrub-marker",
        "manual-hex-pins",
        "exact-waypoint-pins",
        "user-location-halo",
        "user-location-dot",
        "user-location-directional-puck",
    ]

    public static let aboveXrayRouteLayerIds: Set<String> = [
        "elevation-scrub-marker",
        "elevation-scrub-cursor",
        "ride-detail-scrub-marker",
        "manual-hex-pins",
        "exact-waypoint-pins",
        "user-location-halo",
        "user-location-dot",
        "user-location-directional-puck",
    ]

    public static func lowestAnchorLayerId(in existingLayerIds: [String]) -> String? {
        existingLayerIds.first(where: { aboveFogLayerIds.contains($0) })
    }

    public static func lowestGroundedAnchorLayerId(
        in existingLayerIds: [String],
        before preferredIds: [String] = []
    ) -> String? {
        let candidates = Set(preferredIds + [buildings3DLayerId])
        if let grounded = existingLayerIds.first(where: { candidates.contains($0) }) {
            return grounded
        }
        return lowestAnchorLayerId(in: existingLayerIds)
    }

    public static func lowestPrivacyZoneUpperAnchorLayerId(in existingLayerIds: [String]) -> String? {
        existingLayerIds.first(where: { abovePrivacyZoneLayerIds.contains($0) })
    }

    public static func lowestXrayRouteUpperAnchorLayerId(
        in existingLayerIds: [String],
        before extraIds: [String] = []
    ) -> String? {
        let candidates = aboveXrayRouteLayerIds.union(extraIds)
        return existingLayerIds.first(where: { candidates.contains($0) })
    }
}

enum PostcardRouteMask {
    static let strokeWidth = 4.5
    static let casingWidth = 7.5

    static func segments(
        _ points: [RedactedGeoPoint], zones: [NativeCircle], trim: Double, zoom: Double
    ) -> [[RedactedGeoPoint]]? {
        guard !zones.isEmpty else { return points.count >= 2 ? [points] : [] }
        guard (0...22).contains(zoom),
              (LiveMapLibreViewportProvider.minPerExportTrimMeters...LiveMapLibreViewportProvider.maxPerExportTrimMeters).contains(trim),
              points.allSatisfy({ abs($0.latDeg) <= 85.051129 && abs($0.lonDeg) <= 180 }) else { return nil }

        // A round cap extends beyond the clipped centreline. Reserve two more points for tile rounding and image filtering.
        let padding = (max(strokeWidth, casingWidth) / 2 + 2) * 2 * Double.pi / (512 * exp2(zoom))
        func mercator(_ lat: Double) -> Double { asinh(tan(lat * .pi / 180)) }
        func wrapped(_ angle: Double) -> Double { angle.remainder(dividingBy: 2 * .pi) }
        var masks: [(x: Double, y: Double, radius: Double)] = []
        for zone in zones {
            let angle = (zone.radiusMeters + trim) / 6_371_000
            let poleward = abs(zone.lat) * .pi / 180 + angle
            guard abs(zone.lon) <= 180, zone.radiusMeters > 0, poleward < .pi / 2 else { return nil }
            // Bound the Mercator scale over the entire protected disk, including its poleward edge.
            masks.append((zone.lon * .pi / 180, mercator(zone.lat), angle / cos(poleward) + padding))
        }
        let projected = points.map { (x: $0.lonDeg * .pi / 180, y: mercator($0.latDeg)) }
        return LiveMapLibreViewportProvider.splitRoute(points, masks: masks) { i, mask in
            let a = projected[i], b = projected[i + 1]
            let dx = wrapped(b.x - a.x)
            let x = wrapped(a.x + dx / 2 - mask.x) - dx / 2
            let scale = 6_371_000.0
            return LiveMapLibreViewportProvider.clippedParameterRange(
                ax: x * scale, ay: (a.y - mask.y) * scale,
                bx: (x + dx) * scale, by: (b.y - mask.y) * scale, radius: mask.radius * scale
            )
        } interpolate: { i, t in
            let a = projected[i], b = projected[i + 1]
            return RedactedGeoPoint(
                latDeg: atan(sinh(a.y + t * (b.y - a.y))) * 180 / .pi,
                lonDeg: wrapped(a.x + t * wrapped(b.x - a.x)) * 180 / .pi
            )
        }
    }
}

public enum RouteLineLayerPolicy {
    public static let routeCasingLayerId = "route-casing"
    public static let routeLayerId = "route"
    public static let routeCasingHudTopLayerId = "route-casing-hud-top"
    public static let routeXrayLayerId = "route-stroke-xray"
    public static let liveTrackCasingLayerId = "live-ride-track-casing"
    public static let liveTrackLayerId = "live-ride-track"
    public static let liveTrackCasingHudTopLayerId = "live-ride-track-casing-hud-top"
    public static let liveTrackXrayLayerId = "live-ride-track-xray"
    public static let routeUsesDashPattern = false
    public static let routeWidthMinPt: Double = 5.0
    public static let routeWidthMaxPt: Double = 6.5
    public static let routeCasingWidthMinPt: Double = 9.0
    public static let routeCasingWidthMaxPt: Double = 12.0

    public static func xrayOpacity(for theme: TvTheme) -> Double {
        if theme.mode == .sunlightHud { return 1.0 }
        let isDark = theme.mode == .atlasDark || theme.isDarkAppearance
        let base = min(max(theme.mapFog.routeXrayOpacity, 0.0), 1.0)
        return isDark ? max(base, 0.42) : base
    }

    public static func showsHudTopCasing(for theme: TvTheme) -> Bool {
        theme.mode == .sunlightHud
    }
}

public enum VectorFogLayerPolicy {
    public static let fogFillSourceId = "vector-fog-fill-source"
    public static let fogFillLayerId = "fog-veil-base"
    public static let legacyFogFillLayerId = "vector-fog-fill"
    static let deckSourceId = "fog-cloud-clearance-bands"
    public static let fogCloudMacroLayerId = "fog-cloud-macro"
    public static let fogCloudCrownLayerId = "fog-cloud-crown"
    public static let fogCloudMicroLayerId = "fog-cloud-micro"
    public static let fogFrontierMistOuterLayerId = "fog-frontier-mist-outer"
    public static let fogHexFacetSourceId = "vector-fog-hex-facets-source"
    public static let fogHexFacetLayerId = "fog-union-hex-facets"
    public static let legacyFogHexFacetLayerId = "vector-fog-hex-facets"
    public static let fogFrontierSourceId = "vector-fog-frontier-source"
    public static let fogFrontierHaloLayerId = "fog-union-frontier-halo"
    public static let legacyFogFrontierHaloLayerId = "vector-fog-frontier-halo"
    public static let fogFrontierStrokeLayerId = "fog-union-frontier"
    public static let legacyFogFrontierStrokeLayerId = "vector-fog-frontier-stroke"
    public static let frontierLineJoin: String = "miter"
    public static let frontierLineCap: String = "butt"
    public static let frontierMiterLimit: Double = 2.05
    public static let chaikinIterations: Int = 0
    public static let hexCircumradiusMeters: Double = 78.0
    public static let hexFacetStrokeWidthMinPt: Double = 0.38
    public static let hexFacetStrokeWidthMaxPt: Double = 0.50
    public static let hexFacetStrokeWidthPt: Double = 0.42
    public static let hexFacetFadeStartZoom: Double = 12.2
    public static let hexFacetOpacity: Double = 0.075
    public static let frontierStrokeWidthMinPt: Double = 0.70
    public static let frontierStrokeWidthMaxPt: Double = 1.40
    public static let frontierStrokeWidthPt: Double = 1.10
    public static let frontierHaloWidthMinPt: Double = 2.0
    public static let frontierHaloWidthMaxPt: Double = 5.2
    public static let frontierHaloWidthPt: Double = 3.6
    public static let frontierHaloBlurPt: Double = 3.0
    public static let frontierHaloMaxOpacity: Double = 0.24
    // INVARIANT: Keep fill-translate strictly [0, 0]; MapLibre fillTranslation shifts polygon mask geometry (revealedHoles), while C++20 fog_cloud_pattern.cpp already phase-decorrelates micro wisps on T^2.
    public static let cloudMicroTranslateX: Double = 0.0
    public static let cloudMicroTranslateY: Double = 0.0
    public static let frontierMistOuterWidthMinPt: Double = 8.0
    public static let frontierMistOuterWidthMaxPt: Double = 16.0
    public static let frontierMistOuterBlurMinPt: Double = 6.0
    public static let frontierMistOuterBlurMaxPt: Double = 12.0
    public static let frontierMistOuterOffsetMinPt: Double = 3.0
    public static let frontierMistOuterOffsetMaxPt: Double = 6.0
    public static let revealUnionRadiusMeters: Double = 92.0
    public static let sparseGridStepMeters: Double = 42.0
    public static let simplifyToleranceMeters: Double = 2.5

    public static func fogFillOpacity(for theme: TvTheme) -> Double {
        min(max(theme.mapFog.fogFill.alpha, 0.0), 1.0)
    }

    public static func frontierStrokeOpacity(for theme: TvTheme) -> Double {
        min(max(theme.mapFog.frontierStroke.alpha, 0.0), 1.0)
    }

    public static func frontierHaloOpacity(for theme: TvTheme) -> Double {
        guard theme.mode != .sunlightHud else { return 0.0 }
        return min(max(theme.mapFog.fogFrontierBloom.alpha, 0.0), frontierHaloMaxOpacity)
    }

    public static func frontierMiterLimit(for theme: TvTheme) -> Double {
        max(1.5, theme.mapFog.frontierMiterLimit)
    }

    public static func frontierWidthStops(for theme: TvTheme) -> [Int: Double] {
        let m = theme.mapFog
        return [
            10: m.frontierWidthZ10,
            12: m.frontierWidthZ12,
            14: m.frontierWidthZ14,
            15: m.frontierWidthZ15,
            17: m.frontierWidthZ17,
        ]
    }

    public static func hexFacetOpacity(for theme: TvTheme) -> Double {
        guard theme.mode != .sunlightHud else { return 0.0 }
        return min(max(theme.mapFog.hexFacetOpacity, 0.0), 0.25)
    }

    public static func hexFacetWidthMin(for theme: TvTheme) -> Double {
        max(0.2, theme.mapFog.hexFacetWidthMin)
    }

    public static func hexFacetWidthMax(for theme: TvTheme) -> Double {
        max(hexFacetWidthMin(for: theme), theme.mapFog.hexFacetWidthMax)
    }

    public static func hexFacetMinZoom(for theme: TvTheme) -> Double {
        max(hexFacetFadeStartZoom + 0.1, theme.mapFog.hexFacetMinZoom)
    }

    public static func cloudMacroOpacity(for theme: TvTheme) -> Double {
        guard theme.mode != .sunlightHud else { return 0.0 }
        return min(max(theme.mapFog.fogCloudMacro.alpha, 0.0), 1.0)
    }

    public static func cloudCrownOpacity(
        for theme: TvTheme,
        tuning: Cartography35CloudTuning? = nil
    ) -> Double {
        guard theme.mode != .sunlightHud else { return 0.0 }
        let resolved = tuning ?? Cartography35CloudTuning.resolve(for: theme)
        guard resolved.parallaxLayers >= 3 else { return 0.0 }
        return min(max(resolved.crownOpacity, 0.0), 1.0)
    }

    public static func cloudMicroMaxOpacity(for theme: TvTheme) -> Double {
        guard theme.mode != .sunlightHud else { return 0.0 }
        return min(max(theme.mapFog.fogCloudWisp.alpha, 0.0), 1.0)
    }

    public static func usesGroundShadowPattern(
        for theme: TvTheme,
        tuning: Cartography35CloudTuning? = nil
    ) -> Bool {
        guard theme.mode != .sunlightHud else { return false }
        let resolved = tuning ?? Cartography35CloudTuning.resolve(for: theme)
        return resolved.parallaxLayers >= 2
    }

    public static func frontierMistOuterOpacity(for theme: TvTheme) -> Double {
        guard theme.mode != .sunlightHud else { return 0.0 }
        return min(max(theme.mapFog.fogCloudRim.alpha, 0.0), 0.5)
    }
}

public struct FogUnionGeometry: Sendable, Equatable {
    public let revealedHoles: [[RedactedGeoPoint]]
    public let enclosedFogIslands: [[RedactedGeoPoint]]
    public let frontierRings: [[RedactedGeoPoint]]
    public let internalFacetSegments: [[RedactedGeoPoint]]
    public let gridStepMeters: Double

    public init(
        revealedHoles: [[RedactedGeoPoint]],
        enclosedFogIslands: [[RedactedGeoPoint]],
        frontierRings: [[RedactedGeoPoint]],
        internalFacetSegments: [[RedactedGeoPoint]] = [],
        gridStepMeters: Double = VectorFogLayerPolicy.sparseGridStepMeters
    ) {
        self.revealedHoles = revealedHoles
        self.enclosedFogIslands = enclosedFogIslands
        self.frontierRings = frontierRings
        self.internalFacetSegments = internalFacetSegments
        self.gridStepMeters = gridStepMeters
    }

    fileprivate func protectingFrontier(against zones: [NativeCircle], zoom: Double) -> Self {
        guard !zones.isEmpty, !frontierRings.isEmpty else { return self }
        // MapLibre draws the outer rim beyond the polygon, in screen points.
        let t = min(1, max(0, (zoom - 10) / 5))
        let reach = (1 + t) * (VectorFogLayerPolicy.frontierMistOuterOffsetMinPt
            + VectorFogLayerPolicy.frontierMistOuterWidthMinPt / 2 + VectorFogLayerPolicy.frontierMistOuterBlurMinPt)
        let expanded = zones.map { zone in
            let metersPerPoint = 40_075_017 * cos(zone.lat * .pi / 180) / (512 * exp2(zoom))
            return NativeCircle(lat: zone.lat, lon: zone.lon, radiusMeters: zone.radiusMeters + reach * metersPerPoint)
        }
        let protectedRings = frontierRings.flatMap { ring -> [[RedactedGeoPoint]] in
            guard FogUnionContourBuilder.mayOverlap(ring, zones: expanded) else { return [ring] }
            var parts: [[RedactedGeoPoint]] = []
            var part: [RedactedGeoPoint] = []
            for (a, b) in zip(ring, ring.dropFirst()) {
                if FogUnionContourBuilder.mayOverlap([a, b], zones: expanded) {
                    if part.count >= 2 { parts.append(part) }
                    part = []
                } else {
                    if part.isEmpty { part.append(a) }
                    part.append(b)
                }
            }
            if part.count >= 2 { parts.append(part) }
            return parts
        }
        return Self(
            revealedHoles: revealedHoles, enclosedFogIslands: enclosedFogIslands,
            frontierRings: protectedRings, internalFacetSegments: internalFacetSegments, gridStepMeters: gridStepMeters
        )
    }

    public static let empty = FogUnionGeometry(revealedHoles: [], enclosedFogIslands: [], frontierRings: [], internalFacetSegments: [])
}

// INVARIANT: Razor-sharp geometric H3 v4 hexagon union built strictly from real cellToBoundary vertices (0 Chaikin iterations, 0 synthetic re-quantization, 0 floating anchor).
public enum FogUnionContourBuilder {
    private struct WeldBucket: Hashable {
        let latBin: Int
        let lonBin: Int
    }

    private struct DirectedEdge: Hashable {
        let from: Int
        let to: Int
    }

    private static let weldCellDeg: Double = 2.0e-6
    private static let weldToleranceDeg: Double = 1.2e-6
    private static let lonBinCount: Int = 180_000_000
    private static let maxInternalFacetEdges: Int = 2_400

    // A parent centroid or a snapped LOD stamp can cover a zone even when every input center is outside.
    fileprivate static func mayOverlap(_ ring: [RedactedGeoPoint], zones: [NativeCircle]) -> Bool {
        guard !zones.isEmpty, let first = ring.first else { return false }
        var south = first.latDeg, north = first.latDeg
        var west = first.lonDeg, east = first.lonDeg
        var lon = west
        for point in ring.dropFirst() {
            lon += wrapDeltaLon(point.lonDeg - lon)
            west = min(west, lon)
            east = max(east, lon)
            south = min(south, point.latDeg)
            north = max(north, point.latDeg)
        }
        let angularScale = Double.pi / 360
        let minCos = cos(max(abs(south), abs(north)) * 2 * angularScale)
        return zones.contains { zone in
            let dLat = max(0, south - zone.lat, zone.lat - north)
            let midLon = (west + east) / 2
            let dLon = max(0, abs(wrapDeltaLon(zone.lon - midLon)) - (east - west) / 2)
            // Lower bound on the haversine distance to the entire Mercator polygon, including edges.
            let y = sin(dLat * angularScale)
            let x = sin(dLon * angularScale)
            let limit = sin(min(.pi / 2, (zone.radiusMeters + 1) / (2 * 6_371_000)))
            return y * y + x * x * minCos * cos(zone.lat * 2 * angularScale) <= limit * limit
        }
    }

    public static func build(
        cells: [FogCellInput],
        excluding zones: [NativeCircle] = [],
        revealRadiusMeters: Double = VectorFogLayerPolicy.revealUnionRadiusMeters,
        gridStepMeters: Double = VectorFogLayerPolicy.sparseGridStepMeters,
        simplifyToleranceMeters: Double = VectorFogLayerPolicy.simplifyToleranceMeters
    ) -> FogUnionGeometry {
        _ = revealRadiusMeters
        _ = simplifyToleranceMeters
        guard !cells.isEmpty else { return .empty }
        let hexRadius = VectorFogLayerPolicy.hexCircumradiusMeters
        let step = min(max(12.0, gridStepMeters), hexRadius * 0.55)

        var uniqueCells = Set<UInt64>()
        uniqueCells.reserveCapacity(cells.count)
        for cell in cells {
            if H3CellGeometry.isValidCell(cell.cellId) {
                uniqueCells.insert(cell.cellId)
            } else if cell.centerLat.isFinite && cell.centerLon.isFinite
                && (-85.0...85.0).contains(cell.centerLat)
                && (-180.0...180.0).contains(cell.centerLon),
                let resolved = H3CellGeometry.latLngToCell(
                    lat: cell.centerLat,
                    lon: cell.centerLon,
                    resolution: 10
                ) {
                uniqueCells.insert(resolved)
            }
        }
        guard !uniqueCells.isEmpty else { return .empty }

        let orderedCells = uniqueCells.sorted()
        var vertices: [RedactedGeoPoint] = []
        vertices.reserveCapacity(orderedCells.count * 4)
        var weldBuckets: [WeldBucket: [Int]] = [:]
        weldBuckets.reserveCapacity(orderedCells.count * 4)

        @inline(__always)
        func weldVertex(lat: Double, lon rawLon: Double) -> Int {
            let lon = normalizeLon(rawLon)
            let latBin = Int(floor((lat + 90.0) / weldCellDeg))
            let rawLonBin = Int(floor((lon + 180.0) / weldCellDeg))
            let lonBin = ((rawLonBin % lonBinCount) + lonBinCount) % lonBinCount

            for dLat in -1...1 {
                let nbLat = latBin + dLat
                for dLon in -1...1 {
                    let nbLon = (lonBin + dLon + lonBinCount) % lonBinCount
                    guard let candidates = weldBuckets[WeldBucket(latBin: nbLat, lonBin: nbLon)] else { continue }
                    for idx in candidates {
                        let existing = vertices[idx]
                        if abs(existing.latDeg - lat) <= weldToleranceDeg
                            && abs(wrapDeltaLon(existing.lonDeg - lon)) <= weldToleranceDeg {
                            return idx
                        }
                    }
                }
            }

            let newId = vertices.count
            vertices.append(RedactedGeoPoint(latDeg: lat, lonDeg: lon))
            weldBuckets[WeldBucket(latBin: latBin, lonBin: lonBin), default: []].append(newId)
            return newId
        }

        var boundaryEdges = Set<DirectedEdge>()
        boundaryEdges.reserveCapacity(orderedCells.count * 6)
        var internalFacets: [[RedactedGeoPoint]] = []
        internalFacets.reserveCapacity(min(maxInternalFacetEdges, orderedCells.count * 2))

        for cellId in orderedCells {
            guard var ring = H3CellGeometry.cellToBoundary(cellId), ring.count >= 3 else { continue }
            guard !mayOverlap(ring, zones: zones) else { continue }
            if unwrappedSignedAreaTwice(ring) < 0.0 {
                ring.reverse()
            }

            var vIds: [Int] = []
            vIds.reserveCapacity(ring.count)
            for pt in ring {
                guard pt.latDeg.isFinite && pt.lonDeg.isFinite else { continue }
                let vid = weldVertex(lat: pt.latDeg, lon: pt.lonDeg)
                if vIds.last != vid {
                    vIds.append(vid)
                }
            }
            if vIds.count >= 2, vIds.first == vIds.last {
                vIds.removeLast()
            }
            guard vIds.count >= 3 else { continue }

            for i in 0..<vIds.count {
                let u = vIds[i]
                let v = vIds[(i + 1) % vIds.count]
                guard u != v else { continue }
                let reverse = DirectedEdge(from: v, to: u)
                if boundaryEdges.remove(reverse) != nil {
                    if internalFacets.count < maxInternalFacetEdges {
                        let a = vertices[u]
                        let bRaw = vertices[v]
                        let b = RedactedGeoPoint(latDeg: bRaw.latDeg, lonDeg: a.lonDeg + wrapDeltaLon(bRaw.lonDeg - a.lonDeg))
                        internalFacets.append([a, b])
                    }
                } else {
                    boundaryEdges.insert(DirectedEdge(from: u, to: v))
                }
            }
        }

        guard !boundaryEdges.isEmpty else { return .empty }

        var outgoing: [Int: [Int]] = [:]
        outgoing.reserveCapacity(boundaryEdges.count)
        for edge in boundaryEdges {
            outgoing[edge.from, default: []].append(edge.to)
        }
        for key in outgoing.keys {
            if let list = outgoing[key], list.count > 1 {
                outgoing[key] = list.sorted()
            }
        }

        let sortedStarts = outgoing.keys.sorted()
        var revealedHoles: [[RedactedGeoPoint]] = []
        var enclosedFogIslands: [[RedactedGeoPoint]] = []
        var frontierRings: [[RedactedGeoPoint]] = []
        let maxLoopSafety = max(24_000, boundaryEdges.count + 4)

        for startCandidate in sortedStarts {
            while var targets = outgoing[startCandidate], !targets.isEmpty {
                let firstNext = targets.removeFirst()
                if targets.isEmpty {
                    outgoing.removeValue(forKey: startCandidate)
                } else {
                    outgoing[startCandidate] = targets
                }

                var loopIds: [Int] = [startCandidate]
                var prev = startCandidate
                var current = firstNext
                var safety = 0

                while current != startCandidate && safety < maxLoopSafety {
                    safety += 1
                    loopIds.append(current)
                    guard var nextTargets = outgoing[current], !nextTargets.isEmpty else { break }
                    let chosenIdx: Int
                    if nextTargets.count == 1 {
                        chosenIdx = 0
                    } else {
                        chosenIdx = chooseSharpestLeftTurnIndex(
                            prev: vertices[prev],
                            curr: vertices[current],
                            candidates: nextTargets.map { vertices[$0] }
                        )
                    }
                    let next = nextTargets.remove(at: chosenIdx)
                    if nextTargets.isEmpty {
                        outgoing.removeValue(forKey: current)
                    } else {
                        outgoing[current] = nextTargets
                    }
                    prev = current
                    current = next
                }

                guard current == startCandidate, loopIds.count >= 3 else { continue }

                let unwrapped = unwrapLoopCoordinates(loopIds.map { vertices[$0] })
                let areaTwice = unwrappedSignedAreaTwice(unwrapped)
                var closed = unwrapped
                if let first = closed.first {
                    closed.append(first)
                }

                if areaTwice >= 0.0 {
                    revealedHoles.append(closed)
                } else {
                    enclosedFogIslands.append(closed)
                }
                frontierRings.append(closed)
            }
        }

        return FogUnionGeometry(
            revealedHoles: revealedHoles,
            enclosedFogIslands: enclosedFogIslands,
            frontierRings: frontierRings,
            internalFacetSegments: internalFacets,
            gridStepMeters: step
        )
    }

    @inline(__always)
    private static func normalizeLon(_ lon: Double) -> Double {
        var x = lon.truncatingRemainder(dividingBy: 360.0)
        if x <= -180.0 { x += 360.0 }
        if x > 180.0 { x -= 360.0 }
        return x
    }

    @inline(__always)
    private static func wrapDeltaLon(_ delta: Double) -> Double {
        var d = delta.truncatingRemainder(dividingBy: 360.0)
        if d > 180.0 { d -= 360.0 }
        if d <= -180.0 { d += 360.0 }
        return d
    }

    private static func unwrapLoopCoordinates(_ raw: [RedactedGeoPoint]) -> [RedactedGeoPoint] {
        guard let first = raw.first else { return [] }
        var result: [RedactedGeoPoint] = [first]
        result.reserveCapacity(raw.count)
        var prevLon = first.lonDeg
        for i in 1..<raw.count {
            let pt = raw[i]
            let nextLon = prevLon + wrapDeltaLon(pt.lonDeg - prevLon)
            result.append(RedactedGeoPoint(latDeg: pt.latDeg, lonDeg: nextLon))
            prevLon = nextLon
        }
        return result
    }

    private static func unwrappedSignedAreaTwice(_ ring: [RedactedGeoPoint]) -> Double {
        guard ring.count >= 3 else { return 0.0 }
        let unwrapped = unwrapLoopCoordinates(ring)
        var sum = 0.0
        for i in 0..<unwrapped.count {
            let a = unwrapped[i]
            let b = unwrapped[(i + 1) % unwrapped.count]
            sum += a.lonDeg * b.latDeg - b.lonDeg * a.latDeg
        }
        return sum
    }

    private static func chooseSharpestLeftTurnIndex(
        prev: RedactedGeoPoint,
        curr: RedactedGeoPoint,
        candidates: [RedactedGeoPoint]
    ) -> Int {
        let cosLat = max(0.15, cos(curr.latDeg * .pi / 180.0))
        let inX = wrapDeltaLon(curr.lonDeg - prev.lonDeg) * cosLat
        let inY = curr.latDeg - prev.latDeg
        let inAngle = atan2(inY, inX)
        var bestIdx = 0
        var bestTurn = -Double.infinity
        for (idx, cand) in candidates.enumerated() {
            let outX = wrapDeltaLon(cand.lonDeg - curr.lonDeg) * cosLat
            let outY = cand.latDeg - curr.latDeg
            var turn = atan2(outY, outX) - inAngle
            while turn <= -.pi { turn += 2.0 * .pi }
            while turn > .pi { turn -= 2.0 * .pi }
            if turn > bestTurn {
                bestTurn = turn
                bestIdx = idx
            }
        }
        return bestIdx
    }

    /// Ray-casting point-in-polygon check (excluding any enclosed fog islands) for verification & tests.
    public static func contains(_ point: RedactedGeoPoint, in geometry: FogUnionGeometry) -> Bool {
        var insideAnyHole = false
        for ring in geometry.revealedHoles where pointInRing(point, ring: ring) {
            insideAnyHole = true
            break
        }
        guard insideAnyHole else { return false }
        for island in geometry.enclosedFogIslands where pointInRing(point, ring: island) {
            return false
        }
        return true
    }

    private static func pointInRing(_ p: RedactedGeoPoint, ring: [RedactedGeoPoint]) -> Bool {
        guard ring.count >= 3, let first = ring.first else { return false }
        let px = first.lonDeg + wrapDeltaLon(p.lonDeg - first.lonDeg)
        let py = p.latDeg
        var inside = false
        var j = ring.count - 1
        for i in 0..<ring.count {
            let yi = ring[i].latDeg
            let xi = ring[i].lonDeg
            let yj = ring[j].latDeg
            let xj = ring[j].lonDeg
            let intersects = ((yi > py) != (yj > py))
                && (px < (xj - xi) * (py - yi) / ((yj - yi) == 0 ? 1e-12 : (yj - yi)) + xi)
            if intersects { inside.toggle() }
            j = i
        }
        return inside
    }
}

// INVARIANT: v2.2 C++20 Sharp-Hex Fog Union Runner — always enforces TV_FOG_UNION_STYLE_SHARP_HEX (CHAIKIN = 0),
// zero per-frame H3 FFI calls, reusable NativeFogUnionSession arena, and overscan + 450 m viewport windowing.
public final class SharpHexNativeFogUnionRunner: @unchecked Sendable {
    public static let streetExactPolygonThresholdCount: Int = 2_500
    public static let streetDetailMinZoom: Double = 11.0
    public static let guardBandMeters: Double = 450.0

    private let lock = NSLock()
    private weak var boundBridgeObject: AnyObject?
    private var session: NativeFogUnionSession?
    private var syncedCellsSignature: UInt64 = 0
    private var syncedPrivacySignature: UInt64 = 0

    public init() {}

    deinit {
        close()
    }

    public func close() {
        lock.lock()
        let existing = session
        session = nil
        boundBridgeObject = nil
        syncedCellsSignature = 0
        syncedPrivacySignature = 0
        lock.unlock()
        existing?.close()
    }

    public static func convertNativeResult(_ result: NativeFogUnionResult) -> FogUnionGeometry {
        var holes: [[RedactedGeoPoint]] = []
        var islands: [[RedactedGeoPoint]] = []
        var frontiers: [[RedactedGeoPoint]] = []
        holes.reserveCapacity(result.rings.count)
        frontiers.reserveCapacity(result.rings.count)

        for idx in 0..<result.rings.count {
            let rawRing = result.rings[idx]
            guard rawRing.count >= 4 else { continue }
            let pts = rawRing.map { RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon) }
            let kind = idx < result.ringKinds.count ? result.ringKinds[idx] : .revealedHole
            switch kind {
            case .revealedHole:
                holes.append(pts)
            case .enclosedFogIsland:
                islands.append(pts)
            }
            frontiers.append(pts)
        }

        let facets: [[RedactedGeoPoint]] = result.interiorFacets.map { seg in
            [
                RedactedGeoPoint(latDeg: seg.latA, lonDeg: seg.lonA),
                RedactedGeoPoint(latDeg: seg.latB, lonDeg: seg.lonB),
            ]
        }

        return FogUnionGeometry(
            revealedHoles: holes,
            enclosedFogIslands: islands,
            frontierRings: frontiers,
            internalFacetSegments: facets
        )
    }

    public static func expandedViewportWithGuardBand(
        _ visible: GeoBoundingBox?
    ) -> NativeFogViewportBBox {
        guard let visible else {
            return NativeFogViewportBBox(minLat: -85.0, maxLat: 85.0, minLon: -180.0, maxLon: 180.0)
        }
        return expandedViewportWithGuardBand(
            rawViewport: NativeFogViewportBBox(
                minLat: visible.minLat,
                maxLat: visible.maxLat,
                minLon: visible.minLon,
                maxLon: visible.maxLon
            )
        )
    }

    public static func expandedViewportWithGuardBand(
        rawViewport: NativeFogViewportBBox?
    ) -> NativeFogViewportBBox {
        guard let rawViewport else {
            return NativeFogViewportBBox(minLat: -85.0, maxLat: 85.0, minLon: -180.0, maxLon: 180.0)
        }
        let overscanned = FogViewportCoveragePolicy.expandedViewportBounds(
            minLat: rawViewport.minLat,
            maxLat: rawViewport.maxLat,
            minLon: rawViewport.minLon,
            maxLon: rawViewport.maxLon
        )
        let centerLat = (overscanned.minLat + overscanned.maxLat) * 0.5
        let cosLat = max(0.05, cos(centerLat * .pi / 180.0))
        let latGuard = guardBandMeters / 111_320.0
        let lonGuard = guardBandMeters / (111_320.0 * cosLat)
        let minLat = max(-85.0, overscanned.minLat - latGuard)
        let maxLat = min(85.0, overscanned.maxLat + latGuard)
        let overscannedLonSpan = FogViewportCoveragePolicy.wrappedLonSpan(
            minLon: overscanned.minLon,
            maxLon: overscanned.maxLon
        )
        if overscannedLonSpan + 2.0 * lonGuard >= 360.0 {
            return NativeFogViewportBBox(minLat: minLat, maxLat: maxLat, minLon: -180.0, maxLon: 180.0)
        }
        return NativeFogViewportBBox(
            minLat: minLat,
            maxLat: maxLat,
            minLon: FogViewportCoveragePolicy.normalizedLon(overscanned.minLon - lonGuard),
            maxLon: FogViewportCoveragePolicy.normalizedLon(overscanned.maxLon + lonGuard)
        )
    }

    /// Runs the C++20 sharp-hex (`TV_FOG_UNION_STYLE_SHARP_HEX`, `CHAIKIN = 0`) union engine.
    /// Returns `nil` cleanly when `nativeCore` does not expose `tv_fog_union_*` (e.g. `FakeNativeCoreBridge`).
    public func build(
        nativeCore: any NativeCoreBridging,
        resolvedCells: [FogCellResolved],
        privacyCircles: [NativeFogPrivacyCircle],
        visibleBounds: GeoBoundingBox?,
        rawViewportBounds: NativeFogViewportBBox? = nil,
        zoom: Double,
        cellsSignature: UInt64,
        privacySignature: UInt64
    ) -> (geometry: FogUnionGeometry, resolvedLod: NativeFogUnionLod, buildTimeUs: UInt64)? {
        guard !resolvedCells.isEmpty else {
            return (.empty, .res10, 0)
        }
        lock.lock()
        defer { lock.unlock() }

        let bridgeObj = nativeCore as AnyObject
        if session == nil || session?.isClosed == true || boundBridgeObject !== bridgeObj {
            session?.close()
            guard let created = try? nativeCore.makeFogUnionSession(defaultStyle: .sharpHex) else {
                session = nil
                boundBridgeObject = nil
                return nil
            }
            session = created
            boundBridgeObject = bridgeObj
            syncedCellsSignature = 0
            syncedPrivacySignature = 0
        }
        guard let activeSession = session else { return nil }

        let hasViewportFilter = (rawViewportBounds != nil) || (visibleBounds != nil)
        let viewport: NativeFogViewportBBox = rawViewportBounds != nil
            ? Self.expandedViewportWithGuardBand(rawViewport: rawViewportBounds)
            : Self.expandedViewportWithGuardBand(visibleBounds)

        // Path A: Street Detail (z >= 11) with manageable visible hexes & no active privacy circle cutouts ->
        // exact H3 v4 cellToBoundary sharp 120-deg polygons in C++20 (0 Chaikin, exact vertices!).
        if zoom >= Self.streetDetailMinZoom && privacyCircles.isEmpty {
            var visibleCellIds: [UInt64] = []
            visibleCellIds.reserveCapacity(min(resolvedCells.count, Self.streetExactPolygonThresholdCount + 1))
            for cell in resolvedCells {
                if hasViewportFilter {
                    if cell.centerLat < viewport.minLat || cell.centerLat > viewport.maxLat
                        || !FogViewportCoveragePolicy.containsLongitude(cell.centerLon, minLon: viewport.minLon, maxLon: viewport.maxLon) {
                        continue
                    }
                }
                visibleCellIds.append(cell.cellId)
                if visibleCellIds.count > Self.streetExactPolygonThresholdCount {
                    break
                }
            }
            if visibleCellIds.isEmpty {
                return (.empty, .res10, 0)
            }
            if visibleCellIds.count <= Self.streetExactPolygonThresholdCount {
                var boundaries: [[(lat: Double, lon: Double)]] = []
                boundaries.reserveCapacity(visibleCellIds.count)
                for id in visibleCellIds {
                    if let ring = H3CellGeometry.cellToBoundary(id), ring.count >= 3 {
                        boundaries.append(ring.map { (lat: $0.latDeg, lon: $0.lonDeg) })
                    }
                }
                if !boundaries.isEmpty,
                   let exactResult = try? activeSession.buildExactSharpHexPolygons(
                       cellBoundaries: boundaries,
                       viewport: hasViewportFilter ? viewport : nil,
                       emitGeoJson: false
                   ) {
                    return (Self.convertNativeResult(exactResult), exactResult.resolvedLod, exactResult.buildTimeUs)
                }
            }
        }

        // Path B: Macro/City LOD or dense 10k-50k+ hexes or privacy-circle masking ->
        // flat open-addressing C++20 sharp-hex arena (TV_FOG_UNION_STYLE_SHARP_HEX, CHAIKIN = 0, < 6 ms!).
        if syncedCellsSignature != cellsSignature || syncedCellsSignature == 0 {
            guard (try? activeSession.setCells(resolvedCells)) != nil else { return nil }
            syncedCellsSignature = cellsSignature
        }
        if syncedPrivacySignature != privacySignature || syncedPrivacySignature == 0 {
            guard (try? activeSession.setPrivacyCircles(privacyCircles)) != nil else { return nil }
            syncedPrivacySignature = privacySignature
        }

        let query = NativeFogUnionQuery(
            minLat: viewport.minLat,
            maxLat: viewport.maxLat,
            minLon: viewport.minLon,
            maxLon: viewport.maxLon,
            zoom: zoom,
            lodOverride: .auto,
            emitGeoJson: false
        )
        guard let result = try? activeSession.build(query: query) else {
            return nil
        }
        return (Self.convertNativeResult(result), result.resolvedLod, result.buildTimeUs)
    }
}

struct PostcardFrame: Equatable {
    private var submission = UUID()
    private let mapID: ObjectIdentifier
    let revision: UInt64
    let masked: Bool
    let fogVisible: Bool
    private var complete = false
    let routeZoom: Double?

    init(map: AnyObject, revision: UInt64, masked: Bool, fogVisible: Bool, routeZoom: Double? = nil) {
        mapID = ObjectIdentifier(map)
        self.revision = revision
        self.masked = masked
        self.fogVisible = fogVisible
        self.routeZoom = routeZoom
    }

    func matchesProjection(zoom: Double, pitch: Double) -> Bool {
        routeZoom == nil || (routeZoom == zoom && pitch == 0)
    }

    mutating func didRender(on map: AnyObject, fullyRendered: Bool) {
        guard mapID == ObjectIdentifier(map) else { return }
        if complete && !fullyRendered { submission = UUID() }
        complete = fullyRendered
    }

    func acceptsIdle(on map: AnyObject, revision: UInt64) -> Bool {
        complete && mapID == ObjectIdentifier(map) && self.revision == revision
    }
}

@MainActor
protocol AtlasTitleRenderSource: AnyObject {
    var isAtlasMapVisible: Bool { get }
    var atlasBasemapURL: URL? { get }
}

@MainActor
public final class LiveMapLibreViewportProvider: TraVerseMapViewportProviding, ObservableObject {
    public nonisolated static let defaultOverviewCenter = RedactedGeoPoint(latDeg: 55.751244, lonDeg: 37.618423)

    private let regionPacksRoot: URL
    public private(set) var basemap: URL?
    public private(set) var packBBox: RegionPackCatalogBBox?
    public let overviewBasemap: URL?
    public var debugInitialZoomLevel: Double?
    public private(set) var route: [RedactedGeoPoint]
    fileprivate var plannerPreview: [RedactedGeoPoint]?
    fileprivate var forecastMarkers: [RedactedGeoPoint] = []
    fileprivate var plannerLoop = false
    fileprivate(set) var plannerCenter: RedactedGeoPoint?
    fileprivate var atlasLine: [RedactedGeoPoint] { plannerPreview ?? route }
    public private(set) var manualSelectedHexes: [ManualSelectedRouteHex] = []
    public private(set) var exactWaypoints: [PlannedWaypoint] = []
    public private(set) var elevationScrubCoordinate: RedactedGeoPoint?
    public private(set) var liveSessionCells: [FogCellInput] = []
    public private(set) var liveSessionTrack: [RedactedGeoPoint] = []
    public private(set) var flyToTarget: (coordinate: RedactedGeoPoint, zoom: Double)?
    private(set) var cells: [FogCellInput]
    @Published private(set) var revision: UInt64 = 0
    @Published public private(set) var manualHexRevision: UInt64 = 0
    @Published public private(set) var exactWaypointsRevision: UInt64 = 0
    @Published public private(set) var elevationScrubRevision: UInt64 = 0
    @Published public private(set) var liveOverlayRevision: UInt64 = 0
    @Published public private(set) var fogCellsRevision: UInt64 = 0
    @Published public private(set) var privacyMaskEpoch: UInt64 = 0
    @Published public private(set) var flyToRevision: UInt64 = 0
    @Published public private(set) var recenterRevision: UInt64 = 0
    @Published public private(set) var cameraTrackingRevision: UInt64 = 0
    @Published public private(set) var dynamicBottomInset: Double?
    @Published public private(set) var latestUserLocation: RedactedGeoPoint?
    @Published public private(set) var privacyZonePreviewCenter: RedactedGeoPoint?
    @Published public private(set) var activeDemRelief: Cartography35DemReliefDescriptor?
    @Published public private(set) var demReliefRevision: UInt64 = 0
    @Published public private(set) var liveCameraPitchDeg: Double = 0.0
    @Published public private(set) var hasObservedLiveCameraPitch: Bool = false
    struct AtlasViewport {
        let center: RedactedGeoPoint
        let zoom: Double
        let isCurrent: @MainActor () -> Bool
    }

    var onAtlasViewport: ((AtlasViewport?) -> Void)?
    private(set) var needsAtlasViewportFrame = true

    func resetAtlasViewport() {
        needsAtlasViewportFrame = true
        onAtlasViewport?(nil)
    }

    func submitAtlasViewport(_ sample: AtlasViewport, on map: any AtlasTitleRenderSource) {
        guard sample.isCurrent(), atlasPitchMap === map, map.isAtlasMapVisible else { return }
        if let basemap, renderedAtlasSource != basemap || map.atlasBasemapURL?.absoluteString != "pmtiles://" + basemap.absoluteString {
            needsAtlasViewportFrame = true
            return
        }
        needsAtlasViewportFrame = false
        onAtlasViewport?(sample)
    }

    fileprivate weak var currentAtlasMap: AnyObject?
    private weak var atlasPitchMap: AnyObject?
    private var waitingAtlasTitle: (source: URL, show: @MainActor () -> Void)?
    private var renderedAtlasSource: URL?

    public func presentAtlasTitle(_ title: String, show: @escaping @MainActor (String) -> Void) {
        waitingAtlasTitle = nil
        if let map = atlasPitchMap as? any AtlasTitleRenderSource, map.isAtlasMapVisible,
           let basemap, renderedAtlasSource != basemap {
            show("Офлайн-карта")
            waitingAtlasTitle = (basemap, { show(title) })
            return
        }
        show(title)
    }

    @discardableResult
    func confirmAtlasSource(on map: any AtlasTitleRenderSource) -> Task<Void, Never>? {
        guard atlasPitchMap === map, map.isAtlasMapVisible, let basemap, renderedAtlasSource != basemap,
              map.atlasBasemapURL?.absoluteString == "pmtiles://" + basemap.absoluteString else { return nil }
        renderedAtlasSource = basemap
        guard waitingAtlasTitle?.source == basemap else { return nil }
        return Task { @MainActor [weak self, weak map] in
            guard let self, let map, self.atlasPitchMap === map,
                  let waiting = self.waitingAtlasTitle, self.basemap == waiting.source,
                  self.renderedAtlasSource == waiting.source else { return }
            self.waitingAtlasTitle = nil
            waiting.show()
        }
    }

    private var pendingAtlasPitch: (generation: UUID, mode: MapCameraTrackingMode, pitch: Double)?
    private var demProvider: RegionPackDemProvider?
    private var nativeCore: (any NativeCoreBridging)?
    private let nativeFogUnionRunner = SharpHexNativeFogUnionRunner()
    private var resolvedCellsById: [UInt64: FogCellResolved] = [:]
    private var resolvedCellsOrdered: [FogCellResolved] = []
    public private(set) var lastBatchResolveCallCount: Int = 0
    public private(set) var lastBatchResolvedDeltaCount: Int = 0
    public private(set) var lastFogUnionUsedNativeEngine: Bool = false
    public private(set) var lastFogUnionBuildTimeUs: UInt64 = 0
    private var demReliefBuildTask: Task<Void, Never>?
    private let demLoader = DemReliefLoader()
    private struct DemRequest: Equatable {
        let directory: URL
        let box: RegionPackCatalogBBox
        let preset: String
    }
    private var lastRequestedDemKey: DemRequest?
    public var onRouteBuilderTapWithHitRadius: (@MainActor (_ coordinate: RedactedGeoPoint, _ hitRadiusMeters: Double) -> Void)?
    public var onDragExactWaypoint: (@MainActor (_ waypointId: String, _ coordinate: RedactedGeoPoint, _ isEnded: Bool) -> Void)?
    public var onUserCameraGesture: (@MainActor (_ bearingDeg: Double) -> Void)?
    public var onPrivacyZoneCameraCenterChanged: (@MainActor (_ coordinate: RedactedGeoPoint) -> Void)?
    public private(set) var maskedPrivacyZones: [NativeCircle] = []
    private(set) var privacyTrimMeters = 0.0
    var onReadPostcardPrivacyZones: (() throws -> [PersistedPrivacyZone])?
    private var reloadID: UInt64 = 0
    private var cellsRevision: UInt64 = 0
    private var liveSessionCellsRevision: UInt64 = 0
    private var privacyZonesRevision: UInt64 = 0
    private var cachedUnmaskedFogUnion: (cellsRevision: UInt64, geometry: FogUnionGeometry)?
    private var cachedLiveSessionFogUnion: (liveCellsRevision: UInt64, geometry: FogUnionGeometry)?
    private var cachedCombinedLiveFogUnion: (cellsRevision: UInt64, liveCellsRevision: UInt64, geometry: FogUnionGeometry)?
    private var cachedMaskedFogUnion: (cellsRevision: UInt64, privacyRevision: UInt64, geometry: FogUnionGeometry)?
    private var maskedPrecomputeTask: Task<Void, Never>?
    private var combinedLivePrecomputeTask: Task<Void, Never>?
    public private(set) var center: RedactedGeoPoint
    #if canImport(MapLibre) && canImport(UIKit)
    fileprivate(set) weak var latestPostcardMapView: MLNMapView?
    private let readyPostcard = CurrentValueSubject<PostcardFrame?, Never>(nil)
    private var waitingForPostcardMask = false
    @Published fileprivate var postcardRetry: UInt64 = 0

    var postcardFrames: AnyPublisher<PostcardFrame?, Never> {
        readyPostcard.combineLatest($revision) { frame, current in
            frame?.revision == current ? frame : nil
        }
        .removeDuplicates()
        .receive(on: DispatchQueue.main)
        .eraseToAnyPublisher()
    }
    #endif

    public nonisolated static func makeFogVisualConfig(
        theme: TvTheme,
        isRecordingActive: Bool
    ) -> FogVisualConfig {
        let mapFog = theme.mapFog
        return FogVisualConfig(
            opacity: mapFog.fog.alpha,
            fogTintRgba: FogTintRGBA(
                r: Float(mapFog.fog.red),
                g: Float(mapFog.fog.green),
                b: Float(mapFog.fog.blue),
                a: Float(mapFog.fog.alpha)
            ),
            isRecordingActive: isRecordingActive,
            frontierStrokeRgba: FogTintRGBA(
                r: Float(mapFog.frontierStroke.red),
                g: Float(mapFog.frontierStroke.green),
                b: Float(mapFog.frontierStroke.blue),
                a: Float(mapFog.frontierStroke.alpha)
            ),
            frontierHaloRgba: FogTintRGBA(
                r: Float(mapFog.frontierHalo.red),
                g: Float(mapFog.frontierHalo.green),
                b: Float(mapFog.frontierHalo.blue),
                a: Float(mapFog.frontierHalo.alpha)
            )
        )
    }

    public nonisolated static func shouldMaskPrivacyZones(
        style: TraVerseMapBackdropStyle,
        privacyZoneMasked: Bool
    ) -> Bool {
        (style == .sharePostcard || style == .postRideCelebration) && privacyZoneMasked
    }

    public nonisolated static func shouldShowUserLocation(
        style: TraVerseMapBackdropStyle,
        isLocationAuthorized: Bool,
        privacyZoneMasked: Bool = false
    ) -> Bool {
        if style == .sharePostcard || style == .coldStartFog || style == .privacyZoneEditor {
            return false
        }
        if style == .postRideCelebration && privacyZoneMasked {
            return false
        }
        return isLocationAuthorized
    }

    public nonisolated static func resolvedActiveRideBearingDegrees(
        liveTrack: [RedactedGeoPoint],
        plannedRoute: [RedactedGeoPoint],
        fallbackHeading: Double
    ) -> Double {
        @inline(__always)
        func normalizeDegrees(_ deg: Double) -> Double {
            guard deg.isFinite else { return 0.0 }
            let mod = deg.truncatingRemainder(dividingBy: 360.0)
            return mod < 0.0 ? mod + 360.0 : mod
        }

        let safeFallback = normalizeDegrees(fallbackHeading)
        let pair: (RedactedGeoPoint, RedactedGeoPoint)? = {
            if liveTrack.count >= 2 {
                return (liveTrack[liveTrack.count - 2], liveTrack[liveTrack.count - 1])
            }
            if plannedRoute.count >= 2 {
                return (plannedRoute[0], plannedRoute[1])
            }
            return nil
        }()
        guard let (from, to) = pair,
              from.latDeg.isFinite, from.lonDeg.isFinite,
              to.latDeg.isFinite, to.lonDeg.isFinite else {
            return safeFallback
        }
        let dLat = to.latDeg - from.latDeg
        let dLon = (to.lonDeg - from.lonDeg) * max(0.2, cos(from.latDeg * .pi / 180.0))
        guard dLat.isFinite, dLon.isFinite, abs(dLat) > 1e-9 || abs(dLon) > 1e-9 else {
            return safeFallback
        }
        let radians = atan2(dLon, dLat)
        return normalizeDegrees(radians * 180.0 / .pi)
    }

    public nonisolated static func resolveUserLocationPuckCoordinate(
        isActiveRideHud: Bool,
        mapUserLocation: RedactedGeoPoint?,
        latestUserLocation: RedactedGeoPoint?,
        liveSessionTrackLast: RedactedGeoPoint?
    ) -> RedactedGeoPoint? {
        if let mapUserLocation, Self.isValidCoordinate(mapUserLocation) {
            return mapUserLocation
        }
        if let latestUserLocation, Self.isValidCoordinate(latestUserLocation) {
            return latestUserLocation
        }
        if isActiveRideHud, let liveSessionTrackLast, Self.isValidCoordinate(liveSessionTrackLast) {
            return liveSessionTrackLast
        }
        return nil
    }

    public nonisolated static func buildCombinedFogUnionGeometry(
        historicalCells: [FogCellInput],
        liveSessionCells: [FogCellInput]
    ) -> FogUnionGeometry {
        if liveSessionCells.isEmpty {
            return FogUnionContourBuilder.build(cells: historicalCells)
        }
        if historicalCells.isEmpty {
            return FogUnionContourBuilder.build(cells: liveSessionCells)
        }
        var seen = Set<UInt64>()
        seen.reserveCapacity(historicalCells.count + liveSessionCells.count)
        var combined: [FogCellInput] = []
        combined.reserveCapacity(historicalCells.count + liveSessionCells.count)
        for cell in historicalCells where seen.insert(cell.cellId).inserted {
            combined.append(cell)
        }
        for cell in liveSessionCells where seen.insert(cell.cellId).inserted {
            combined.append(cell)
        }
        return FogUnionContourBuilder.build(cells: combined)
    }

    public nonisolated static func resolveRecenterTarget(
        mapUserLocation: RedactedGeoPoint?,
        latestUserLocation: RedactedGeoPoint?,
        fallbackCenter: RedactedGeoPoint
    ) -> (coordinate: RedactedGeoPoint, usedRealLocation: Bool) {
        if let mapUserLocation, Self.isValidCoordinate(mapUserLocation) {
            return (mapUserLocation, true)
        }
        if let latestUserLocation, Self.isValidCoordinate(latestUserLocation) {
            return (latestUserLocation, true)
        }
        return (fallbackCenter, false)
    }

    private nonisolated static func isValidCoordinate(_ point: RedactedGeoPoint) -> Bool {
        point.latDeg.isFinite && point.lonDeg.isFinite
            && (-90.0...90.0).contains(point.latDeg)
            && (-180.0...180.0).contains(point.lonDeg)
            && !(point.latDeg == 0 && point.lonDeg == 0)
    }

    public func updateUserLocation(_ point: RedactedGeoPoint?) {
        if let point, !Self.isValidCoordinate(point) { return }
        guard latestUserLocation != point else { return }
        latestUserLocation = point
    }

    public var hasInstalledPack: Bool { basemap != nil }

    public init(
        installedPack: URL,
        regionPacksRoot: URL,
        route: [RedactedGeoPoint],
        cells: [FogCellInput],
        center: RedactedGeoPoint,
        packBBox: RegionPackCatalogBBox? = nil,
        overviewBasemap: URL? = nil
    ) throws {
        let root = regionPacksRoot.resolvingSymlinksInPath().standardizedFileURL
        self.regionPacksRoot = root
        self.basemap = try Self.renderSource(installedPack, root: root)
        self.packBBox = packBBox ?? Self.manifestBBox(at: installedPack)
        self.overviewBasemap = overviewBasemap ?? OfflineAtlasStyle.bundledOverviewURL()
        self.route = route
        self.cells = cells
        self.center = center
    }

    public init(
        regionPacksRoot: URL,
        route: [RedactedGeoPoint] = [],
        cells: [FogCellInput] = [],
        center: RedactedGeoPoint = LiveMapLibreViewportProvider.defaultOverviewCenter,
        overviewBasemap: URL? = nil
    ) {
        self.regionPacksRoot = regionPacksRoot.resolvingSymlinksInPath().standardizedFileURL
        self.basemap = nil
        self.packBBox = nil
        self.overviewBasemap = overviewBasemap ?? OfflineAtlasStyle.bundledOverviewURL()
        self.route = route
        self.cells = cells
        self.center = center
    }

    public func attachDemProvider(_ provider: RegionPackDemProvider?) {
        demProvider = provider
    }

    public func attachNativeCore(_ bridge: (any NativeCoreBridging)?) {
        nativeCore = bridge
    }

    public var attachedNativeCore: (any NativeCoreBridging)? {
        nativeCore
    }

    public func ensureDemReliefIfNeeded(theme: TvTheme, reliefEnabled: Bool) {
        guard reliefEnabled, theme.mode != .sunlightHud else {
            demReliefBuildTask?.cancel()
            demReliefBuildTask = nil
            lastRequestedDemKey = nil
            return
        }
        guard let basemap,
              let packBBox,
              let demProvider else {
            return
        }
        let packDirectory = basemap.deletingLastPathComponent()
        let requestKey = DemRequest(directory: packDirectory, box: packBBox,
                                    preset: Cartography35PatternAtlas.themeCacheKey(for: theme))
        guard lastRequestedDemKey != requestKey else { return }
        lastRequestedDemKey = requestKey
        let coreRef = nativeCore
        let loader = demLoader
        demReliefBuildTask?.cancel()
        demReliefBuildTask = Task { @MainActor [weak self] in
            guard !Task.isCancelled else { return }
            if let current = self?.activeDemRelief,
               current.packId == packDirectory.lastPathComponent, current.presetKey == requestKey.preset,
               current.bbox == packBBox, current.indexRevision == DemIndexRevision(packDirectory) {
                self?.demReliefBuildTask = nil
                return
            }
            let descriptor = await loader.load(
                packDirectory: packDirectory, packBBox: packBBox, theme: theme,
                demProvider: demProvider, nativeCore: coreRef
            )
            guard !Task.isCancelled, let self, self.basemap == basemap,
                  self.lastRequestedDemKey == requestKey else { return }
            self.demReliefBuildTask = nil
            if descriptor == nil { self.lastRequestedDemKey = nil }
            #if DEBUG
            if descriptor != nil { DemTiming.mark("dem-ready") }
            #endif
            if self.activeDemRelief != descriptor {
                self.activeDemRelief = descriptor
                self.demReliefRevision &+= 1
            }
            if let descriptor, descriptor.needsPersistence {
                await loader.persist(descriptor)
            }
        }
    }

    func beginAtlasPitch(on map: AnyObject, settings: TraVerseMapViewportContext) -> UUID? {
        guard settings.style == .atlasCorridor else { return nil }
        let isNewMap = atlasPitchMap !== map
        atlasPitchMap = map
        if isNewMap { renderedAtlasSource = nil }
        pendingAtlasPitch = nil
        // Free pan defaults to 0°; a positive override survives gestures but must not replay on the same map.
        let mode = settings.cameraTrackingMode
        guard mode == .followHeadingUp || (mode == .freePan && isNewMap), !settings.isRouteBuilderActive,
              plannerPreview?.isEmpty != false, settings.cameraPitchDeg.isFinite,
              settings.cameraPitchDeg > 0 else { return nil }
        let generation = UUID()
        pendingAtlasPitch = (generation, mode, settings.cameraPitchDeg)
        return generation
    }

    fileprivate func awaitsAtlasPitch(on map: AnyObject, generation: UUID) -> Bool {
        pendingAtlasPitch?.generation == generation && atlasPitchMap === map
    }

    func cancelAtlasPitch(_ generation: UUID?) {
        guard let generation, pendingAtlasPitch?.generation == generation else { return }
        pendingAtlasPitch = nil
    }

    func takeAtlasPitch(on map: AnyObject, generation: UUID, settings: TraVerseMapViewportContext,
                        size: CGSize, actual: Double) -> Double? {
        guard let pending = pendingAtlasPitch, awaitsAtlasPitch(on: map, generation: generation) else { return nil }
        guard settings.style == .atlasCorridor, settings.cameraTrackingMode == pending.mode,
              !settings.isRouteBuilderActive, plannerPreview?.isEmpty != false,
              settings.cameraPitchDeg == pending.pitch else {
            pendingAtlasPitch = nil
            return nil
        }
        guard size.width > 1, size.height > 1 else { return nil }
        // Consume before setCamera can synchronously re-enter the delegate.
        pendingAtlasPitch = nil
        guard actual.isFinite, abs(actual) < 0.5 else { return nil }
        return Cartography35HorizonPolicy.clampedPitch(pending.pitch)
    }

    public func updateLiveCameraPitch(_ pitchDeg: Double) {
        let clamped = Cartography35HorizonPolicy.clampedPitch(pitchDeg)
        let snappedZero = clamped < 0.5 && liveCameraPitchDeg != 0.0
        guard !hasObservedLiveCameraPitch || snappedZero || abs(liveCameraPitchDeg - clamped) >= 1.0 else { return }
        hasObservedLiveCameraPitch = true
        liveCameraPitchDeg = clamped < 0.5 ? 0.0 : clamped
    }

    public func effectiveHorizonPitchDeg(settingsPitchDeg: Double) -> Double {
        if hasObservedLiveCameraPitch {
            return liveCameraPitchDeg
        }
        return Cartography35HorizonPolicy.clampedPitch(settingsPitchDeg)
    }

    public func mountInstalledPack(
        _ installedPack: URL,
        center: RedactedGeoPoint? = nil,
        route: [RedactedGeoPoint]? = nil,
        packBBox: RegionPackCatalogBBox? = nil
    ) throws {
        let validated = try Self.renderSource(installedPack, root: regionPacksRoot)
        plannerPreview = nil
        plannerCenter = nil
        if basemap != validated {
            renderedAtlasSource = nil
            waitingAtlasTitle = nil
        }
        self.basemap = validated
        self.packBBox = packBBox ?? Self.manifestBBox(at: installedPack)
        self.demReliefBuildTask?.cancel()
        self.demReliefBuildTask = nil
        self.lastRequestedDemKey = nil
        self.activeDemRelief = nil
        if let center { self.center = center }
        if let route { self.route = route }
        revision &+= 1
    }

    public func unmountInstalledPack() {
        waitingAtlasTitle = nil
        renderedAtlasSource = nil
        guard basemap != nil || packBBox != nil else { return }
        plannerPreview = nil
        plannerCenter = nil
        self.basemap = nil
        self.packBBox = nil
        self.demReliefBuildTask?.cancel()
        self.demReliefBuildTask = nil
        self.lastRequestedDemKey = nil
        self.activeDemRelief = nil
        self.route = []
        revision &+= 1
    }

    func updatePlannerPreview(_ points: [RedactedGeoPoint]?, markers: [RedactedGeoPoint] = [], loop: Bool = false) {
        plannerPreview = points
        forecastMarkers = markers
        plannerLoop = loop
        exactWaypointsRevision &+= 1
        revision &+= 1
    }

    public func updateRoute(_ route: [RedactedGeoPoint]) {
        self.route = route
        revision &+= 1
    }

    public func updateManualSelectedHexes(_ hexes: [ManualSelectedRouteHex]) {
        guard manualSelectedHexes != hexes else { return }
        manualSelectedHexes = hexes
        manualHexRevision &+= 1
    }

    public func updateExactWaypoints(_ waypoints: [PlannedWaypoint]) {
        guard exactWaypoints != waypoints else { return }
        exactWaypoints = waypoints
        exactWaypointsRevision &+= 1
    }

    public func updateElevationScrubCoordinate(_ coordinate: RedactedGeoPoint?) {
        guard elevationScrubCoordinate != coordinate else { return }
        elevationScrubCoordinate = coordinate
        elevationScrubRevision &+= 1
    }

    public func updateLiveRideOverlay(
        sessionCells: [FogCellInput],
        liveTrack: [RedactedGeoPoint]
    ) {
        let cellsChanged = liveSessionCells != sessionCells
        let trackChanged = liveSessionTrack != liveTrack
        guard cellsChanged || trackChanged else { return }
        if cellsChanged {
            liveSessionCells = sessionCells
            liveSessionCellsRevision &+= 1
            fogCellsRevision &+= 1
            cachedLiveSessionFogUnion = nil
            scheduleCombinedLiveFogPrecompute()
        }
        if trackChanged {
            liveSessionTrack = liveTrack
        }
        liveOverlayRevision &+= 1
    }

    public func clearLiveRideOverlay() {
        guard !liveSessionCells.isEmpty || !liveSessionTrack.isEmpty else { return }
        let hadLiveCells = !liveSessionCells.isEmpty
        liveSessionCells = []
        liveSessionTrack = []
        liveSessionCellsRevision &+= 1
        if hadLiveCells {
            fogCellsRevision &+= 1
        }
        cachedLiveSessionFogUnion = nil
        combinedLivePrecomputeTask?.cancel()
        combinedLivePrecomputeTask = nil
        cachedCombinedLiveFogUnion = nil
        liveOverlayRevision &+= 1
    }

    private func scheduleCombinedLiveFogPrecompute() {
        combinedLivePrecomputeTask?.cancel()
        guard !liveSessionCells.isEmpty else {
            combinedLivePrecomputeTask = nil
            cachedCombinedLiveFogUnion = nil
            return
        }
        let expectedCellsRev = cellsRevision
        let expectedLiveRev = liveSessionCellsRevision
        let historicalSnapshot = cells
        let liveSnapshot = liveSessionCells
        // INVARIANT: Never block @MainActor with a full historical+live H3 union; preserve last ready cache while computing off-main-thread.
        combinedLivePrecomputeTask = Task { @MainActor [weak self] in
            let built = await Task.detached(priority: .userInitiated) {
                LiveMapLibreViewportProvider.buildCombinedFogUnionGeometry(
                    historicalCells: historicalSnapshot,
                    liveSessionCells: liveSnapshot
                )
            }.value
            guard !Task.isCancelled,
                  let self,
                  self.cellsRevision == expectedCellsRev,
                  self.liveSessionCellsRevision == expectedLiveRev else { return }
            self.cachedCombinedLiveFogUnion = (expectedCellsRev, expectedLiveRev, built)
            self.combinedLivePrecomputeTask = nil
            self.liveOverlayRevision &+= 1
        }
    }

    internal var cachedCombinedLiveFogUnionSnapshot: (cellsRevision: UInt64, liveCellsRevision: UInt64, geometry: FogUnionGeometry)? {
        cachedCombinedLiveFogUnion
    }

    internal func waitForCombinedLiveFogPrecompute() async {
        await combinedLivePrecomputeTask?.value
    }

    public func requestFlyTo(coordinate: RedactedGeoPoint, zoom: Double = 15.2) {
        guard Self.isValidCoordinate(coordinate) else { return }
        pendingAtlasPitch = nil
        flyToTarget = (coordinate, min(max(zoom, 4.0), 18.0))
        flyToRevision &+= 1
    }

    public func cachedOrBuildLiveSessionFogUnionGeometry() -> FogUnionGeometry {
        guard !liveSessionCells.isEmpty else { return .empty }
        if let cached = cachedLiveSessionFogUnion, cached.liveCellsRevision == liveSessionCellsRevision {
            return cached.geometry
        }
        // INVARIANT: Only rebuild contour for tiny liveSessionCells (never full-city cells[]) to keep HUD 60 FPS with 0 stutter.
        let built = FogUnionContourBuilder.build(cells: liveSessionCells)
        cachedLiveSessionFogUnion = (liveSessionCellsRevision, built)
        return built
    }

    public func setDynamicBottomInset(_ inset: Double?) {
        let normalized = inset.flatMap { $0.isFinite ? max(0.0, $0) : nil }
        guard dynamicBottomInset != normalized else { return }
        dynamicBottomInset = normalized
    }

    public func requestCameraTrackingSync() {
        pendingAtlasPitch = nil
        cameraTrackingRevision &+= 1
    }

    public static func installedPackDirectories(in regionPacksRoot: URL) -> [URL] {
        let fm = FileManager.default
        let root = regionPacksRoot.resolvingSymlinksInPath().standardizedFileURL
        guard let children = try? fm.contentsOfDirectory(
            at: root,
            includingPropertiesForKeys: [.isDirectoryKey],
            options: [.skipsHiddenFiles]
        ) else {
            return []
        }
        return children.filter { candidate in
            let isDir = (try? candidate.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) == true
            guard isDir else { return false }
            let manifestURL = candidate.appendingPathComponent("manifest.json")
            return fm.fileExists(atPath: manifestURL.path)
                && (try? validatedBasemapURL(installedPack: candidate, regionPacksRoot: root)) != nil
        }
    }

    func isUsableInstalledPack(_ packId: String) -> Bool {
        guard RegionPackPathValidator.isValidPackID(packId) else { return false }
        let directory = regionPacksRoot.appendingPathComponent(packId, isDirectory: true)
        let manifest = directory.appendingPathComponent("manifest.json")
        guard directory.resolvingSymlinksInPath().path == directory.path,
              manifest.resolvingSymlinksInPath().path == manifest.path,
              (try? manifest.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile) == true,
              let basemap = try? Self.validatedBasemapURL(installedPack: directory, regionPacksRoot: regionPacksRoot),
              basemap.path == directory.appendingPathComponent("basemap.pmtiles").path,
              FileManager.default.isReadableFile(atPath: basemap.path),
              let size = try? basemap.resourceValues(forKeys: [.fileSizeKey]).fileSize, size > 0,
              let bbox = Self.manifestBBox(at: directory) else { return false }
        do {
            try bbox.validate()
            return true
        } catch {
            return false
        }
    }

    public static func firstInstalledPackDirectory(in regionPacksRoot: URL) -> URL? {
        bestInstalledPackDirectory(in: regionPacksRoot, for: nil)
    }

    public static func bestInstalledPackDirectory(
        in regionPacksRoot: URL,
        for userLocation: RedactedGeoPoint?
    ) -> URL? {
        let valid = installedPackDirectories(in: regionPacksRoot)
        guard !valid.isEmpty else { return nil }
        if let userLocation, isValidCoordinate(userLocation) {
            let matching = valid.filter { candidate in
                guard let bbox = manifestBBox(at: candidate) else { return false }
                return RegionPackCatalogSelector.contains(point: userLocation, bbox: bbox)
            }
            if let bestMatching = pickLargestPackDirectory(from: matching) {
                return bestMatching
            }
        }
        return pickLargestPackDirectory(from: valid)
    }

    private static func pickLargestPackDirectory(from directories: [URL]) -> URL? {
        directories.max { lhs, rhs in
            let lhsArea = manifestBBoxArea(at: lhs)
            let rhsArea = manifestBBoxArea(at: rhs)
            if abs(lhsArea - rhsArea) > 1e-9 {
                return lhsArea < rhsArea
            }
            if lhs.lastPathComponent == RegionPackCatalogSelector.preferredFullMoscowPackId {
                return false
            }
            if rhs.lastPathComponent == RegionPackCatalogSelector.preferredFullMoscowPackId {
                return true
            }
            return lhs.lastPathComponent > rhs.lastPathComponent
        }
    }

    private static func manifestBBox(at packDirectory: URL) -> RegionPackCatalogBBox? {
        struct ManifestBBox: Decodable {
            struct BBox: Decodable {
                let min_lat: Double
                let max_lat: Double
                let min_lon: Double
                let max_lon: Double
            }
            let bbox: BBox?
        }
        let manifestURL = packDirectory.appendingPathComponent("manifest.json")
        guard let data = try? Data(contentsOf: manifestURL),
              let parsed = try? JSONDecoder().decode(ManifestBBox.self, from: data),
              let bbox = parsed.bbox else {
            return nil
        }
        return RegionPackCatalogBBox(
            minLon: bbox.min_lon,
            minLat: bbox.min_lat,
            maxLon: bbox.max_lon,
            maxLat: bbox.max_lat
        )
    }

    private static func manifestBBoxArea(at packDirectory: URL) -> Double {
        guard let bbox = manifestBBox(at: packDirectory) else { return 0.0 }
        return RegionPackCatalogSelector.bboxArea(of: bbox)
    }

    func isMounted(_ directory: URL) -> Bool {
        guard let basemap, let current = try? Self.renderSource(directory, root: regionPacksRoot, create: false) else {
            return false
        }
        return basemap == current
    }

    private static func renderSource(_ directory: URL, root: URL, create: Bool = true) throws -> URL {
        let file = try validatedBasemapURL(installedPack: directory, regionPacksRoot: root)
        guard let release = try? InstalledPackRelease.read(file.deletingLastPathComponent()) else { return file }
        // MapLibre keys its PMTiles cache by URL. A generation-scoped hard link keeps the archive bytes shared.
        let source = file.deletingLastPathComponent()
            .appendingPathComponent(".basemap-\(release.generation.uuidString).pmtiles")
        let fm = FileManager.default
        if create && !fm.fileExists(atPath: source.path) {
            try fm.linkItem(at: file, to: source)
        }
        let attrs = try fm.attributesOfItem(atPath: source.path)
        guard attrs[.type] as? FileAttributeType == .typeRegular,
              let inode = attrs[.systemFileNumber] as? NSNumber,
              try fm.attributesOfItem(atPath: file.path)[.systemFileNumber] as? NSNumber == inode
        else { throw CocoaError(.fileReadCorruptFile) }
        return source
    }

    private static func validatedBasemapURL(installedPack: URL, regionPacksRoot: URL) throws -> URL {
        let basemap = installedPack.appendingPathComponent("basemap.pmtiles").resolvingSymlinksInPath().standardizedFileURL
        guard basemap.isFileURL, basemap.deletingLastPathComponent().deletingLastPathComponent().path == regionPacksRoot.path,
              try basemap.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile == true else {
            throw CocoaError(.fileReadNoPermission)
        }
        return basemap
    }

    public func requestRecenter() {
        pendingAtlasPitch = nil
        recenterRevision &+= 1
    }

    public func setPrivacyZonePreviewCenter(_ center: RedactedGeoPoint?) {
        guard privacyZonePreviewCenter != center else { return }
        privacyZonePreviewCenter = center
    }

    private func matchesPrivacyZones(_ zones: [NativeCircle]) -> Bool {
        maskedPrivacyZones.count == zones.count && zip(maskedPrivacyZones, zones).allSatisfy { lhs, rhs in
            lhs.lat == rhs.lat && lhs.lon == rhs.lon && lhs.radiusMeters == rhs.radiusMeters
        }
    }

    func postcardMaskIsCurrent() -> Bool {
        guard let read = onReadPostcardPrivacyZones, let zones = try? read() else { return false }
        return matchesPrivacyZones(zones.filter(\.active).map { $0.toNativeCircle() })
    }

    public func updateMaskedPrivacyZones(_ zones: [NativeCircle]) {
        updateMaskedPrivacyZones(zones, extraTrimMeters: nil)
    }

    func updateMaskedPrivacyZones(_ zones: [NativeCircle], extraTrimMeters: Double?) {
        let changed = !matchesPrivacyZones(zones)
        #if canImport(MapLibre) && canImport(UIKit)
        if changed || waitingForPostcardMask {
            waitingForPostcardMask = false
            revokePostcard()
            if !changed { postcardRetry &+= 1 }
        }
        #endif
        guard changed else { return }
        maskedPrivacyZones = zones
        let trim = zones.isEmpty ? 0 : Self.resolvePerExportTrimMeters(extraTrimMeters)
        privacyTrimMeters = trim
        privacyZonesRevision &+= 1
        privacyMaskEpoch &+= 1
        cachedMaskedFogUnion = nil
        let targetCellsRevision = cellsRevision
        let targetPrivacyRevision = privacyZonesRevision
        let currentCells = cells
        let zonesSnapshot = zones
        maskedPrecomputeTask?.cancel()
        if !currentCells.isEmpty && !zonesSnapshot.isEmpty {
            maskedPrecomputeTask = Task { @MainActor [weak self] in
                let built = await Task.detached(priority: .utility) {
                    let filtered = LiveMapLibreViewportProvider.filterCells(currentCells, excluding: zonesSnapshot, extraTrimMeters: trim)
                    return FogUnionContourBuilder.build(cells: filtered)
                }.value
                guard !Task.isCancelled,
                      let self,
                      self.cellsRevision == targetCellsRevision,
                      self.privacyZonesRevision == targetPrivacyRevision else { return }
                self.cachedMaskedFogUnion = (targetCellsRevision, targetPrivacyRevision, built)
            }
        }
        revision &+= 1
    }

    public func cachedOrBuildFogUnionGeometry(
        maskPrivacyZones: Bool,
        includeLiveSessionCells: Bool = false
    ) -> FogUnionGeometry {
        if maskPrivacyZones {
            guard !cells.isEmpty else { return .empty }
            if maskedPrivacyZones.isEmpty {
                if let cached = cachedUnmaskedFogUnion, cached.cellsRevision == cellsRevision {
                    return cached.geometry
                }
                let built = FogUnionContourBuilder.build(cells: cells)
                cachedUnmaskedFogUnion = (cellsRevision, built)
                return built
            }
            if let cached = cachedMaskedFogUnion,
               cached.cellsRevision == cellsRevision,
               cached.privacyRevision == privacyZonesRevision {
                return cached.geometry
            }
            let filtered = Self.filterCells(cells, excluding: maskedPrivacyZones, extraTrimMeters: privacyTrimMeters)
            let built = FogUnionContourBuilder.build(cells: filtered)
            cachedMaskedFogUnion = (cellsRevision, privacyZonesRevision, built)
            return built
        }

        if includeLiveSessionCells && !liveSessionCells.isEmpty {
            if let cached = cachedCombinedLiveFogUnion {
                if (cached.cellsRevision != cellsRevision || cached.liveCellsRevision != liveSessionCellsRevision),
                   combinedLivePrecomputeTask == nil {
                    scheduleCombinedLiveFogPrecompute()
                }
                return cached.geometry
            }
            if combinedLivePrecomputeTask == nil {
                scheduleCombinedLiveFogPrecompute()
            }
            return cachedUnmaskedFogUnion?.geometry ?? .empty
        }

        guard !cells.isEmpty else { return .empty }
        if let cached = cachedUnmaskedFogUnion, cached.cellsRevision == cellsRevision {
            return cached.geometry
        }
        let built = FogUnionContourBuilder.build(cells: cells)
        cachedUnmaskedFogUnion = (cellsRevision, built)
        return built
    }

    public static func makePrivacyCircleCoordinates(
        center: RedactedGeoPoint,
        radiusMeters: Double,
        segments: Int = 48
    ) -> [RedactedGeoPoint] {
        let count = max(12, segments)
        let clampedRadius = max(1.0, radiusMeters)
        let earthRadiusMeters = 6_371_000.0
        let lat1 = center.latDeg * .pi / 180.0
        let lon1 = center.lonDeg * .pi / 180.0
        let angularDistance = clampedRadius / earthRadiusMeters
        let sinLat1 = sin(lat1)
        let cosLat1 = cos(lat1)
        let sinAng = sin(angularDistance)
        let cosAng = cos(angularDistance)

        return (0..<count).map { idx in
            let bearing = 2.0 * .pi * Double(idx) / Double(count)
            let sinLat2 = sinLat1 * cosAng + cosLat1 * sinAng * cos(bearing)
            let lat2 = asin(min(1.0, max(-1.0, sinLat2)))
            let y = sin(bearing) * sinAng * cosLat1
            let x = cosAng - sinLat1 * sin(lat2)
            let lon2 = lon1 + atan2(y, x)
            var lonDeg = lon2 * 180.0 / .pi
            if lonDeg > 180.0 { lonDeg -= 360.0 }
            if lonDeg < -180.0 { lonDeg += 360.0 }
            return RedactedGeoPoint(latDeg: lat2 * 180.0 / .pi, lonDeg: lonDeg)
        }
    }

    public nonisolated static let minPerExportTrimMeters: Double = 50.0
    public nonisolated static let maxPerExportTrimMeters: Double = 150.0

    public nonisolated static func resolvePerExportTrimMeters(_ override: Double? = nil) -> Double {
        if let override, override.isFinite {
            return max(minPerExportTrimMeters, min(override, maxPerExportTrimMeters))
        }
        return Double.random(in: minPerExportTrimMeters...maxPerExportTrimMeters)
    }

    public nonisolated static func isCoordinate(
        _ point: RedactedGeoPoint,
        insideAny zones: [NativeCircle],
        extraRadiusMeters: Double = 0.0
    ) -> Bool {
        let extra = max(0.0, extraRadiusMeters)
        for zone in zones where zone.radiusMeters > 0 {
            let distance = LiveLocationFixFilter.haversineMeters(
                lat1: point.latDeg, lon1: point.lonDeg,
                lat2: zone.lat, lon2: zone.lon
            )
            if distance <= zone.radiusMeters + extra {
                return true
            }
        }
        return false
    }

    // INVARIANT: ADR-003 §2.5 — geometric segment-circle clipping with mandatory 50–150 m per-export trim; never mask by vertex deletion alone.
    public static func filterRouteSegments(
        _ points: [RedactedGeoPoint],
        excluding zones: [NativeCircle],
        extraTrimMeters: Double? = nil
    ) -> [[RedactedGeoPoint]] {
        let activeZones = zones.filter { $0.radiusMeters > 0 }
        guard !activeZones.isEmpty else {
            return points.count >= 2 ? [points] : []
        }
        guard points.count >= 2 else { return [] }

        let trimMeters = resolvePerExportTrimMeters(extraTrimMeters)
        return splitRoute(points, masks: activeZones) { i, zone in
            let latScale = 111_320.0
            let lonScale = latScale * max(1e-6, cos(zone.lat * .pi / 180))
            let a = points[i], b = points[i + 1]
            return clippedParameterRange(
                ax: (a.lonDeg - zone.lon) * lonScale, ay: (a.latDeg - zone.lat) * latScale,
                bx: (b.lonDeg - zone.lon) * lonScale, by: (b.latDeg - zone.lat) * latScale,
                radius: zone.radiusMeters + trimMeters
            )
        } interpolate: { i, t in
            interpolateCoordinate(points[i], points[i + 1], t: t)
        }
    }

    fileprivate nonisolated static func splitRoute<Mask>(
        _ points: [RedactedGeoPoint],
        masks: [Mask],
        clip: (Int, Mask) -> (lower: Double, upper: Double)?,
        interpolate: (Int, Double) -> RedactedGeoPoint
    ) -> [[RedactedGeoPoint]] {
        guard points.count >= 2 else { return [] }
        var segments: [[RedactedGeoPoint]] = []
        var current: [RedactedGeoPoint] = []
        let epsilon = 1e-9

        for idx in 0..<(points.count - 1) {
            let start = points[idx]
            let end = points[idx + 1]
            var allowed: [(Double, Double)] = [(0.0, 1.0)]

            for mask in masks {
                guard let clipped = clip(idx, mask) else { continue }
                var nextAllowed: [(Double, Double)] = []
                for (lo, hi) in allowed {
                    if clipped.upper <= lo || clipped.lower >= hi {
                        nextAllowed.append((lo, hi))
                    } else {
                        if lo < clipped.lower {
                            nextAllowed.append((lo, clipped.lower))
                        }
                        if clipped.upper < hi {
                            nextAllowed.append((clipped.upper, hi))
                        }
                    }
                }
                allowed = nextAllowed
                if allowed.isEmpty { break }
            }

            if allowed.isEmpty {
                if current.count >= 2 {
                    segments.append(current)
                }
                current.removeAll(keepingCapacity: true)
                continue
            }

            for (lo, hi) in allowed {
                guard hi - lo > epsilon else { continue }
                let segStart = lo <= epsilon ? start : interpolate(idx, lo)
                let segEnd = hi >= 1.0 - epsilon ? end : interpolate(idx, hi)

                if lo <= epsilon && !current.isEmpty {
                    current.append(segEnd)
                } else {
                    if current.count >= 2 {
                        segments.append(current)
                    }
                    current = [segStart, segEnd]
                }

                if hi < 1.0 - epsilon {
                    if current.count >= 2 {
                        segments.append(current)
                    }
                    current.removeAll(keepingCapacity: true)
                }
            }
        }

        if current.count >= 2 {
            segments.append(current)
        }
        return segments
    }

    fileprivate nonisolated static func clippedParameterRange(
        ax: Double, ay: Double, bx: Double, by: Double, radius: Double
    ) -> (lower: Double, upper: Double)? {
        let dx = bx - ax
        let dy = by - ay
        let a = dx * dx + dy * dy
        let c = ax * ax + ay * ay - radius * radius

        if a <= 1e-12 {
            return c <= 0.0 ? (0.0, 1.0) : nil
        }

        let b = 2.0 * (ax * dx + ay * dy)
        let discriminant = b * b - 4.0 * a * c
        guard discriminant > 0.0 else { return nil }

        let sqrtDisc = sqrt(discriminant)
        let t1 = (-b - sqrtDisc) / (2.0 * a)
        let t2 = (-b + sqrtDisc) / (2.0 * a)
        let lower = max(0.0, t1)
        let upper = min(1.0, t2)
        guard lower < upper else { return nil }
        return (lower, upper)
    }

    private static func interpolateCoordinate(
        _ start: RedactedGeoPoint,
        _ end: RedactedGeoPoint,
        t: Double
    ) -> RedactedGeoPoint {
        RedactedGeoPoint(
            latDeg: start.latDeg + (end.latDeg - start.latDeg) * t,
            lonDeg: start.lonDeg + (end.lonDeg - start.lonDeg) * t
        )
    }

    public nonisolated static func filterCells(
        _ cells: [FogCellInput],
        excluding zones: [NativeCircle],
        extraTrimMeters: Double? = nil
    ) -> [FogCellInput] {
        guard !zones.isEmpty else { return cells }
        let trimMeters = resolvePerExportTrimMeters(extraTrimMeters)
        return cells.filter { cell in
            !isCoordinate(
                RedactedGeoPoint(latDeg: cell.centerLat, lonDeg: cell.centerLon),
                insideAny: zones,
                extraRadiusMeters: trimMeters
            )
        }
    }

    public func makeMapViewport(context: TraVerseMapViewportContext, onSelectCoordinate: ((RedactedGeoPoint) -> Void)?) -> AnyView {
        #if canImport(MapLibre) && canImport(UIKit)
        return AnyView(LiveAtlasMapHost(provider: self, settings: context, select: onSelectCoordinate))
        #else
        return AnyView(OffscreenAtlasMask(provider: self, settings: context))
        #endif
    }

    func reloadExploredCells(nativeCore: any NativeCoreBridging, readIDs: @escaping @Sendable () async throws -> [UInt64]) async throws {
        self.nativeCore = nativeCore
        reloadID &+= 1
        let request = reloadID
        let zonesSnapshot = maskedPrivacyZones
        let trim = privacyTrimMeters
        let targetPrivacyRev = privacyZonesRevision
        let existingCache = resolvedCellsById
        let runner = nativeFogUnionRunner
        let nextCellsSig = cellsRevision &+ 1
        let privacySig = privacyZonesRevision &+ 1

        struct ReloadComputed {
            let updatedInputs: [FogCellInput]
            let newlyResolved: [FogCellResolved]
            let orderedResolved: [FogCellResolved]
            let batchCallCount: Int
            let deltaCount: Int
            let unmaskedUnion: FogUnionGeometry
            let maskedUnion: FogUnionGeometry?
            let usedNativeFogUnion: Bool
            let buildTimeUs: UInt64
        }

        let computed = try await Task.detached(priority: .userInitiated) { () throws -> ReloadComputed in
            let rawIds = try await readIDs()
            var seenIds = Set<UInt64>()
            seenIds.reserveCapacity(rawIds.count)
            var dedupIds: [UInt64] = []
            dedupIds.reserveCapacity(rawIds.count)
            var missingIds: [UInt64] = []
            for id in rawIds where seenIds.insert(id).inserted {
                dedupIds.append(id)
                if existingCache[id] == nil {
                    missingIds.append(id)
                }
            }

            var mergedCache = existingCache
            var newlyResolved: [FogCellResolved] = []
            var batchCalls = 0
            if !missingIds.isEmpty {
                do {
                    let batch = try nativeCore.batchResolveFogCells(missingIds)
                    batchCalls = 1
                    newlyResolved = batch
                    mergedCache.reserveCapacity(mergedCache.count + batch.count)
                    for item in batch {
                        mergedCache[item.cellId] = item
                    }
                } catch NativeCoreBridgeError.unavailable, NativeCoreBridgeError.missingSymbol {
                    // Fallback strictly for unit tests using FakeNativeCoreBridge without live native dylib.
                    newlyResolved.reserveCapacity(missingIds.count)
                    for id in missingIds {
                        let center = try nativeCore.cellToLatLng(id)
                        let res7 = try nativeCore.cellToParent(id, resolution: 7)
                        let res8 = (try? nativeCore.cellToParent(id, resolution: 8)) ?? res7
                        let item = FogCellResolved(
                            cellId: id,
                            res7Parent: res7,
                            res8Parent: res8,
                            centerLat: center.lat,
                            centerLon: center.lon
                        )
                        newlyResolved.append(item)
                        mergedCache[id] = item
                    }
                }
            }

            var updatedInputs: [FogCellInput] = []
            var orderedResolved: [FogCellResolved] = []
            updatedInputs.reserveCapacity(dedupIds.count)
            orderedResolved.reserveCapacity(dedupIds.count)
            for id in dedupIds {
                guard let resolved = mergedCache[id] else { continue }
                orderedResolved.append(resolved)
                updatedInputs.append(
                    FogCellInput(
                        cellId: resolved.cellId,
                        parentBucketId: resolved.res7Parent,
                        centerLat: resolved.centerLat,
                        centerLon: resolved.centerLon
                    )
                )
            }

            var usedNative = false
            var buildUs: UInt64 = 0
            let unmaskedUnion: FogUnionGeometry
            if let nativeBuilt = runner.build(
                nativeCore: nativeCore,
                resolvedCells: orderedResolved,
                privacyCircles: [],
                visibleBounds: nil,
                zoom: 14.0,
                cellsSignature: nextCellsSig,
                privacySignature: 1
            ) {
                unmaskedUnion = nativeBuilt.geometry
                usedNative = true
                buildUs = nativeBuilt.buildTimeUs
            } else {
                unmaskedUnion = FogUnionContourBuilder.build(cells: updatedInputs)
            }

            let maskedUnion: FogUnionGeometry?
            if zonesSnapshot.isEmpty {
                maskedUnion = nil
            } else {
                let nativeCircles = zonesSnapshot.map {
                    NativeFogPrivacyCircle(
                        effectiveLatDeg: $0.lat,
                        effectiveLonDeg: $0.lon,
                        effectiveRadiusMeters: $0.radiusMeters + trim
                    )
                }
                if let nativeMasked = runner.build(
                    nativeCore: nativeCore,
                    resolvedCells: orderedResolved,
                    privacyCircles: nativeCircles,
                    visibleBounds: nil,
                    zoom: 14.0,
                    cellsSignature: nextCellsSig,
                    privacySignature: privacySig &+ 17
                ) {
                    maskedUnion = nativeMasked.geometry
                } else {
                    let maskedForShare = LiveMapLibreViewportProvider.filterCells(updatedInputs, excluding: zonesSnapshot, extraTrimMeters: trim)
                    maskedUnion = FogUnionContourBuilder.build(cells: maskedForShare)
                }
            }

            return ReloadComputed(
                updatedInputs: updatedInputs,
                newlyResolved: newlyResolved,
                orderedResolved: orderedResolved,
                batchCallCount: batchCalls,
                deltaCount: missingIds.count,
                unmaskedUnion: unmaskedUnion,
                maskedUnion: maskedUnion,
                usedNativeFogUnion: usedNative,
                buildTimeUs: buildUs
            )
        }.value
        guard request == reloadID else { return }
        for item in computed.newlyResolved {
            resolvedCellsById[item.cellId] = item
        }
        lastBatchResolveCallCount = computed.batchCallCount
        lastBatchResolvedDeltaCount = computed.deltaCount
        lastFogUnionUsedNativeEngine = computed.usedNativeFogUnion
        lastFogUnionBuildTimeUs = computed.buildTimeUs
        guard computed.updatedInputs != cells else { return }
        cells = computed.updatedInputs
        resolvedCellsOrdered = computed.orderedResolved
        cellsRevision &+= 1
        fogCellsRevision &+= 1
        cachedUnmaskedFogUnion = (cellsRevision, computed.unmaskedUnion)
        if let maskedUnion = computed.maskedUnion, privacyZonesRevision == targetPrivacyRev {
            cachedMaskedFogUnion = (cellsRevision, targetPrivacyRev, maskedUnion)
        } else {
            cachedMaskedFogUnion = nil
        }
        if !liveSessionCells.isEmpty {
            scheduleCombinedLiveFogPrecompute()
        } else {
            combinedLivePrecomputeTask?.cancel()
            combinedLivePrecomputeTask = nil
            cachedCombinedLiveFogUnion = nil
        }
        revision &+= 1
    }

    /// Resolves persisted and live-session fog cells with accurate res7 AND res8 parents (delta-cached via `batchResolveFogCells`)
    /// so live cells in distinct res8 tiles inside the same res7 parent never collapse at zoom 8.5..11.
    internal func resolvedFogCellsForViewport(
        nativeCore: any NativeCoreBridging,
        maskPrivacyZones: Bool,
        includeLiveSessionCells: Bool
    ) -> [FogCellResolved] {
        var inputCells = resolvedCellsOrdered
        guard !maskPrivacyZones && includeLiveSessionCells && !liveSessionCells.isEmpty else {
            return inputCells
        }
        var seen = Set(inputCells.map(\.cellId))
        var pendingLive: [FogCellInput] = []
        pendingLive.reserveCapacity(liveSessionCells.count)
        for live in liveSessionCells where seen.insert(live.cellId).inserted {
            pendingLive.append(live)
        }
        guard !pendingLive.isEmpty else { return inputCells }

        let missingIds = pendingLive.map(\.cellId).filter { resolvedCellsById[$0] == nil }
        if !missingIds.isEmpty, let batchResolved = try? nativeCore.batchResolveFogCells(missingIds) {
            for item in batchResolved {
                resolvedCellsById[item.cellId] = item
            }
        }

        for live in pendingLive {
            if let cached = resolvedCellsById[live.cellId] {
                inputCells.append(cached)
            } else {
                let res8Parent = (try? nativeCore.cellToParent(live.cellId, resolution: 8)) ?? live.parentBucketId
                let res7Parent = (try? nativeCore.cellToParent(live.cellId, resolution: 7)) ?? live.parentBucketId
                let resolved = FogCellResolved(
                    cellId: live.cellId,
                    res7Parent: res7Parent,
                    res8Parent: res8Parent,
                    centerLat: live.centerLat,
                    centerLon: live.centerLon
                )
                resolvedCellsById[live.cellId] = resolved
                inputCells.append(resolved)
            }
        }
        return inputCells
    }

    /// Provides exact resolved H3 cells and privacy circles for `Macro58Layer`'s paired `R16F` SDF worker
    /// without prototype viewport-completeness or empty-privacy-circle restrictions (ADR-0007 §2.1).
    internal func macroSdfInputs(
        maskPrivacyZones: Bool,
        includeLiveSessionCells: Bool
    ) -> (
        nativeCore: (any NativeCoreBridging)?,
        resolvedCells: [FogCellResolved],
        privacyCircles: [NativeFogPrivacyCircle],
        cellsKey: FogCellsRevisionKey,
        privacyKey: FogPrivacyRevisionKey
    ) {
        let circles: [NativeFogPrivacyCircle]
        if maskPrivacyZones && !maskedPrivacyZones.isEmpty {
            circles = maskedPrivacyZones.map {
                NativeFogPrivacyCircle(
                    effectiveLatDeg: $0.lat,
                    effectiveLonDeg: $0.lon,
                    effectiveRadiusMeters: $0.radiusMeters + privacyTrimMeters
                )
            }
        } else {
            circles = []
        }
        let cellsKey = FogCellsRevisionKey(
            cellsRevision: cellsRevision,
            liveSessionCellsRevision: includeLiveSessionCells ? liveSessionCellsRevision : 0,
            includeLiveSessionCells: includeLiveSessionCells
        )
        let privacyKey = FogPrivacyRevisionKey(
            privacyMaskEpoch: maskPrivacyZones ? privacyMaskEpoch : 0,
            maskPrivacyZones: maskPrivacyZones
        )
        guard let nativeCore else {
            return (nil, [], circles, cellsKey, privacyKey)
        }
        let resolved = resolvedFogCellsForViewport(
            nativeCore: nativeCore,
            maskPrivacyZones: maskPrivacyZones,
            includeLiveSessionCells: includeLiveSessionCells
        )
        return (nativeCore, resolved, circles, cellsKey, privacyKey)
    }

    /// Viewport-windowed sharp-hex (`TV_FOG_UNION_STYLE_SHARP_HEX`, `CHAIKIN = 0`) union query for 10k-50k+ hexes
    /// with 0 per-frame H3 FFI calls.
    public func buildViewportSharpHexFogUnion(
        visibleBounds: GeoBoundingBox?,
        rawViewportBounds: NativeFogViewportBBox? = nil,
        zoom: Double,
        maskPrivacyZones: Bool,
        includeLiveSessionCells: Bool
    ) -> FogUnionGeometry {
        if let nativeCore, (!resolvedCellsOrdered.isEmpty || (!maskPrivacyZones && includeLiveSessionCells && !liveSessionCells.isEmpty)) {
            let inputCells = resolvedFogCellsForViewport(
                nativeCore: nativeCore,
                maskPrivacyZones: maskPrivacyZones,
                includeLiveSessionCells: includeLiveSessionCells
            )
            let circles: [NativeFogPrivacyCircle]
            if maskPrivacyZones && !maskedPrivacyZones.isEmpty {
                circles = maskedPrivacyZones.map {
                    NativeFogPrivacyCircle(
                        effectiveLatDeg: $0.lat,
                        effectiveLonDeg: $0.lon,
                        effectiveRadiusMeters: $0.radiusMeters + privacyTrimMeters
                    )
                }
            } else {
                circles = []
            }
            let sig = cellsRevision &* 31 &+ (includeLiveSessionCells ? liveSessionCellsRevision : 0) &+ 1
            let pSig = maskPrivacyZones ? (privacyZonesRevision &+ 101) : 1
            if let built = nativeFogUnionRunner.build(
                nativeCore: nativeCore,
                resolvedCells: inputCells,
                privacyCircles: circles,
                visibleBounds: visibleBounds,
                rawViewportBounds: rawViewportBounds,
                zoom: zoom,
                cellsSignature: sig,
                privacySignature: pSig
            ) {
                lastFogUnionUsedNativeEngine = true
                lastFogUnionBuildTimeUs = built.buildTimeUs
                return built.geometry
            }
        }
        return cachedOrBuildFogUnionGeometry(
            maskPrivacyZones: maskPrivacyZones,
            includeLiveSessionCells: includeLiveSessionCells
        )
    }

    func postcardFog(_ geometry: FogUnionGeometry, viewport: NativeFogViewportBBox?, zoom: Double) -> FogUnionGeometry {
        guard !maskedPrivacyZones.isEmpty else { return geometry }
        let zones = maskedPrivacyZones.map {
            NativeCircle(lat: $0.lat, lon: $0.lon, radiusMeters: $0.radiusMeters + privacyTrimMeters)
        }
        let bounds = SharpHexNativeFogUnionRunner.expandedViewportWithGuardBand(rawViewport: viewport)
        let visible = cells.filter { cell in
            (bounds.minLat...bounds.maxLat).contains(cell.centerLat) && FogViewportCoveragePolicy.containsLongitude(
                cell.centerLon, minLon: bounds.minLon, maxLon: bounds.maxLon
            )
        }
        // A rejected LOD parent can lose an eligible child even when other parents survive.
        let vertices = geometry.revealedHoles.reduce(0) { $0 + $1.count }
            + geometry.enclosedFogIslands.reduce(0) { $0 + $1.count }
        var budget = 250_000
        let needsExact = geometry.revealedHoles.contains { FogUnionContourBuilder.mayOverlap($0, zones: zones) }
            || visible.contains { cell in
                let center = RedactedGeoPoint(latDeg: cell.centerLat, lonDeg: cell.centerLon)
                guard !Self.isCoordinate(center, insideAny: zones) else { return false }
                budget -= vertices
                return budget < 0 || !FogUnionContourBuilder.contains(center, in: geometry)
            }
        let safe = needsExact ? FogUnionContourBuilder.build(cells: visible, excluding: zones) : geometry
        return safe.protectingFrontier(against: zones, zoom: zoom)
    }

    func makeController(excludesPrivacyZones: Bool = false) throws -> MapFogEngineController {
        let controller = try MapFogEngineController()
        let initialCells = excludesPrivacyZones ? Self.filterCells(cells, excluding: maskedPrivacyZones) : cells
        try controller.setExploredCells(initialCells)
        return controller
    }

    #if canImport(UIKit)
    static func renderPostcardSnapshot(bounds: CGRect, draw: () -> Bool) -> UIImage? {
        var rendered = false
        let image = UIGraphicsImageRenderer(bounds: bounds).image { _ in rendered = draw() }
        return rendered ? image : nil
    }
    #endif

    #if canImport(MapLibre) && canImport(UIKit)
    private func revokePostcard() {
        readyPostcard.send(nil)
        latestPostcardMapView?.isHidden = true
    }

    fileprivate func awaitPostcardFrame(on map: MLNMapView) {
        if map === latestPostcardMapView { readyPostcard.send(nil) }
    }

    fileprivate func acceptPostcard(_ frame: PostcardFrame, on map: MLNMapView, cover: UIView) {
        guard map === latestPostcardMapView, cover.superview === map,
              frame.acceptsIdle(on: map, revision: revision),
              frame.matchesProjection(zoom: map.zoomLevel, pitch: Double(map.camera.pitch)),
              !map.isHidden, map.bounds.width > 1, map.bounds.height > 1,
              maskedPrivacyZones.isEmpty || (frame.masked && frame.fogVisible) else { return }
        guard postcardMaskIsCurrent() else {
            waitingForPostcardMask = true
            return
        }
        guard map === latestPostcardMapView, !map.isHidden, frame.revision == revision,
              frame.matchesProjection(zoom: map.zoomLevel, pitch: Double(map.camera.pitch)) else { return }
        waitingForPostcardMask = false
        cover.removeFromSuperview()
        readyPostcard.send(frame)
    }

    var currentPostcardFrame: PostcardFrame? {
        guard let frame = readyPostcard.value, let map = latestPostcardMapView,
              map.window != nil, !map.isHidden, map.bounds.width > 1, map.bounds.height > 1,
              frame.matchesProjection(zoom: map.zoomLevel, pitch: Double(map.camera.pitch)),
              frame.acceptsIdle(on: map, revision: revision) else { return nil }
        return frame
    }

    func validatePostcard(_ frame: PostcardFrame) -> Bool {
        guard currentPostcardFrame == frame else { return false }
        guard postcardMaskIsCurrent() else {
            revokePostcard()
            postcardRetry &+= 1
            return false
        }
        return currentPostcardFrame == frame
    }

    public func capturePostcardSnapshotImage() -> UIImage? {
        guard let frame = currentPostcardFrame, validatePostcard(frame),
              let map = latestPostcardMapView else { return nil }
        let snapshot = Self.renderPostcardSnapshot(bounds: map.bounds) {
            map.drawHierarchy(in: map.bounds, afterScreenUpdates: true)
        }
        guard currentPostcardFrame == frame else { return nil }
        if snapshot == nil {
            revokePostcard()
            postcardRetry &+= 1
        }
        return snapshot
    }

    public func capturePostcardSnapshotAsync(
        theme: TvTheme,
        size: CGSize = CGSize(width: 540, height: 960),
        zoom: Double = 13.0,
        privacyZoneMasked: Bool = true
    ) async -> UIImage? {
        guard let styleJson = try? OfflineAtlasStyle.json(
            basemap: basemap,
            packBBox: packBBox,
            overviewBasemap: overviewBasemap,
            theme: theme,
            relief: false
        ) else {
            return nil
        }
        let tempStyleURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("traverse-postcard-style-\(UUID().uuidString).json")
        guard (try? Data(styleJson.utf8).write(to: tempStyleURL, options: .atomic)) != nil else {
            return nil
        }

        let camera = MLNMapCamera(
            lookingAtCenter: CLLocationCoordinate2D(latitude: center.latDeg, longitude: center.lonDeg),
            altitude: MLNAltitudeForZoomLevel(zoom, 0.0, center.latDeg, size),
            pitch: 0.0,
            heading: 0.0
        )
        let options = MLNMapSnapshotOptions(styleURL: tempStyleURL, camera: camera, size: size)
        options.zoomLevel = zoom
        options.scale = 2.0
        options.showsLogo = false

        let shouldMask = Self.shouldMaskPrivacyZones(
            style: .sharePostcard,
            privacyZoneMasked: privacyZoneMasked
        )
        let cached = cachedOrBuildFogUnionGeometry(maskPrivacyZones: shouldMask, includeLiveSessionCells: false)
        let fogGeo = shouldMask ? postcardFog(cached, viewport: nil, zoom: zoom) : cached
        guard let routeSegments = PostcardRouteMask.segments(
            route, zones: shouldMask ? maskedPrivacyZones : [], trim: privacyTrimMeters, zoom: zoom
        ) else {
            try? FileManager.default.removeItem(at: tempStyleURL)
            return nil
        }

        let delegate = Cartography35SnapshotterDelegate(
            theme: theme,
            fogGeo: fogGeo,
            routeSegments: routeSegments
        )
        let snapshotter = MLNMapSnapshotter(options: options)
        snapshotter.delegate = delegate

        return await withCheckedContinuation { continuation in
            snapshotter.start { snapshot, _ in
                _ = snapshotter
                _ = delegate
                try? FileManager.default.removeItem(at: tempStyleURL)
                continuation.resume(returning: snapshot?.image)
            }
        }
    }
    #endif
}

private struct OffscreenAtlasMask: View {
    private struct Frame: Equatable {
        let size: CGSize
        let revision: UInt64
    }

    @ObservedObject var provider: LiveMapLibreViewportProvider
    let settings: TraVerseMapViewportContext
    @State private var mask: CGImage?

    var body: some View {
        GeometryReader { proxy in
            settings.mapFogTokens.fog.color
                .mask {
                    if let mask { Image(decorative: mask, scale: 1).resizable().luminanceToAlpha() }
                    else { Rectangle() }
                }
                .task(id: Frame(size: proxy.size, revision: provider.revision)) {
                    let center = provider.center
                    let bounds = GeoBoundingBox(minLat: center.latDeg - 0.01, maxLat: center.latDeg + 0.01,
                        minLon: center.lonDeg - 0.02, maxLon: center.lonDeg + 0.02)
                    let pixels = (width: max(1, Int(proxy.size.width)), height: max(1, Int(proxy.size.height)))
                    let renderer = try? OffscreenFogSnapshotRenderer()
                    let shouldMaskPrivacy = LiveMapLibreViewportProvider.shouldMaskPrivacyZones(
                        style: settings.style,
                        privacyZoneMasked: settings.privacyZoneMasked
                    )
                    let effectiveCells = shouldMaskPrivacy
                        ? LiveMapLibreViewportProvider.filterCells(provider.cells, excluding: provider.maskedPrivacyZones)
                        : provider.cells
                    guard let geometry = try? renderer?.renderSnapshot(maskedCells: effectiveCells, maskedCorridors: [],
                        viewport: bounds, zoom: 14, pixelSize: pixels).geometry,
                          let controller = try? provider.makeController(excludesPrivacyZones: shouldMaskPrivacy) else { return }
                    _ = controller.updateFogGeometry(buffer: geometry, dirtyRegion: bounds, viewportPixels: pixels)
                    guard let texture = controller.latestVisibilityTexture,
                          let image = CIImage(mtlTexture: texture, options: nil) else { return }
                    mask = CIContext().createCGImage(image, from: image.extent)
                }
        }
    }
}

struct ElevationSyncSignature: Equatable, Sendable {
    let styleToken: UInt
    let themeKey: String
    let zoomBucket: Int
    let pitchBucket: Int
    let maxSlopeBucket: Int
    let heightFactorBucket: Int
    let usesGpuMacroDeck: Bool
    let macroLayerActive: Bool

    static let zoomStep: Double = 0.02
    static let pitchStepDeg: Double = 0.25
    static let maxSlopeStep: Double = 0.02
    static let heightFactorEpsilon: Double = 0.002

    init(
        styleToken: UInt,
        themeKey: String,
        zoom: Double,
        pitch: Double,
        maxSlope: Double,
        heightFactor: Double,
        usesGpuMacroDeck: Bool,
        macroLayerActive: Bool
    ) {
        self.styleToken = styleToken
        self.themeKey = themeKey
        self.zoomBucket = zoom.isFinite
            ? Int((min(max(zoom, -64.0), 64.0) / Self.zoomStep).rounded())
            : Int.min
        self.pitchBucket = pitch.isFinite
            ? Int((min(max(pitch, -90.0), 90.0) / Self.pitchStepDeg).rounded())
            : Int.min
        self.maxSlopeBucket = maxSlope.isFinite
            ? Int((min(max(maxSlope, 0.0), 100.0) / Self.maxSlopeStep).rounded())
            : Int.max
        self.heightFactorBucket = heightFactor.isFinite
            ? Int((min(max(heightFactor, 0.0), 10.0) / Self.heightFactorEpsilon).rounded())
            : Int.min
        self.usesGpuMacroDeck = usesGpuMacroDeck
        self.macroLayerActive = macroLayerActive
    }
}

struct DeckPatternCacheKey: Equatable, Sendable {
    let plateauIndex: Int
    let usesGpuMacroDeck: Bool
}

struct ElevationSyncDecision: Equatable, Sendable {
    let shouldSyncDecks: Bool
    let shouldUpdateBuildings: Bool
}

struct ElevationSyncCache: Sendable {
    private(set) var lastSignature: ElevationSyncSignature?
    private(set) var lastBuildingsStyleToken: UInt?
    private(set) var lastBuildingsHeightFactor: Double?
    private(set) var lastDeckPatterns: [String: DeckPatternCacheKey] = [:]

    mutating func invalidate() {
        lastSignature = nil
        lastBuildingsStyleToken = nil
        lastBuildingsHeightFactor = nil
        lastDeckPatterns.removeAll(keepingCapacity: true)
    }

    mutating func invalidateDeckPattern(layerID: String) {
        lastDeckPatterns.removeValue(forKey: layerID)
    }

    mutating func evaluate(
        signature: ElevationSyncSignature,
        rawHeightFactor: Double,
        allowBuildingsUpdate: Bool
    ) -> ElevationSyncDecision {
        let styleChanged = lastSignature?.styleToken != signature.styleToken
        if styleChanged {
            lastDeckPatterns.removeAll(keepingCapacity: true)
            lastBuildingsStyleToken = nil
            lastBuildingsHeightFactor = nil
        }

        let shouldUpdateBuildings: Bool
        if allowBuildingsUpdate {
            if lastBuildingsStyleToken != signature.styleToken {
                shouldUpdateBuildings = true
            } else if let prev = lastBuildingsHeightFactor {
                shouldUpdateBuildings = (prev == 0.0) != (rawHeightFactor == 0.0)
                    || abs(prev - rawHeightFactor) >= ElevationSyncSignature.heightFactorEpsilon
            } else {
                shouldUpdateBuildings = true
            }
        } else {
            shouldUpdateBuildings = false
        }

        let shouldSyncDecks = (lastSignature != signature)
        if shouldSyncDecks {
            lastSignature = signature
        }
        if shouldUpdateBuildings {
            lastBuildingsStyleToken = signature.styleToken
            lastBuildingsHeightFactor = rawHeightFactor
        }
        return ElevationSyncDecision(
            shouldSyncDecks: shouldSyncDecks,
            shouldUpdateBuildings: shouldUpdateBuildings
        )
    }

    mutating func shouldAssignPattern(
        layerID: String,
        plateauIndex: Int,
        usesGpuMacroDeck: Bool
    ) -> Bool {
        let key = DeckPatternCacheKey(plateauIndex: plateauIndex, usesGpuMacroDeck: usesGpuMacroDeck)
        if lastDeckPatterns[layerID] == key {
            return false
        }
        lastDeckPatterns[layerID] = key
        return true
    }
}

#if canImport(MapLibre) && canImport(UIKit)
@preconcurrency import MapLibre

extension MLNMapView: AtlasTitleRenderSource {
    var isAtlasMapVisible: Bool { window != nil }

    var atlasBasemapURL: URL? {
        (style?.source(withIdentifier: "basemap") as? MLNVectorTileSource)?.configurationURL
    }
}

#if DEBUG
private enum DebugMapCameraOverride {
    private static func argDouble(_ flag: String) -> Double? {
        let args = ProcessInfo.processInfo.arguments
        guard let idx = args.firstIndex(of: flag), idx + 1 < args.count else { return nil }
        return Double(args[idx + 1])
    }

    static var coordinate: RedactedGeoPoint? {
        guard let lat = argDouble("--qa-lat"), let lon = argDouble("--qa-lon") else { return nil }
        return RedactedGeoPoint(latDeg: lat, lonDeg: lon)
    }

    static var zoom: Double? { argDouble("--qa-zoom") }
    static var pitch: Double? { argDouble("--qa-pitch") }
}
#endif

@MainActor
private final class Cartography35SnapshotterDelegate: NSObject, @preconcurrency MLNMapSnapshotterDelegate {
    let theme: TvTheme
    let fogGeo: FogUnionGeometry
    let routeSegments: [[RedactedGeoPoint]]

    init(theme: TvTheme, fogGeo: FogUnionGeometry, routeSegments: [[RedactedGeoPoint]]) {
        self.theme = theme
        self.fogGeo = fogGeo
        self.routeSegments = routeSegments
    }

    func mapSnapshotter(_ snapshotter: MLNMapSnapshotter, didFinishLoading style: MLNStyle) {
        Cartography35PatternAtlas.registerImages(on: style, theme: theme)
        Cartography35FogStyleApplier.applyFogLayers(
            on: style,
            fogGeo: fogGeo,
            theme: theme
        )
        Cartography35FogStyleApplier.applyPostcardRouteLayers(
            on: style,
            routeSegments: routeSegments,
            theme: theme
        )
    }
}

@MainActor
enum Cartography35FogStyleApplier {
    static func plateauIndex(localHeights: [Double], plateau: Double) -> Int {
        if plateau > 0 {
            return localHeights.indices.dropFirst().first { localHeights[$0] >= plateau - 1e-4 }
                ?? max(1, localHeights.count - 1)
        }
        return 1
    }

    static func cloudDeckPatternObject(
        deck: MapElevation.Deck,
        localHeights: [Double],
        plateau: Double,
        usesGpuMacroDeck: Bool
    ) -> Any {
        let fullPattern: String
        switch deck {
        case .macro:
            return Cartography35PatternAtlas.cloudMacroImageId
        case .crown:
            fullPattern = Cartography35PatternAtlas.cloudCrownImageId
        case .micro:
            fullPattern = Cartography35PatternAtlas.cloudMicroImageId
        }
        guard usesGpuMacroDeck else {
            return fullPattern
        }
        let band: [Any] = ["coalesce", ["get", "band"], "ground"]
        let featherCount = Cartography35PatternAtlas.cloudFeatherLevels.count
        // INVARIANT: Only flat plateau bands (Δz == 0) carry non-zero cloud alpha when Macro58Layer covers 0..216 m.
        let plateauIndex = Self.plateauIndex(localHeights: localHeights, plateau: plateau)
        var pattern: [Any] = ["case", ["==", band, "world"], fullPattern, ["==", band, "ground"], fullPattern]
        for index in localHeights.indices {
            let imageName: String
            if index < plateauIndex {
                imageName = Cartography35PatternAtlas.cloudClearImageId
            } else {
                let step = index - plateauIndex
                if step < featherCount {
                    imageName = deck == .crown
                        ? Cartography35PatternAtlas.cloudCrownFeatherImageId(level: step)
                        : Cartography35PatternAtlas.cloudMicroFeatherImageId(level: step)
                } else {
                    imageName = fullPattern
                }
            }
            pattern.append(contentsOf: [["==", band, String(index)], imageName] as [Any])
        }
        pattern.append(fullPattern)
        return pattern
    }

    #if canImport(Metal) && canImport(MetalKit)
    static func shouldUseGpuMacroDeck(
        live: Bool,
        theme: TvTheme,
        isPreview: Bool,
        styleKind: TraVerseMapBackdropStyle,
        zoom: Double,
        style: MLNStyle,
        macroLayer: Macro58Layer? = nil
    ) -> Bool {
        guard live,
              theme.mode != .sunlightHud,
              !isPreview,
              styleKind != .sharePostcard,
              zoom >= SharpHexNativeFogUnionRunner.streetDetailMinZoom,
              let activeLayer = style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMacroLayerId) as? Macro58Layer,
              (macroLayer == nil || activeLayer === macroLayer),
              activeLayer.hasValidMacroDeckFrame else {
            return false
        }
        return true
    }
    #endif

    static func syncElevation(
        on style: MLNStyle,
        model: MapElevation,
        zoom: Double,
        updateBuildings: Bool,
        updateDecks: Bool = true,
        usesGpuMacroDeck: Bool = false,
        cache: UnsafeMutablePointer<ElevationSyncCache>? = nil
    ) {
        let instant = MLNTransition(duration: 0, delay: 0)
        if updateBuildings,
           let buildings = style.layer(withIdentifier: FogLayerZOrderPolicy.buildings3DLayerId) as? MLNFillExtrusionStyleLayer {
            buildings.fillExtrusionHeightTransition = instant
            buildings.fillExtrusionBaseTransition = instant
            buildings.fillExtrusionHeight = NSExpression(mglJSONObject: model.buildingExpression(base: false))
            buildings.fillExtrusionBase = NSExpression(mglJSONObject: model.buildingExpression(base: true))
        }
        guard updateDecks else { return }
        let gpuMacroActive: Bool = {
            #if canImport(Metal) && canImport(MetalKit)
            guard usesGpuMacroDeck,
                  let activeMacro = style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMacroLayerId) as? Macro58Layer else {
                return false
            }
            return activeMacro.hasValidMacroDeckFrame
            #else
            return false
            #endif
        }()
        for deck in MapElevation.Deck.allCases {
            guard let layer = style.layer(withIdentifier: deck.layerID) as? MLNFillExtrusionStyleLayer else { continue }
            layer.fillExtrusionHeightTransition = instant
            layer.fillExtrusionBaseTransition = instant
            let band: [Any] = ["coalesce", ["get", "band"], "ground"]
            let plateau = model.height(deck, zoom: zoom)
            let localHeights = CloudBands.clearances.map { model.localHeight(deck, zoom: zoom, clearanceM: $0) }
            var height: [Any] = ["case", ["==", band, "world"], plateau]
            for (index, h) in localHeights.enumerated() {
                height.append(contentsOf: [["==", band, String(index)], h] as [Any])
            }
            height.append(0)
            layer.fillExtrusionHeight = NSExpression(mglJSONObject: height)
            layer.fillExtrusionBase = NSExpression(mglJSONObject: ["*", TvMapElevation.deckBaseRatio, height])
            if deck == .crown || deck == .micro {
                let pIndex = Self.plateauIndex(localHeights: localHeights, plateau: plateau)
                let shouldAssign = cache?.pointee.shouldAssignPattern(
                    layerID: deck.layerID,
                    plateauIndex: pIndex,
                    usesGpuMacroDeck: gpuMacroActive
                ) ?? true
                if shouldAssign {
                    layer.fillExtrusionPatternTransition = instant
                    let patternObj = cloudDeckPatternObject(
                        deck: deck,
                        localHeights: localHeights,
                        plateau: plateau,
                        usesGpuMacroDeck: gpuMacroActive
                    )
                    if let constantName = patternObj as? String {
                        layer.fillExtrusionPattern = NSExpression(forConstantValue: constantName)
                    } else {
                        layer.fillExtrusionPattern = NSExpression(mglJSONObject: patternObj)
                    }
                }
            } else if deck == .macro {
                let shouldAssign = cache?.pointee.shouldAssignPattern(
                    layerID: deck.layerID,
                    plateauIndex: -1,
                    usesGpuMacroDeck: false
                ) ?? true
                if shouldAssign {
                    layer.fillExtrusionPattern = NSExpression(forConstantValue: Cartography35PatternAtlas.cloudMacroImageId)
                }
            }
        }
    }

    static func insertGroundedLayer(
        _ layer: MLNStyleLayer,
        in style: MLNStyle,
        before preferredIds: [String] = []
    ) {
        let layerIds = style.layers.map(\.identifier)
        if let anchorId = FogLayerZOrderPolicy.lowestGroundedAnchorLayerId(in: layerIds, before: preferredIds),
           let anchorLayer = style.layer(withIdentifier: anchorId) {
            style.insertLayer(layer, below: anchorLayer)
        } else {
            style.addLayer(layer)
        }
    }

    static func insertXrayRouteLayer(
        _ layer: MLNStyleLayer,
        in style: MLNStyle,
        before extraUpperIds: [String] = []
    ) {
        let layerIds = style.layers.map(\.identifier)
        if let anchorId = FogLayerZOrderPolicy.lowestXrayRouteUpperAnchorLayerId(in: layerIds, before: extraUpperIds),
           let anchorLayer = style.layer(withIdentifier: anchorId) {
            style.insertLayer(layer, below: anchorLayer)
        } else {
            style.addLayer(layer)
        }
    }

    static func applyFogLayers(
        on style: MLNStyle,
        fogGeo: FogUnionGeometry,
        theme: TvTheme,
        tuning: Cartography35CloudTuning? = nil,
        frame: MapCameraProjectionLayer.Frame? = nil,
        live: Bool = false,
        macroOverride: MLNStyleLayer? = nil,
        usesGpuMacroDeck: Bool = false,
        deckShapeOverride: MLNShape? = nil,
        preserveExistingDeckShape: Bool = false
    ) {
        let resolvedTuning = tuning ?? Cartography35CloudTuning.resolve(for: theme)
        if style.image(forName: Cartography35PatternAtlas.cloudGroundShadowImageId) == nil
            || style.image(forName: Cartography35PatternAtlas.cloudMacroImageId) == nil
            || style.image(forName: Cartography35PatternAtlas.cloudCrownImageId) == nil
            || style.image(forName: Cartography35PatternAtlas.cloudMicroImageId) == nil
            || style.image(forName: Cartography35PatternAtlas.cloudClearImageId) == nil {
            Cartography35PatternAtlas.registerImages(on: style, theme: theme, tuning: resolvedTuning)
        }
        for legacyId in [
            VectorFogLayerPolicy.legacyFogFillLayerId,
            VectorFogLayerPolicy.legacyFogHexFacetLayerId,
            VectorFogLayerPolicy.legacyFogFrontierHaloLayerId,
            VectorFogLayerPolicy.legacyFogFrontierStrokeLayerId,
        ] {
            if let legacy = style.layer(withIdentifier: legacyId) {
                style.removeLayer(legacy)
            }
        }

        var worldCoords = [
            CLLocationCoordinate2D(latitude: -85.0, longitude: -180.0),
            CLLocationCoordinate2D(latitude: -85.0, longitude: 180.0),
            CLLocationCoordinate2D(latitude: 85.0, longitude: 180.0),
            CLLocationCoordinate2D(latitude: 85.0, longitude: -180.0),
            CLLocationCoordinate2D(latitude: -85.0, longitude: -180.0),
        ]
        let holePolygons: [MLNPolygon] = fogGeo.revealedHoles.compactMap { ring in
            guard ring.count >= 4 else { return nil }
            var coords = ring.map { CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg) }
            return MLNPolygon(coordinates: &coords, count: UInt(coords.count))
        }
        let worldFogPolygon = MLNPolygon(
            coordinates: &worldCoords,
            count: UInt(worldCoords.count),
            interiorPolygons: holePolygons.isEmpty ? nil : holePolygons
        )
        var fogPolygons: [MLNPolygon] = [worldFogPolygon]
        for island in fogGeo.enclosedFogIslands where island.count >= 4 {
            var coords = island.map { CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg) }
            fogPolygons.append(MLNPolygon(coordinates: &coords, count: UInt(coords.count)))
        }
        let fogFillShape: MLNShape = fogPolygons.count == 1
            ? fogPolygons[0]
            : MLNMultiPolygon(polygons: fogPolygons)

        let frontierPolylines: [MLNPolyline] = fogGeo.frontierRings.compactMap { ring in
            guard ring.count >= 4 else { return nil }
            var coords = ring.map { CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg) }
            return MLNPolyline(coordinates: &coords, count: UInt(coords.count))
        }
        let frontierShape: MLNShape = frontierPolylines.isEmpty
            ? MLNShapeCollection(shapes: [])
            : (frontierPolylines.count == 1 ? frontierPolylines[0] : MLNMultiPolyline(polylines: frontierPolylines))

        let facetPolylines: [MLNPolyline] = fogGeo.internalFacetSegments.compactMap { seg in
            guard seg.count >= 2 else { return nil }
            var coords = seg.map { CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg) }
            return MLNPolyline(coordinates: &coords, count: UInt(coords.count))
        }
        let facetShape: MLNShape = facetPolylines.isEmpty
            ? MLNShapeCollection(shapes: [])
            : (facetPolylines.count == 1 ? facetPolylines[0] : MLNMultiPolyline(polylines: facetPolylines))

        if let existingFillSource = style.source(withIdentifier: VectorFogLayerPolicy.fogFillSourceId) as? MLNShapeSource {
            existingFillSource.shape = fogFillShape
        } else {
            style.addSource(MLNShapeSource(identifier: VectorFogLayerPolicy.fogFillSourceId, shape: fogFillShape, options: [.simplificationTolerance: 0]))
        }
        if let existingFacetSource = style.source(withIdentifier: VectorFogLayerPolicy.fogHexFacetSourceId) as? MLNShapeSource {
            existingFacetSource.shape = facetShape
        } else {
            style.addSource(MLNShapeSource(identifier: VectorFogLayerPolicy.fogHexFacetSourceId, shape: facetShape, options: nil))
        }
        if let existingFrontierSource = style.source(withIdentifier: VectorFogLayerPolicy.fogFrontierSourceId) as? MLNShapeSource {
            existingFrontierSource.shape = frontierShape
        } else {
            style.addSource(MLNShapeSource(identifier: VectorFogLayerPolicy.fogFrontierSourceId, shape: frontierShape, options: nil))
        }

        let isSunlight = theme.mode == .sunlightHud
        let useGroundShadow = VectorFogLayerPolicy.usesGroundShadowPattern(for: theme, tuning: resolvedTuning)
        let anchorLayer: MLNStyleLayer? = {
            let layerIds = style.layers.map(\.identifier)
            guard let anchorId = FogLayerZOrderPolicy.lowestAnchorLayerId(in: layerIds) else { return nil }
            return style.layer(withIdentifier: anchorId)
        }()

        let baseFogColor: UIColor = .init(theme.colors.mapFogFill)
        let fogRgbColor = baseFogColor.withAlphaComponent(1.0)
        let fogOpacity = VectorFogLayerPolicy.fogFillOpacity(for: theme)

        let baseStrokeColor: UIColor = .init(theme.colors.mapFrontierStroke)
        let strokeRgbColor = baseStrokeColor.withAlphaComponent(1.0)
        let strokeOpacity = VectorFogLayerPolicy.frontierStrokeOpacity(for: theme)

        let baseBloomColor: UIColor = .init(theme.colors.mapFogFrontierBloom)
        let bloomRgbColor = baseBloomColor.withAlphaComponent(1.0)
        let bloomOpacity = VectorFogLayerPolicy.frontierHaloOpacity(for: theme)

        let baseMistRimColor: UIColor = .init(theme.colors.mapFogCloudRim)
        let mistRimRgbColor = baseMistRimColor.withAlphaComponent(1.0)
        let mistRimOpacity = VectorFogLayerPolicy.frontierMistOuterOpacity(for: theme)

        let miterLimit = VectorFogLayerPolicy.frontierMiterLimit(for: theme)
        let macroOpacity = VectorFogLayerPolicy.cloudMacroOpacity(for: theme)
        let crownOpacity = VectorFogLayerPolicy.cloudCrownOpacity(for: theme, tuning: resolvedTuning)
        let microMaxOpacity = VectorFogLayerPolicy.cloudMicroMaxOpacity(for: theme)
        let facetOpacity = VectorFogLayerPolicy.hexFacetOpacity(for: theme)

        // 0. Interior H3 hex facets grounded strictly BELOW buildings-3d (hidden below z12.2 and in Sunlight HUD)
        let facetWidthExpr = NSExpression(
            forMLNInterpolating: .zoomLevelVariable,
            curveType: .linear,
            parameters: nil,
            stops: NSExpression(forConstantValue: [
                VectorFogLayerPolicy.hexFacetMinZoom(for: theme): NSNumber(value: VectorFogLayerPolicy.hexFacetWidthMin(for: theme)),
                17.0: NSNumber(value: VectorFogLayerPolicy.hexFacetWidthMax(for: theme)),
            ])
        )
        let facetOpacityExpr = NSExpression(
            forMLNInterpolating: .zoomLevelVariable,
            curveType: .linear,
            parameters: nil,
            stops: NSExpression(forConstantValue: [
                VectorFogLayerPolicy.hexFacetFadeStartZoom: NSNumber(value: 0.0),
                VectorFogLayerPolicy.hexFacetMinZoom(for: theme): NSNumber(value: facetOpacity),
            ])
        )
        if let facetLayer = style.layer(withIdentifier: VectorFogLayerPolicy.fogHexFacetLayerId) as? MLNLineStyleLayer {
            facetLayer.isVisible = !isSunlight && facetOpacity > 0.0
            facetLayer.lineColor = NSExpression(forConstantValue: strokeRgbColor)
            facetLayer.lineOpacity = facetOpacityExpr
            facetLayer.lineWidth = facetWidthExpr
            facetLayer.lineJoin = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineJoin)
            facetLayer.lineCap = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineCap)
        } else if let facetSource = style.source(withIdentifier: VectorFogLayerPolicy.fogHexFacetSourceId) {
            let facetLayer = MLNLineStyleLayer(identifier: VectorFogLayerPolicy.fogHexFacetLayerId, source: facetSource)
            facetLayer.isVisible = !isSunlight && facetOpacity > 0.0
            facetLayer.lineColor = NSExpression(forConstantValue: strokeRgbColor)
            facetLayer.lineOpacity = facetOpacityExpr
            facetLayer.lineWidth = facetWidthExpr
            facetLayer.lineJoin = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineJoin)
            facetLayer.lineCap = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineCap)
            if let buildings3dLayer = style.layer(withIdentifier: FogLayerZOrderPolicy.buildings3DLayerId) {
                style.insertLayer(facetLayer, below: buildings3dLayer)
            } else if let waterLabelLayer = style.layer(withIdentifier: "water-name-line") {
                style.insertLayer(facetLayer, below: waterLabelLayer)
            } else if let anchorLayer {
                style.insertLayer(facetLayer, below: anchorLayer)
            } else {
                style.addLayer(facetLayer)
            }
        }

        // 1. Plane 0 (z = 0 m): fog-veil-base (ground Rayleigh veil + detached 135-deg SE street shadows; flat fillColor in Sunlight HUD or parallaxLayers < 2)
        if let existingVeil = style.layer(withIdentifier: VectorFogLayerPolicy.fogFillLayerId),
           !(existingVeil is MLNFillStyleLayer) {
            style.removeLayer(existingVeil)
        }
        if let veilLayer = style.layer(withIdentifier: VectorFogLayerPolicy.fogFillLayerId) as? MLNFillStyleLayer {
            if useGroundShadow {
                veilLayer.fillPattern = NSExpression(forConstantValue: Cartography35PatternAtlas.cloudGroundShadowImageId)
                veilLayer.fillOpacity = NSExpression(forConstantValue: NSNumber(value: 1.0))
            } else {
                veilLayer.fillPattern = nil
                veilLayer.fillColor = NSExpression(forConstantValue: fogRgbColor)
                veilLayer.fillOpacity = NSExpression(forConstantValue: NSNumber(value: fogOpacity))
            }
        } else if let fillSource = style.source(withIdentifier: VectorFogLayerPolicy.fogFillSourceId) {
            let veilLayer = MLNFillStyleLayer(identifier: VectorFogLayerPolicy.fogFillLayerId, source: fillSource)
            if useGroundShadow {
                veilLayer.fillPattern = NSExpression(forConstantValue: Cartography35PatternAtlas.cloudGroundShadowImageId)
                veilLayer.fillOpacity = NSExpression(forConstantValue: NSNumber(value: 1.0))
            } else {
                veilLayer.fillColor = NSExpression(forConstantValue: fogRgbColor)
                veilLayer.fillOpacity = NSExpression(forConstantValue: NSNumber(value: fogOpacity))
            }
            if let anchorLayer {
                style.insertLayer(veilLayer, below: anchorLayer)
            } else {
                style.addLayer(veilLayer)
            }
        }

        // 2-4. Planes 1..3 (macro / crown / micro): coupled Macro58Layer GPU deck or vector FillExtrusion fallback.
        if let veil = style.layer(withIdentifier: VectorFogLayerPolicy.fogFillLayerId) {
            let deckSourceId = VectorFogLayerPolicy.deckSourceId
            let existingDeckSource = style.source(withIdentifier: deckSourceId) as? MLNShapeSource
            let deckShape: MLNShape
            if let deckShapeOverride {
                deckShape = deckShapeOverride
            } else if preserveExistingDeckShape, let existingShape = existingDeckSource?.shape {
                deckShape = existingShape
            } else if !live || isSunlight {
                deckShape = fogFillShape
            } else if fogGeo.revealedHoles.isEmpty && fogGeo.enclosedFogIslands.isEmpty {
                deckShape = CloudBands.shape(fogGeo) ?? fogFillShape
            } else {
                #if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
                deckShape = CloudBands.shape(fogGeo) ?? fogFillShape
                #else
                // Non-blocking fallback on @MainActor until background CloudBands finishes (M0 == 0 preserved).
                deckShape = fogFillShape
                #endif
            }
            let deckSource: MLNShapeSource
            if let current = existingDeckSource {
                if current.shape !== deckShape {
                    current.shape = deckShape
                }
                deckSource = current
            } else {
                deckSource = MLNShapeSource(identifier: deckSourceId, shape: deckShape, options: [.simplificationTolerance: 0])
                style.addSource(deckSource)
            }
            #if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
            (macroOverride as? Macro58Layer)?.record58(fogFillShape, facetShape, frontierShape, deckShape, shadow: useGroundShadow)
            #endif
            var anchor = veil
            for deck in MapElevation.Deck.allCases {
                if deck == .macro, let replacement = macroOverride {
                    if let prior = style.layer(withIdentifier: deck.layerID), prior !== replacement {
                        style.removeLayer(prior)
                    }
                    if style.layer(withIdentifier: deck.layerID) == nil {
                        style.insertLayer(replacement, above: anchor)
                    }
                    replacement.isVisible = !isSunlight && resolvedTuning.is3DCloudStackEnabled
                    anchor = replacement
                    continue
                }
                if let prior = style.layer(withIdentifier: deck.layerID), !(prior is MLNFillExtrusionStyleLayer) {
                    style.removeLayer(prior)
                }
                let layer: MLNFillExtrusionStyleLayer
                if let current = style.layer(withIdentifier: deck.layerID) as? MLNFillExtrusionStyleLayer {
                    layer = current
                } else {
                    layer = MLNFillExtrusionStyleLayer(identifier: deck.layerID, source: deckSource)
                    style.insertLayer(layer, above: anchor)
                }
                anchor = layer
                let pattern: String
                switch deck {
                case .macro:
                    pattern = Cartography35PatternAtlas.cloudMacroImageId
                    layer.fillExtrusionOpacity = NSExpression(forConstantValue: macroOpacity)
                case .crown:
                    pattern = Cartography35PatternAtlas.cloudCrownImageId
                    layer.fillExtrusionOpacity = NSExpression(forConstantValue: crownOpacity)
                case .micro:
                    pattern = Cartography35PatternAtlas.cloudMicroImageId
                    layer.fillExtrusionOpacity = NSExpression(
                        forMLNInterpolating: .zoomLevelVariable,
                        curveType: .linear,
                        parameters: nil,
                        stops: NSExpression(forConstantValue: [8.5: 0.0, 10.0: microMaxOpacity])
                    )
                }
                layer.isVisible = !isSunlight && resolvedTuning.is3DCloudStackEnabled
                    && (deck != .crown || resolvedTuning.isCrownDeckEnabled)
                layer.fillExtrusionPattern = NSExpression(forConstantValue: pattern)
                layer.fillExtrusionHasVerticalGradient = NSExpression(forConstantValue: false)
            }
            let model = MapElevation(
                theme: theme,
                pitch: frame?.pitch ?? 0,
                projection: frame?.projection ?? .grounded,
                tuning: resolvedTuning
            )
            syncElevation(
                on: style,
                model: model,
                zoom: frame?.zoom ?? 0,
                updateBuildings: false,
                usesGpuMacroDeck: usesGpuMacroDeck
            )
        }

        // 5. Outward cloud bank rim: fog-frontier-mist-outer (+3..+6 strictly outward into unexplored fog, above 3D cloud stack)
        let mistWidthExpr = NSExpression(
            forMLNInterpolating: .zoomLevelVariable,
            curveType: .linear,
            parameters: nil,
            stops: NSExpression(forConstantValue: [
                10: NSNumber(value: VectorFogLayerPolicy.frontierMistOuterWidthMinPt),
                15: NSNumber(value: VectorFogLayerPolicy.frontierMistOuterWidthMaxPt),
            ])
        )
        let mistBlurExpr = NSExpression(
            forMLNInterpolating: .zoomLevelVariable,
            curveType: .linear,
            parameters: nil,
            stops: NSExpression(forConstantValue: [
                10: NSNumber(value: VectorFogLayerPolicy.frontierMistOuterBlurMinPt),
                15: NSNumber(value: VectorFogLayerPolicy.frontierMistOuterBlurMaxPt),
            ])
        )
        let mistOffsetExpr = NSExpression(
            forMLNInterpolating: .zoomLevelVariable,
            curveType: .linear,
            parameters: nil,
            stops: NSExpression(forConstantValue: [
                10: NSNumber(value: VectorFogLayerPolicy.frontierMistOuterOffsetMinPt),
                15: NSNumber(value: VectorFogLayerPolicy.frontierMistOuterOffsetMaxPt),
            ])
        )
        if let mistLayer = style.layer(withIdentifier: VectorFogLayerPolicy.fogFrontierMistOuterLayerId) as? MLNLineStyleLayer {
            mistLayer.isVisible = !isSunlight && mistRimOpacity > 0.0
            mistLayer.lineColor = NSExpression(forConstantValue: mistRimRgbColor)
            mistLayer.lineOpacity = NSExpression(forConstantValue: NSNumber(value: mistRimOpacity))
            mistLayer.lineWidth = mistWidthExpr
            mistLayer.lineBlur = mistBlurExpr
            mistLayer.lineOffset = mistOffsetExpr
            mistLayer.lineJoin = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineJoin)
            mistLayer.lineCap = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineCap)
            mistLayer.lineMiterLimit = NSExpression(forConstantValue: NSNumber(value: miterLimit))
        } else if let frontierSource = style.source(withIdentifier: VectorFogLayerPolicy.fogFrontierSourceId) {
            let mistLayer = MLNLineStyleLayer(identifier: VectorFogLayerPolicy.fogFrontierMistOuterLayerId, source: frontierSource)
            mistLayer.isVisible = !isSunlight && mistRimOpacity > 0.0
            mistLayer.lineColor = NSExpression(forConstantValue: mistRimRgbColor)
            mistLayer.lineOpacity = NSExpression(forConstantValue: NSNumber(value: mistRimOpacity))
            mistLayer.lineWidth = mistWidthExpr
            mistLayer.lineBlur = mistBlurExpr
            mistLayer.lineOffset = mistOffsetExpr
            mistLayer.lineJoin = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineJoin)
            mistLayer.lineCap = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineCap)
            mistLayer.lineMiterLimit = NSExpression(forConstantValue: NSNumber(value: miterLimit))
            if let microLayer = style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMicroLayerId) {
                style.insertLayer(mistLayer, above: microLayer)
            } else if let anchorLayer {
                style.insertLayer(mistLayer, below: anchorLayer)
            } else {
                style.addLayer(mistLayer)
            }
        }

        // 5. Gentle frontier bloom: fog-union-frontier-halo (2.0 -> 5.2pt, hidden in Sunlight HUD)
        let haloWidthExpr = NSExpression(
            forMLNInterpolating: .zoomLevelVariable,
            curveType: .linear,
            parameters: nil,
            stops: NSExpression(forConstantValue: [
                10: NSNumber(value: VectorFogLayerPolicy.frontierHaloWidthMinPt),
                17: NSNumber(value: VectorFogLayerPolicy.frontierHaloWidthMaxPt),
            ])
        )
        if let haloLayer = style.layer(withIdentifier: VectorFogLayerPolicy.fogFrontierHaloLayerId) as? MLNLineStyleLayer {
            haloLayer.isVisible = !isSunlight && bloomOpacity > 0.0
            haloLayer.lineColor = NSExpression(forConstantValue: bloomRgbColor)
            haloLayer.lineOpacity = NSExpression(forConstantValue: NSNumber(value: bloomOpacity))
            haloLayer.lineWidth = haloWidthExpr
            haloLayer.lineBlur = NSExpression(forConstantValue: NSNumber(value: VectorFogLayerPolicy.frontierHaloBlurPt))
            haloLayer.lineJoin = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineJoin)
            haloLayer.lineCap = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineCap)
            haloLayer.lineMiterLimit = NSExpression(forConstantValue: NSNumber(value: miterLimit))
        } else if let frontierSource = style.source(withIdentifier: VectorFogLayerPolicy.fogFrontierSourceId) {
            let haloLayer = MLNLineStyleLayer(identifier: VectorFogLayerPolicy.fogFrontierHaloLayerId, source: frontierSource)
            haloLayer.isVisible = !isSunlight && bloomOpacity > 0.0
            haloLayer.lineColor = NSExpression(forConstantValue: bloomRgbColor)
            haloLayer.lineOpacity = NSExpression(forConstantValue: NSNumber(value: bloomOpacity))
            haloLayer.lineWidth = haloWidthExpr
            haloLayer.lineBlur = NSExpression(forConstantValue: NSNumber(value: VectorFogLayerPolicy.frontierHaloBlurPt))
            haloLayer.lineJoin = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineJoin)
            haloLayer.lineCap = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineCap)
            haloLayer.lineMiterLimit = NSExpression(forConstantValue: NSNumber(value: miterLimit))
            if let mistLayer = style.layer(withIdentifier: VectorFogLayerPolicy.fogFrontierMistOuterLayerId) {
                style.insertLayer(haloLayer, above: mistLayer)
            } else if let anchorLayer {
                style.insertLayer(haloLayer, below: anchorLayer)
            } else {
                style.addLayer(haloLayer)
            }
        }

        // 6. Jewel-cut 120-deg H3 core frontier: fog-union-frontier (0.70 -> 1.40pt; Sunlight 1.35 -> 1.75pt)
        let widthStops = VectorFogLayerPolicy.frontierWidthStops(for: theme)
        var nsStops: [NSNumber: NSNumber] = [:]
        for (zoomKey, widthVal) in widthStops {
            nsStops[NSNumber(value: zoomKey)] = NSNumber(value: widthVal)
        }
        let strokeWidthExpr = NSExpression(
            forMLNInterpolating: .zoomLevelVariable,
            curveType: .linear,
            parameters: nil,
            stops: NSExpression(forConstantValue: nsStops)
        )
        if let strokeLayer = style.layer(withIdentifier: VectorFogLayerPolicy.fogFrontierStrokeLayerId) as? MLNLineStyleLayer {
            strokeLayer.lineColor = NSExpression(forConstantValue: strokeRgbColor)
            strokeLayer.lineOpacity = NSExpression(forConstantValue: NSNumber(value: strokeOpacity))
            strokeLayer.lineWidth = strokeWidthExpr
            strokeLayer.lineJoin = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineJoin)
            strokeLayer.lineCap = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineCap)
            strokeLayer.lineMiterLimit = NSExpression(forConstantValue: NSNumber(value: miterLimit))
        } else if let frontierSource = style.source(withIdentifier: VectorFogLayerPolicy.fogFrontierSourceId) {
            let strokeLayer = MLNLineStyleLayer(identifier: VectorFogLayerPolicy.fogFrontierStrokeLayerId, source: frontierSource)
            strokeLayer.lineColor = NSExpression(forConstantValue: strokeRgbColor)
            strokeLayer.lineOpacity = NSExpression(forConstantValue: NSNumber(value: strokeOpacity))
            strokeLayer.lineWidth = strokeWidthExpr
            strokeLayer.lineJoin = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineJoin)
            strokeLayer.lineCap = NSExpression(forConstantValue: VectorFogLayerPolicy.frontierLineCap)
            strokeLayer.lineMiterLimit = NSExpression(forConstantValue: NSNumber(value: miterLimit))
            if let haloLayer = style.layer(withIdentifier: VectorFogLayerPolicy.fogFrontierHaloLayerId) {
                style.insertLayer(strokeLayer, above: haloLayer)
            } else if let anchorLayer {
                style.insertLayer(strokeLayer, below: anchorLayer)
            } else {
                style.addLayer(strokeLayer)
            }
        }
    }

    static func applyPostcardRouteLayers(
        on style: MLNStyle,
        routeSegments: [[RedactedGeoPoint]],
        theme: TvTheme
    ) {
        guard !routeSegments.isEmpty else { return }
        let polylines = routeSegments.map { segment -> MLNPolyline in
            let coords = segment.map { CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg) }
            return MLNPolyline(coordinates: coords, count: UInt(coords.count))
        }
        let shape: MLNShape = polylines.count == 1 ? polylines[0] : MLNMultiPolyline(polylines: polylines)
        let source = MLNShapeSource(identifier: "planned-route", shape: shape, options: [.simplificationTolerance: 0])
        style.addSource(source)

        let casingColor: UIColor = .init(theme.colors.mapRouteCasing)
        let strokeColor: UIColor = .init(theme.colors.accentRoutePrimary)
        let xrayOpacity = RouteLineLayerPolicy.xrayOpacity(for: theme)
        let showsHudTopCasing = RouteLineLayerPolicy.showsHudTopCasing(for: theme)

        // Pass 1 (grounded strictly below buildings-3d): solid cased route
        let casingLayer = MLNLineStyleLayer(identifier: RouteLineLayerPolicy.routeCasingLayerId, source: source)
        casingLayer.lineColor = NSExpression(forConstantValue: casingColor)
        casingLayer.lineWidth = NSExpression(forConstantValue: PostcardRouteMask.casingWidth)
        casingLayer.lineCap = NSExpression(forConstantValue: "round")
        casingLayer.lineJoin = NSExpression(forConstantValue: "round")

        let lineLayer = MLNLineStyleLayer(identifier: RouteLineLayerPolicy.routeLayerId, source: source)
        lineLayer.lineColor = NSExpression(forConstantValue: strokeColor)
        lineLayer.lineWidth = NSExpression(forConstantValue: PostcardRouteMask.strokeWidth)
        lineLayer.lineCap = NSExpression(forConstantValue: "round")
        lineLayer.lineJoin = NSExpression(forConstantValue: "round")

        insertGroundedLayer(
            lineLayer,
            in: style,
            before: [
                RouteLineLayerPolicy.liveTrackCasingLayerId,
                VectorFogLayerPolicy.fogHexFacetLayerId,
                FogLayerZOrderPolicy.buildings3DLayerId,
            ]
        )
        style.insertLayer(casingLayer, below: lineLayer)

        // Pass 2 (above place-city & 3D clouds): translucent peek-through route (100% opaque + white casing in Sunlight HUD)
        let hudTopCasing = MLNLineStyleLayer(identifier: RouteLineLayerPolicy.routeCasingHudTopLayerId, source: source)
        hudTopCasing.isVisible = showsHudTopCasing
        hudTopCasing.lineColor = NSExpression(forConstantValue: casingColor)
        hudTopCasing.lineWidth = NSExpression(forConstantValue: PostcardRouteMask.casingWidth)
        hudTopCasing.lineCap = NSExpression(forConstantValue: "round")
        hudTopCasing.lineJoin = NSExpression(forConstantValue: "round")

        let xrayLayer = MLNLineStyleLayer(identifier: RouteLineLayerPolicy.routeXrayLayerId, source: source)
        xrayLayer.lineColor = NSExpression(forConstantValue: strokeColor)
        xrayLayer.lineWidth = NSExpression(forConstantValue: PostcardRouteMask.strokeWidth)
        xrayLayer.lineOpacity = NSExpression(forConstantValue: NSNumber(value: xrayOpacity))
        xrayLayer.lineCap = NSExpression(forConstantValue: "round")
        xrayLayer.lineJoin = NSExpression(forConstantValue: "round")

        insertXrayRouteLayer(xrayLayer, in: style)
        style.insertLayer(hudTopCasing, below: xrayLayer)
    }
}

private struct LiveAtlasMapHost: View {
    private struct MapIdentity: Hashable {
        let provider: ObjectIdentifier
        let postcardRevision: UInt64?
        let retry: UInt64?
        let masked: Bool?
        let fogVisible: Bool?
    }

    @Environment(\.tvTheme) private var theme
    @ObservedObject var provider: LiveMapLibreViewportProvider
    let settings: TraVerseMapViewportContext
    let select: ((RedactedGeoPoint) -> Void)?

    var body: some View {
        let postcard = settings.style == .sharePostcard
        let effectivePitch = provider.effectiveHorizonPitchDeg(settingsPitchDeg: settings.cameraPitchDeg)
        let horizonOpacity = Cartography35HorizonPolicy.opacity(
            pitchDeg: effectivePitch,
            theme: theme,
            style: settings.style
        )
        ZStack(alignment: .top) {
            AtlasMapView(
                provider: provider,
                basemap: provider.basemap,
                packBBox: provider.packBBox,
                overviewBasemap: provider.overviewBasemap,
                activeDemRelief: provider.activeDemRelief,
                demReliefRevision: provider.demReliefRevision,
                center: provider.center,
                latestUserLocation: provider.latestUserLocation,
                revision: provider.revision,
                manualHexRevision: provider.manualHexRevision,
                exactWaypointsRevision: provider.exactWaypointsRevision,
                elevationScrubRevision: provider.elevationScrubRevision,
                liveOverlayRevision: provider.liveOverlayRevision,
                flyToRevision: provider.flyToRevision,
                recenterRevision: provider.recenterRevision,
                cameraTrackingRevision: provider.cameraTrackingRevision,
                dynamicBottomInset: provider.dynamicBottomInset,
                privacyPreviewCenter: provider.privacyZonePreviewCenter,
                settings: settings,
                select: select
            )
            // A late MapLibre callback has no revision of its own.
            .id(MapIdentity(
                provider: ObjectIdentifier(provider),
                postcardRevision: postcard ? provider.revision : nil,
                retry: postcard ? provider.postcardRetry : nil,
                masked: postcard ? settings.privacyZoneMasked : nil,
                fogVisible: postcard ? settings.isFogOverlayVisible : nil
            ))

            if horizonOpacity > 0.001 {
                LinearGradient(
                    colors: [theme.mapFog.skyHorizonTop.color, Color.clear],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .frame(height: theme.metrics.spacing3xl * 3.0)
                .opacity(horizonOpacity)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
                .ignoresSafeArea(edges: .top)
            }
        }
    }
}

private struct AtlasMapView: UIViewRepresentable {
    @Environment(\.accessibilityReduceMotion) var reduceMotion
    @Environment(\.tvTheme) var theme
    let provider: LiveMapLibreViewportProvider
    let basemap: URL?
    let packBBox: RegionPackCatalogBBox?
    let overviewBasemap: URL?
    let activeDemRelief: Cartography35DemReliefDescriptor?
    let demReliefRevision: UInt64
    let center: RedactedGeoPoint
    let latestUserLocation: RedactedGeoPoint?
    let revision: UInt64
    let manualHexRevision: UInt64
    let exactWaypointsRevision: UInt64
    let elevationScrubRevision: UInt64
    let liveOverlayRevision: UInt64
    let flyToRevision: UInt64
    let recenterRevision: UInt64
    let cameraTrackingRevision: UInt64
    let dynamicBottomInset: Double?
    let privacyPreviewCenter: RedactedGeoPoint?
    let settings: TraVerseMapViewportContext
    let select: ((RedactedGeoPoint) -> Void)?

    private var isPreview: Bool {
        settings.style == .atlasCorridor && provider.plannerPreview?.isEmpty == false
    }

    private var viewDockInset: CGFloat {
        if isPreview { return 0 }
        if let dynamicBottomInset {
            return CGFloat(dynamicBottomInset)
        }
        if let overrideInset = settings.bottomInsetOverride {
            return CGFloat(overrideInset)
        }
        switch settings.style {
        case .atlasCorridor, .reliefHillshade: return theme.metrics.touchHudPrimary * 2.2
        case .sunlightActiveRide: return theme.metrics.touchHudPrimary * 3.5
        default: return 0
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> MLNMapView {
        MLNLoggingConfiguration.shared.loggingLevel = .error
        MLNLoggingConfiguration.shared.handler = { level, _, _, message in
            let severity: MapLibreLogSeverity
            switch level {
            case .fault, .error: severity = .error
            case .warning: severity = .warning
            case .info: severity = .info
            default: severity = .debug
            }
            MapLibreLogClamp.ingestMapLibreLog(severity: severity, rawMessage: message)
        }
        MapLibreLogClamp.configure(profile: .release)
        let map = MLNMapView(frame: .zero, styleJSON: context.coordinator.style(self))
        context.coordinator.atlasPitchGeneration = provider.beginAtlasPitch(on: map, settings: settings)
        if settings.style == .atlasCorridor, !isPreview, !settings.isRouteBuilderActive {
            provider.currentAtlasMap = map
            provider.resetAtlasViewport()
        }
        map.delegate = context.coordinator
        map.automaticallyAdjustsContentInset = false
        map.contentInset.bottom = viewDockInset
        let isPostcard = settings.style == .sharePostcard
        let isActiveRideHud = settings.style == .sunlightActiveRide
        // INVARIANT: Never enable showsUserLocation while .notDetermined — MapLibre's MLNLocationManager would prematurely trigger the iOS GPS prompt on Welcome and bypass #166 delayed start.
        map.showsUserLocation = !isActiveRideHud && LiveMapLibreViewportProvider.shouldShowUserLocation(
            style: settings.style,
            isLocationAuthorized: settings.isLocationAuthorized,
            privacyZoneMasked: settings.privacyZoneMasked
        )
        map.logoView.isHidden = isPostcard || settings.style == .coldStartFog
        map.attributionButton.isHidden = isPostcard || settings.style == .coldStartFog
        let attributionInset = isPreview ? max(16, CGFloat(dynamicBottomInset ?? 0) - map.safeAreaInsets.bottom) : 16
        map.logoViewPosition = .bottomLeft
        map.logoViewMargins = CGPoint(x: 18, y: attributionInset)
        map.attributionButtonPosition = .bottomLeft
        map.attributionButtonMargins = CGPoint(x: 112, y: attributionInset)
        map.compassView.isHidden = true
        let isLockedPrivacyEditor = settings.style == .privacyZoneEditor && settings.isPrivacyZoneCenterLocked
        map.isScrollEnabled = !isPostcard && !isLockedPrivacyEditor
        map.isZoomEnabled = !isPostcard
        map.isRotateEnabled = !isPostcard && settings.style != .privacyZoneEditor
        map.isPitchEnabled = !isPostcard && settings.style != .privacyZoneEditor
        let initialTarget: (coordinate: RedactedGeoPoint, usedRealLocation: Bool)
        #if DEBUG
        if let qaCoord = DebugMapCameraOverride.coordinate, settings.style != .privacyZoneEditor {
            initialTarget = (coordinate: qaCoord, usedRealLocation: true)
        } else if settings.style == .privacyZoneEditor {
            // INVARIANT: Never let live GPS auto-follow hijack the Privacy Zone editor camera; open once at saved center or fallback.
            let editorCoord = privacyPreviewCenter ?? latestUserLocation ?? center
            initialTarget = (coordinate: editorCoord, usedRealLocation: false)
        } else if !isPostcard {
            initialTarget = LiveMapLibreViewportProvider.resolveRecenterTarget(
                mapUserLocation: nil,
                latestUserLocation: latestUserLocation,
                fallbackCenter: center
            )
        } else {
            initialTarget = (coordinate: center, usedRealLocation: false)
        }
        #else
        if settings.style == .privacyZoneEditor {
            // INVARIANT: Never let live GPS auto-follow hijack the Privacy Zone editor camera; open once at saved center or fallback.
            let editorCoord = privacyPreviewCenter ?? latestUserLocation ?? center
            initialTarget = (coordinate: editorCoord, usedRealLocation: false)
        } else if !isPostcard {
            initialTarget = LiveMapLibreViewportProvider.resolveRecenterTarget(
                mapUserLocation: nil,
                latestUserLocation: latestUserLocation,
                fallbackCenter: center
            )
        } else {
            initialTarget = (coordinate: center, usedRealLocation: false)
        }
        #endif
        if initialTarget.usedRealLocation {
            context.coordinator.hasAutoCenteredOnUserLocation = true
        }
        let initialZoom: Double = {
            #if DEBUG
            if let qaZoom = DebugMapCameraOverride.zoom {
                return qaZoom
            }
            #endif
            if let debugZoom = provider.debugInitialZoomLevel {
                return debugZoom
            }
            if basemap == nil {
                return overviewBasemap != nil ? 4.5 : 12.0
            }
            if settings.style == .privacyZoneEditor {
                return 13.4
            }
            return isPostcard ? 13.0 : 15.0
        }()
        map.setCenter(
            CLLocationCoordinate2D(latitude: initialTarget.coordinate.latDeg, longitude: initialTarget.coordinate.lonDeg),
            zoomLevel: initialZoom,
            animated: false
        )
        #if DEBUG
        if let qaPitch = DebugMapCameraOverride.pitch {
            let clamped = Cartography35HorizonPolicy.clampedPitch(qaPitch)
            let cam = map.camera
            cam.pitch = CGFloat(clamped)
            map.camera = cam
            provider.updateLiveCameraPitch(clamped)
        }
        #endif
        provider.ensureDemReliefIfNeeded(theme: theme, reliefEnabled: settings.isReliefMode)
        if isPostcard {
            provider.latestPostcardMapView = map
            context.coordinator.coverPostcard(map)
        }
        if let style = map.style { context.coordinator.mapView(map, didFinishLoading: style) }
        map.addGestureRecognizer(UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.tapped(_:))))
        let longPress = UILongPressGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.longPressed(_:)))
        longPress.minimumPressDuration = 0.22
        longPress.delegate = context.coordinator
        map.addGestureRecognizer(longPress)
        let panObserver = UIPanGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.userCameraGestureObserved(_:)))
        panObserver.delegate = context.coordinator
        panObserver.cancelsTouchesInView = false
        map.addGestureRecognizer(panObserver)
        let rotateObserver = UIRotationGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.userCameraGestureObserved(_:)))
        rotateObserver.delegate = context.coordinator
        rotateObserver.cancelsTouchesInView = false
        map.addGestureRecognizer(rotateObserver)
        return map
    }

    static func dismantleUIView(_ map: MLNMapView, coordinator: Coordinator) {
        coordinator.cancelBackgroundCloudBands()
        let provider = coordinator.view.provider
        provider.cancelAtlasPitch(coordinator.atlasPitchGeneration)
        if provider.currentAtlasMap === map {
            provider.currentAtlasMap = nil
            provider.resetAtlasViewport()
        }
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        let delegate = context.coordinator
        let previous = delegate.view
        if provider.currentAtlasMap === map,
           settings.style != .atlasCorridor || isPreview || settings.isRouteBuilderActive || previous.revision != revision {
            provider.resetAtlasViewport()
        } else if provider.currentAtlasMap == nil, settings.style == .atlasCorridor, !isPreview, !settings.isRouteBuilderActive {
            provider.currentAtlasMap = map
        }
        let basemapChanged = previous.basemap != basemap || previous.packBBox != packBBox || previous.overviewBasemap != overviewBasemap
        let layersChanged = MapOverlaySyncPlan.layersVisibilityChanged(previous: previous.settings, current: settings)
        let contoursChanged = MapOverlaySyncPlan.contoursVisibilityChanged(previous: previous.settings, current: settings)
        // INVARIANT: Reloading map.styleJSON tears down PMTiles vector tiles and causes blank-map flashes; DEM relief and contours toggle dynamically with 240 ms crossfade without style reload or camera pitch override.
        let syncPlan = MapOverlaySyncPlan.compute(
            themeModeChanged: previous.theme.mode != theme.mode,
            reliefModeChanged: previous.settings.isReliefMode != settings.isReliefMode,
            providerChanged: previous.provider !== provider,
            basemapChanged: basemapChanged,
            fogVisibilityChanged: previous.settings.isFogOverlayVisible != settings.isFogOverlayVisible,
            revisionChanged: previous.revision != revision,
            styleChanged: previous.settings.style != settings.style,
            privacyZoneMaskedChanged: previous.settings.privacyZoneMasked != settings.privacyZoneMasked,
            privacyPreviewChanged: previous.privacyPreviewCenter != privacyPreviewCenter,
            privacyRadiusChanged: previous.settings.privacyRadiusMeters != settings.privacyRadiusMeters,
            userLocationChanged: previous.latestUserLocation != latestUserLocation,
            locationAuthorizedChanged: previous.settings.isLocationAuthorized != settings.isLocationAuthorized,
            manualHexRevisionChanged: previous.manualHexRevision != manualHexRevision,
            themePresetChanged: previous.theme.preset != theme.preset,
            layersVisibilityChanged: layersChanged,
            exactWaypointsRevisionChanged: previous.exactWaypointsRevision != exactWaypointsRevision,
            elevationScrubRevisionChanged: previous.elevationScrubRevision != elevationScrubRevision,
            liveOverlayRevisionChanged: previous.liveOverlayRevision != liveOverlayRevision,
            demReliefChanged: previous.demReliefRevision != demReliefRevision || previous.activeDemRelief != activeDemRelief
                || previous.reduceMotion != reduceMotion,
            contoursVisibilityChanged: contoursChanged
        )
        provider.ensureDemReliefIfNeeded(theme: theme, reliefEnabled: settings.isReliefMode)
        let recenterRequested = previous.recenterRevision != recenterRevision
        let flyToRequested = previous.flyToRevision != flyToRevision
        let cameraTrackingRequested = previous.cameraTrackingRevision != cameraTrackingRevision
            || previous.settings.cameraTrackingMode != settings.cameraTrackingMode
            || abs(previous.settings.cameraBearingDeg - settings.cameraBearingDeg) >= 1.5
            || abs(previous.settings.cameraPitchDeg - settings.cameraPitchDeg) >= 1.5

        if cameraTrackingRequested || recenterRequested || flyToRequested || basemapChanged
            || previous.provider !== provider || previous.settings.style != settings.style
            || settings.isRouteBuilderActive || isPreview || reduceMotion {
            previous.provider.cancelAtlasPitch(delegate.atlasPitchGeneration)
        }
        delegate.view = self

        let isPostcard = settings.style == .sharePostcard
        let isActiveRideHud = settings.style == .sunlightActiveRide
        let shouldShowLocation = !isActiveRideHud && LiveMapLibreViewportProvider.shouldShowUserLocation(
            style: settings.style,
            isLocationAuthorized: settings.isLocationAuthorized,
            privacyZoneMasked: settings.privacyZoneMasked
        )
        if map.showsUserLocation != shouldShowLocation {
            map.showsUserLocation = shouldShowLocation
        }
        map.logoView.isHidden = isPostcard || settings.style == .coldStartFog
        map.attributionButton.isHidden = isPostcard || settings.style == .coldStartFog
        let attributionInset = isPreview ? max(16, CGFloat(dynamicBottomInset ?? 0) - map.safeAreaInsets.bottom) : 16
        map.logoViewPosition = .bottomLeft
        map.logoViewMargins = CGPoint(x: 18, y: attributionInset)
        map.attributionButtonPosition = .bottomLeft
        map.attributionButtonMargins = CGPoint(x: 112, y: attributionInset)
        map.compassView.isHidden = true
        let isLockedPrivacyEditor = settings.style == .privacyZoneEditor && settings.isPrivacyZoneCenterLocked
        if delegate.draggingWaypointId == nil {
            map.isScrollEnabled = !isPostcard && !isLockedPrivacyEditor
        }
        map.isZoomEnabled = !isPostcard
        map.isRotateEnabled = !isPostcard && settings.style != .privacyZoneEditor
        map.isPitchEnabled = !isPostcard && settings.style != .privacyZoneEditor
        if abs(map.contentInset.bottom - viewDockInset) > 0.5 {
            map.contentInset.bottom = viewDockInset
        }

        if syncPlan.reloadStyle {
            #if canImport(Metal) && canImport(MetalKit)
            let nextMask = LiveMapLibreViewportProvider.shouldMaskPrivacyZones(
                style: settings.style,
                privacyZoneMasked: settings.privacyZoneMasked
            )
            delegate.advanceStyleEpochAndUnbindMacro(maskPrivacyZones: nextMask)
            #endif
            if isPostcard {
                delegate.postcardFrame = nil
                delegate.coverPostcard(map)
            }
            map.styleJSON = delegate.style(self)
            let hasDebugCameraOverride: Bool = {
                #if DEBUG
                return DebugMapCameraOverride.coordinate != nil || DebugMapCameraOverride.zoom != nil
                #else
                return false
                #endif
            }()
            if basemapChanged, basemap != nil, settings.style != .privacyZoneEditor, !delegate.hasAutoCenteredOnUserLocation, !hasDebugCameraOverride {
                let target = LiveMapLibreViewportProvider.resolveRecenterTarget(
                    mapUserLocation: Self.validCoordinate(from: map.userLocation?.location),
                    latestUserLocation: latestUserLocation,
                    fallbackCenter: center
                )
                if target.usedRealLocation {
                    delegate.hasAutoCenteredOnUserLocation = true
                }
                map.setCenter(
                    CLLocationCoordinate2D(latitude: target.coordinate.latDeg, longitude: target.coordinate.lonDeg),
                    zoomLevel: max(map.zoomLevel, 14.0),
                    animated: false
                )
            }
        } else if syncPlan.needsAnyOverlaySync {
            #if canImport(Metal) && canImport(MetalKit)
            let prevMask = LiveMapLibreViewportProvider.shouldMaskPrivacyZones(
                style: previous.settings.style,
                privacyZoneMasked: previous.settings.privacyZoneMasked
            )
            let nextMask = LiveMapLibreViewportProvider.shouldMaskPrivacyZones(
                style: settings.style,
                privacyZoneMasked: settings.privacyZoneMasked
            )
            if prevMask != nextMask || previous.settings.style != settings.style {
                delegate.advanceStyleEpochAndUnbindMacro(maskPrivacyZones: nextMask)
            }
            #endif
            delegate.syncDynamicOverlays(on: map, plan: syncPlan)
        }

        if settings.style == .privacyZoneEditor,
           let previewCenter = privacyPreviewCenter,
           (previous.settings.style != .privacyZoneEditor
               || previous.settings.isPrivacyZoneCenterLocked != settings.isPrivacyZoneCenterLocked
               || (settings.isPrivacyZoneCenterLocked && previous.privacyPreviewCenter != previewCenter)) {
            delegate.isProgrammaticPrivacyCentering = true
            map.setCenter(
                CLLocationCoordinate2D(latitude: previewCenter.latDeg, longitude: previewCenter.lonDeg),
                zoomLevel: max(map.zoomLevel, 13.0),
                animated: false
            )
            delegate.isProgrammaticPrivacyCentering = false
        }

        if !isPostcard,
           settings.style != .privacyZoneEditor,
           !settings.isRouteBuilderActive,
           !delegate.hasAutoCenteredOnUserLocation,
           let liveUser = Self.validCoordinate(from: map.userLocation?.location) ?? latestUserLocation {
            delegate.hasAutoCenteredOnUserLocation = true
            map.setCenter(
                CLLocationCoordinate2D(latitude: liveUser.latDeg, longitude: liveUser.lonDeg),
                zoomLevel: max(map.zoomLevel, 14),
                animated: settings.animateCamera
            )
        }

        let routeSheetHeightChanged = abs((previous.dynamicBottomInset ?? 0) - (dynamicBottomInset ?? 0)) > 4.0
            || previous.settings.isRouteBuilderElevationExpanded != settings.isRouteBuilderElevationExpanded
        if settings.isRouteBuilderActive || (settings.style == .atlasCorridor && provider.plannerPreview?.isEmpty == false),
           delegate.draggingWaypointId == nil,
           (syncPlan.syncRoute
            || syncPlan.syncExactWaypoints
            || routeSheetHeightChanged
            || previous.settings.isRouteBuilderActive != settings.isRouteBuilderActive) {
            delegate.fitCameraToRouteAndWaypoints(on: map, animated: settings.animateCamera && !routeSheetHeightChanged)
        }

        if flyToRequested, let flyTarget = provider.flyToTarget, settings.style != .privacyZoneEditor {
            map.setCenter(
                CLLocationCoordinate2D(latitude: flyTarget.coordinate.latDeg, longitude: flyTarget.coordinate.lonDeg),
                zoomLevel: flyTarget.zoom,
                animated: settings.animateCamera
            )
        } else if recenterRequested && settings.style != .privacyZoneEditor {
            let resolved = LiveMapLibreViewportProvider.resolveRecenterTarget(
                mapUserLocation: Self.validCoordinate(from: map.userLocation?.location),
                latestUserLocation: latestUserLocation,
                fallbackCenter: center
            )
            if resolved.usedRealLocation {
                delegate.hasAutoCenteredOnUserLocation = true
            }
            let camera = map.camera
            camera.centerCoordinate = CLLocationCoordinate2D(latitude: resolved.coordinate.latDeg, longitude: resolved.coordinate.lonDeg)
            camera.heading = settings.cameraBearingDeg
            let clampedPitch = delegate.protectsPostcardRoute ? 0 : Cartography35HorizonPolicy.clampedPitch(settings.cameraPitchDeg)
            camera.pitch = CGFloat(clampedPitch)
            if !delegate.protectsPostcardRoute { provider.updateLiveCameraPitch(clampedPitch) }
            map.setCamera(camera, withDuration: settings.animateCamera ? 0.30 : 0.0, animationTimingFunction: nil)
        } else if cameraTrackingRequested && !isPostcard && settings.style != .privacyZoneEditor {
            let camera = map.camera
            if settings.cameraTrackingMode != .freePan,
               let liveUser = Self.validCoordinate(from: map.userLocation?.location) ?? latestUserLocation {
                camera.centerCoordinate = CLLocationCoordinate2D(latitude: liveUser.latDeg, longitude: liveUser.lonDeg)
            }
            camera.heading = settings.cameraBearingDeg
            let resolvedPitch: Double
            #if DEBUG
            if let qaPitch = DebugMapCameraOverride.pitch {
                resolvedPitch = Cartography35HorizonPolicy.clampedPitch(qaPitch)
            } else {
                resolvedPitch = Cartography35HorizonPolicy.clampedPitch(settings.cameraPitchDeg)
            }
            #else
            resolvedPitch = Cartography35HorizonPolicy.clampedPitch(settings.cameraPitchDeg)
            #endif
            camera.pitch = CGFloat(resolvedPitch)
            provider.updateLiveCameraPitch(resolvedPitch)
            map.setCamera(camera, withDuration: settings.animateCamera ? 0.24 : 0.0, animationTimingFunction: nil)
        }
    }

    private static func validCoordinate(from location: CLLocation?) -> RedactedGeoPoint? {
        guard let location,
              location.horizontalAccuracy > 0,
              CLLocationCoordinate2DIsValid(location.coordinate),
              !(location.coordinate.latitude == 0 && location.coordinate.longitude == 0) else {
            return nil
        }
        return RedactedGeoPoint(latDeg: location.coordinate.latitude, lonDeg: location.coordinate.longitude)
    }

    @MainActor final class Coordinator: NSObject, @preconcurrency MLNMapViewDelegate, UIGestureRecognizerDelegate {
        private static let fogLayerId = "fog"
        private static let manualHexPolygonsSourceId = "manual-hex-polygons-source"
        private static let manualHexFillLayerId = "manual-hex-fill"
        private static let manualHexStrokeLayerId = "manual-hex-stroke"
        private static let manualHexPinsSourceId = "manual-hex-pins-source"
        private static let manualHexPinsLayerId = "manual-hex-pins"
        private static let exactWaypointsSourceId = "exact-waypoint-pins-source"
        private static let exactWaypointsLayerId = "exact-waypoint-pins"
        private static let elevationScrubSourceId = "elevation-scrub-cursor"
        private static let elevationScrubLayerId = "elevation-scrub-cursor"
        private static let liveTrackSourceId = "live-ride-track-source"
        private static let liveTrackCasingLayerId = RouteLineLayerPolicy.liveTrackCasingLayerId
        private static let liveTrackLayerId = RouteLineLayerPolicy.liveTrackLayerId
        private static let liveTrackCasingHudTopLayerId = RouteLineLayerPolicy.liveTrackCasingHudTopLayerId
        private static let liveTrackXrayLayerId = RouteLineLayerPolicy.liveTrackXrayLayerId
        private static let routeSourceId = "planned-route"
        private static let routeCasingLayerId = RouteLineLayerPolicy.routeCasingLayerId
        private static let routeLayerId = RouteLineLayerPolicy.routeLayerId
        private static let routeCasingHudTopLayerId = RouteLineLayerPolicy.routeCasingHudTopLayerId
        private static let routeXrayLayerId = RouteLineLayerPolicy.routeXrayLayerId
        private static let userLocationSourceId = "user-location-source"
        private static let userLocationHaloLayerId = "user-location-halo"
        private static let userLocationDotLayerId = "user-location-dot"
        private static let directionalPuckLayerId = "user-location-directional-puck"
        private static let directionalPuckImageId = "traverse-directional-rider-puck"
        private static let privacyCircleSourceId = "privacy-zone-circle-source"
        private static let privacyFillLayerId = "privacy-zone-fill"
        private static let privacyStrokeLayerId = "privacy-zone-stroke"
        private static let privacyCenterSourceId = "privacy-zone-center-source"
        private static let privacyCenterLayerId = "privacy-zone-center"

        var view: AtlasMapView
        var atlasPitchGeneration: UUID?
        var hasAutoCenteredOnUserLocation = false
        var draggingWaypointId: String?
        var isProgrammaticPrivacyCentering = false
        private var cachedDirectionalPuckStyleId: ObjectIdentifier?
        private var cachedDirectionalPuckThemeKey: String?
        private var projectionReader: MapCameraProjectionLayer?
        #if canImport(Metal) && canImport(MetalKit)
        var macro58: Macro58Layer?
        private var macroStyleEpoch: UInt64 = 1
        #endif
        private var elevationFrame: MapCameraProjectionLayer.Frame?
        private var elevationSyncCache = ElevationSyncCache()
        private var cloudBandsGate = CloudBandsRevisionGate()
        private var cloudBandsTask: Task<Void, Never>?
        private var cloudBandsWorkerTask: Task<[CloudBands.BandPolygon]?, Never>?
        private var cloudBandsCancelFlag: OSAllocatedUnfairLock<Bool>?
        private var coveredFogBounds: NativeFogViewportBBox?
        private var lastFogZoom: Double?
        private var appliedDemDescriptorKey: UUID?
        private var demReliefFadeOutTask: Task<Void, Never>?

        deinit {
            demReliefFadeOutTask?.cancel()
            cloudBandsCancelFlag?.withLock { $0 = true }
            cloudBandsWorkerTask?.cancel()
            cloudBandsTask?.cancel()
        }

        private func cancelActiveCloudBandsTask() {
            cloudBandsCancelFlag?.withLock { $0 = true }
            cloudBandsCancelFlag = nil
            cloudBandsWorkerTask?.cancel()
            cloudBandsWorkerTask = nil
            cloudBandsTask?.cancel()
            cloudBandsTask = nil
        }

        func cancelBackgroundCloudBands() {
            cancelActiveCloudBandsTask()
            cloudBandsGate.invalidate()
        }

        private func scheduleCloudBandsIfNeeded(
            on map: MLNMapView,
            style: MLNStyle,
            fogGeo: FogUnionGeometry,
            live: Bool
        ) -> (override: MLNShape?, preserveExisting: Bool) {
            let isSunlight = view.theme.mode == .sunlightHud
            guard live, !isSunlight else {
                cancelActiveCloudBandsTask()
                cloudBandsGate.markNonBandedFallbackApplied()
                return (nil, false)
            }
            if fogGeo.revealedHoles.isEmpty && fogGeo.enclosedFogIslands.isEmpty {
                cancelActiveCloudBandsTask()
                cloudBandsGate.markNonBandedFallbackApplied()
                return (CloudBands.shape(fogGeo), false)
            }
            let styleToken = UInt(bitPattern: ObjectIdentifier(style))
            let digest = CloudBands.digest(of: fogGeo)
            if cloudBandsGate.isAlreadyApplied(digest: digest, styleToken: styleToken),
               (style.source(withIdentifier: VectorFogLayerPolicy.deckSourceId) as? MLNShapeSource)?.shape != nil {
                return (nil, true)
            }
            if let cached = cloudBandsGate.cachedBands(forDigest: digest),
               let shape = CloudBands.makeShape(from: cached) {
                cancelActiveCloudBandsTask()
                cloudBandsGate.markApplied(digest: digest, styleToken: styleToken, bands: cached)
                return (shape, false)
            }
            #if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
            if let bands = CloudBands.buildBands(fogGeo),
               let shape = CloudBands.makeShape(from: bands) {
                cloudBandsGate.markApplied(digest: digest, styleToken: styleToken, bands: bands)
                return (shape, false)
            }
            return (nil, false)
            #else
            cancelActiveCloudBandsTask()
            let generation = cloudBandsGate.beginAsyncBuild()
            let geometrySnapshot = fogGeo
            let cancelFlag = OSAllocatedUnfairLock<Bool>(initialState: false)
            let worker = Task.detached(priority: .userInitiated) { () -> [CloudBands.BandPolygon]? in
                guard !Task.isCancelled, !cancelFlag.withLock({ $0 }) else { return nil }
                return CloudBands.buildBands(geometrySnapshot, isCancelled: {
                    Task.isCancelled || cancelFlag.withLock { $0 }
                })
            }
            cloudBandsCancelFlag = cancelFlag
            cloudBandsWorkerTask = worker
            cloudBandsTask = Task { @MainActor [weak self, weak map] in
                let bands = await withTaskCancellationHandler {
                    await worker.value
                } onCancel: {
                    cancelFlag.withLock { $0 = true }
                    worker.cancel()
                }
                guard let self, let map,
                      !Task.isCancelled,
                      !cancelFlag.withLock({ $0 }),
                      let bands,
                      self.view.settings.isFogOverlayVisible,
                      self.view.theme.mode != .sunlightHud,
                      let currentStyle = map.style else { return }
                let currentToken = UInt(bitPattern: ObjectIdentifier(currentStyle))
                guard self.cloudBandsGate.commitAsyncResult(
                    generation: generation,
                    digest: digest,
                    styleToken: styleToken,
                    currentStyleToken: currentToken,
                    bands: bands
                ) else { return }
                guard let deckSource = currentStyle.source(withIdentifier: VectorFogLayerPolicy.deckSourceId) as? MLNShapeSource,
                      let shape = CloudBands.makeShape(from: bands) else { return }
                deckSource.shape = shape
            }
            return (nil, false)
            #endif
        }

        #if canImport(Metal) && canImport(MetalKit)
        private func currentMacroMaskEpoch(maskPrivacyZones: Bool) -> MacroMaskEpoch {
            MacroMaskEpoch(
                providerPrivacyEpoch: view.provider.privacyMaskEpoch,
                maskPrivacyZones: maskPrivacyZones,
                styleEpoch: macroStyleEpoch
            )
        }

        func advanceStyleEpochAndUnbindMacro(maskPrivacyZones: Bool) {
            macroStyleEpoch &+= 1
            macro58?.unbindForMaskEpochTransition(to: currentMacroMaskEpoch(maskPrivacyZones: maskPrivacyZones))
        }

        private var isLiveRecordingActive: Bool {
            !view.provider.liveSessionTrack.isEmpty || !view.provider.liveSessionCells.isEmpty
        }

        private func isMacroLayerEligible(zoom: Double) -> Bool {
            view.settings.isFogOverlayVisible
                && view.theme.mode != .sunlightHud
                && !view.isPreview
                && view.settings.style != .sharePostcard
                && zoom >= SharpHexNativeFogUnionRunner.streetDetailMinZoom
        }

        private func reconcileMacroDeckLayer(
            on map: MLNMapView,
            style: MLNStyle,
            allowBuildingsUpdate: Bool = false
        ) {
            guard view.settings.isFogOverlayVisible else { return }
            let zoom = elevationFrame?.zoom ?? map.zoomLevel
            let pitch = elevationFrame?.pitch ?? Double(map.camera.pitch)
            let projection = elevationFrame?.projection ?? .grounded
            let wantsGpuMacro = isMacroLayerEligible(zoom: zoom) && (macro58?.hasValidMacroDeckFrame == true)
            let currentMacro = style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMacroLayerId)
            var swappedMacroLayer = false

            if wantsGpuMacro, let gpuLayer = macro58 {
                if currentMacro !== gpuLayer {
                    if let existing = currentMacro {
                        style.removeLayer(existing)
                    }
                    if let veil = style.layer(withIdentifier: VectorFogLayerPolicy.fogFillLayerId) {
                        style.insertLayer(gpuLayer, above: veil)
                    } else {
                        style.addLayer(gpuLayer)
                    }
                    swappedMacroLayer = true
                }
                if !gpuLayer.isVisible {
                    gpuLayer.isVisible = true
                }
            } else if currentMacro is Macro58Layer {
                if let existing = currentMacro {
                    style.removeLayer(existing)
                }
                if let deckSource = style.source(withIdentifier: VectorFogLayerPolicy.deckSourceId)
                    ?? style.source(withIdentifier: VectorFogLayerPolicy.fogFillSourceId) {
                    let vectorMacro = MLNFillExtrusionStyleLayer(
                        identifier: VectorFogLayerPolicy.fogCloudMacroLayerId,
                        source: deckSource
                    )
                    let resolvedTuning = Cartography35CloudTuning.resolve(for: view.theme)
                    vectorMacro.isVisible = view.theme.mode != .sunlightHud && resolvedTuning.is3DCloudStackEnabled
                    vectorMacro.fillExtrusionPattern = NSExpression(forConstantValue: Cartography35PatternAtlas.cloudMacroImageId)
                    vectorMacro.fillExtrusionOpacity = NSExpression(forConstantValue: VectorFogLayerPolicy.cloudMacroOpacity(for: view.theme))
                    vectorMacro.fillExtrusionHasVerticalGradient = NSExpression(forConstantValue: false)
                    if let veil = style.layer(withIdentifier: VectorFogLayerPolicy.fogFillLayerId) {
                        style.insertLayer(vectorMacro, above: veil)
                    } else {
                        style.addLayer(vectorMacro)
                    }
                    elevationSyncCache.invalidateDeckPattern(layerID: VectorFogLayerPolicy.fogCloudMacroLayerId)
                    swappedMacroLayer = true
                }
            }

            let usesGpu = Cartography35FogStyleApplier.shouldUseGpuMacroDeck(
                live: true,
                theme: view.theme,
                isPreview: view.isPreview,
                styleKind: view.settings.style,
                zoom: zoom,
                style: style,
                macroLayer: macro58
            )
            let macroActive = style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMacroLayerId) is Macro58Layer
            let model = MapElevation(theme: view.theme, pitch: pitch, projection: projection)
            let signature = ElevationSyncSignature(
                styleToken: UInt(bitPattern: ObjectIdentifier(style)),
                themeKey: Cartography35PatternAtlas.themeCacheKey(for: view.theme),
                zoom: zoom,
                pitch: pitch,
                maxSlope: projection.maxSlope,
                heightFactor: model.heightFactor,
                usesGpuMacroDeck: usesGpu,
                macroLayerActive: macroActive
            )
            let decision = elevationSyncCache.evaluate(
                signature: signature,
                rawHeightFactor: model.heightFactor,
                allowBuildingsUpdate: allowBuildingsUpdate
            )
            guard swappedMacroLayer || decision.shouldSyncDecks || decision.shouldUpdateBuildings else { return }
            Cartography35FogStyleApplier.syncElevation(
                on: style,
                model: model,
                zoom: zoom,
                updateBuildings: decision.shouldUpdateBuildings,
                updateDecks: swappedMacroLayer || decision.shouldSyncDecks,
                usesGpuMacroDeck: usesGpu,
                cache: &elevationSyncCache
            )
        }
        #endif
        private static var directionalPuckImageCache: [String: UIImage] = [:]

        init(_ view: AtlasMapView) {
            self.view = view
        }

        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer) -> Bool {
            if gestureRecognizer is UILongPressGestureRecognizer {
                return draggingWaypointId == nil
            }
            return true
        }

        func style(_ view: AtlasMapView) -> String {
            let is3D = view.settings.cameraPitchDeg >= 20.0 || view.provider.liveCameraPitchDeg >= 20.0
            return (try? OfflineAtlasStyle.json(
                basemap: view.basemap,
                packBBox: view.packBBox,
                overviewBasemap: view.overviewBasemap,
                theme: view.theme,
                relief: view.settings.isReliefMode,
                cyclewaysVisible: view.settings.isCyclewaysVisible,
                contoursVisible: view.settings.isContoursVisible,
                buildingsVisible: view.settings.isBuildings3DVisible,
                is3DMode: is3D
            )) ?? "{}"
        }

        @objc func userCameraGestureObserved(_ gesture: UIGestureRecognizer) {
            guard gesture.state == .began,
                  let map = gesture.view as? MLNMapView,
                  draggingWaypointId == nil else { return }
            view.provider.cancelAtlasPitch(atlasPitchGeneration)
            view.provider.onUserCameraGesture?(map.camera.heading)
        }

        @objc func tapped(_ gesture: UITapGestureRecognizer) {
            guard let map = gesture.view as? MLNMapView else { return }
            let location = gesture.location(in: map)
            let point = map.convert(location, toCoordinateFrom: map)
            let geoPoint = RedactedGeoPoint(latDeg: point.latitude, lonDeg: point.longitude)
            if view.settings.style == .privacyZoneEditor {
                guard !view.settings.isPrivacyZoneCenterLocked, view.select != nil else { return }
                isProgrammaticPrivacyCentering = true
                map.setCenter(point, animated: view.settings.animateCamera)
                isProgrammaticPrivacyCentering = false
                view.provider.setPrivacyZonePreviewCenter(geoPoint)
                view.select?(geoPoint)
                return
            }
            if view.settings.isRouteBuilderActive, let routeTap = view.provider.onRouteBuilderTapWithHitRadius {
                let hitMeters = ExactWaypointRouteBuilder.hitRadiusMetersForZoom(
                    zoomLevel: map.zoomLevel,
                    latitudeDeg: point.latitude
                )
                routeTap(geoPoint, hitMeters)
                return
            }
            view.select?(geoPoint)
        }

        @objc func longPressed(_ gesture: UILongPressGestureRecognizer) {
            guard let map = gesture.view as? MLNMapView,
                  view.settings.isRouteBuilderActive else { return }
            let location = gesture.location(in: map)
            let coord = map.convert(location, toCoordinateFrom: map)
            let geoPoint = RedactedGeoPoint(latDeg: coord.latitude, lonDeg: coord.longitude)

            switch gesture.state {
            case .began:
                var bestId: String?
                var bestScreenDist: CGFloat = 32.0
                for pin in view.provider.exactWaypoints {
                    let pt = map.convert(
                        CLLocationCoordinate2D(latitude: pin.coordinate.latDeg, longitude: pin.coordinate.lonDeg),
                        toPointTo: map
                    )
                    let dist = hypot(pt.x - location.x, pt.y - location.y)
                    if dist <= bestScreenDist {
                        bestScreenDist = dist
                        bestId = pin.id
                    }
                }
                guard let hitId = bestId else { return }
                draggingWaypointId = hitId
                map.isScrollEnabled = false
                TvHaptics.trigger(.mediumImpact)
                view.provider.onDragExactWaypoint?(hitId, geoPoint, false)

            case .changed:
                guard let activeId = draggingWaypointId else { return }
                view.provider.onDragExactWaypoint?(activeId, geoPoint, false)

            case .ended, .cancelled, .failed:
                guard let activeId = draggingWaypointId else { return }
                draggingWaypointId = nil
                map.isScrollEnabled = (view.settings.style != .sharePostcard)
                view.provider.onDragExactWaypoint?(activeId, geoPoint, true)

            default:
                break
            }
        }

        var protectsPostcardRoute: Bool {
            view.settings.style == .sharePostcard && view.settings.privacyZoneMasked
                && !view.provider.maskedPrivacyZones.isEmpty && view.provider.route.count >= 2
        }

        func mapView(_ map: MLNMapView, regionWillChangeAnimated animated: Bool) {
            #if canImport(Metal) && canImport(MetalKit)
            macro58?.setInteracting(true)
            #endif
            if let generation = atlasPitchGeneration, view.provider.awaitsAtlasPitch(on: map, generation: generation),
               map.gestureRecognizers?.contains(where: {
                   $0.state == .began || $0.state == .changed || $0.state == .ended
               }) == true {
                view.provider.cancelAtlasPitch(generation)
            }
            guard postcardFrame?.routeZoom != nil else { return }
            changingPostcardProjection = true
            coverPostcard(map)
        }

        func mapViewRegionIsChanging(_ map: MLNMapView) {
            guard !protectsPostcardRoute else { return }
            let currentPitch = Double(map.camera.pitch)
            if currentPitch > Cartography35HorizonPolicy.maxCameraPitchDeg + 0.5 {
                let clampedCam = map.camera
                clampedCam.pitch = CGFloat(Cartography35HorizonPolicy.maxCameraPitchDeg)
                map.camera = clampedCam
                view.provider.updateLiveCameraPitch(Cartography35HorizonPolicy.maxCameraPitchDeg)
            } else {
                view.provider.updateLiveCameraPitch(currentPitch)
            }
        }

        private func publishAtlasViewport(on map: MLNMapView) {
            guard view.settings.style == .atlasCorridor, CLLocationCoordinate2DIsValid(map.centerCoordinate) else { return }
            let center = RedactedGeoPoint(latDeg: map.centerCoordinate.latitude, lonDeg: map.centerCoordinate.longitude)
            let zoom = map.zoomLevel
            let revision = view.revision
            let sample = LiveMapLibreViewportProvider.AtlasViewport(center: center, zoom: zoom) { [weak self, weak map] in
                guard let self, let map else { return false }
                return view.provider.currentAtlasMap === map && view.provider.revision == revision
                    && view.settings.style == .atlasCorridor && !view.isPreview && !view.settings.isRouteBuilderActive
                    && map.window != nil && !map.isHidden && !map.bounds.isEmpty && zoom.isFinite
                    && map.centerCoordinate.latitude == center.latDeg && map.centerCoordinate.longitude == center.lonDeg
                    && map.zoomLevel == zoom
            }
            view.provider.submitAtlasViewport(sample, on: map)
        }

        func mapView(_ map: MLNMapView, regionDidChangeAnimated animated: Bool) {
            #if canImport(Metal) && canImport(MetalKit)
            macro58?.setInteracting(false)
            #endif
            if !protectsPostcardRoute { view.provider.updateLiveCameraPitch(Double(map.camera.pitch)) }
            let routeScaleChanged = postcardFrame?.routeZoom.map { $0 != map.zoomLevel } ?? false
            if let frame = postcardFrame, frame.routeZoom != nil, map === view.provider.latestPostcardMapView,
               frame.revision == view.provider.revision,
               changingPostcardProjection || !frame.matchesProjection(zoom: map.zoomLevel, pitch: Double(map.camera.pitch)),
               let style = map.style {
                coverPostcard(map)
                changingPostcardProjection = false
                syncRouteOverlay(on: style, map: map)
            }
            if view.settings.style == .atlasCorridor, CLLocationCoordinate2DIsValid(map.centerCoordinate) {
                let center = RedactedGeoPoint(latDeg: map.centerCoordinate.latitude, lonDeg: map.centerCoordinate.longitude)
                view.provider.plannerCenter = center
                publishAtlasViewport(on: map)
            }
            if view.settings.style == .privacyZoneEditor,
               !view.settings.isPrivacyZoneCenterLocked,
               !isProgrammaticPrivacyCentering {
                let c = map.centerCoordinate
                if CLLocationCoordinate2DIsValid(c), !(c.latitude == 0 && c.longitude == 0) {
                    let geo = RedactedGeoPoint(latDeg: c.latitude, lonDeg: c.longitude)
                    view.provider.setPrivacyZonePreviewCenter(geo)
                    view.provider.onPrivacyZoneCameraCenterChanged?(geo)
                }
            }
            if view.settings.isFogOverlayVisible,
               view.settings.style != .coldStartFog,
               let style = map.style {
                let rawViewport = visibleNativeViewport(of: map)
                let zoom = map.zoomLevel
                if routeScaleChanged || FogViewportCoveragePolicy.shouldSubmitDuringGesture(
                    visible: rawViewport,
                    zoom: zoom,
                    coveredBounds: coveredFogBounds,
                    lastZoom: lastFogZoom
                ) {
                    syncFogOverlay(on: map, style: style)
                }
            }
        }

        private func visibleNativeViewport(of map: MLNMapView) -> NativeFogViewportBBox {
            let bounds = map.visibleCoordinateBounds
            let minLat = max(-85.0, min(bounds.sw.latitude, bounds.ne.latitude))
            let maxLat = min(85.0, max(bounds.sw.latitude, bounds.ne.latitude))
            // Preserve sw.longitude -> ne.longitude ordering so antimeridian-crossing viewports keep minLon > maxLon.
            return NativeFogViewportBBox(
                minLat: minLat,
                maxLat: maxLat,
                minLon: FogViewportCoveragePolicy.normalizedLon(bounds.sw.longitude),
                maxLon: FogViewportCoveragePolicy.normalizedLon(bounds.ne.longitude)
            )
        }

        private func visibleGeoBounds(of map: MLNMapView) -> GeoBoundingBox {
            let bounds = map.visibleCoordinateBounds
            let minLat = min(bounds.sw.latitude, bounds.ne.latitude)
            let maxLat = max(bounds.sw.latitude, bounds.ne.latitude)
            let minLon = min(bounds.sw.longitude, bounds.ne.longitude)
            let maxLon = max(bounds.sw.longitude, bounds.ne.longitude)
            return GeoBoundingBox(
                minLat: max(-85.0, minLat),
                maxLat: min(85.0, maxLat),
                minLon: max(-180.0, minLon),
                maxLon: min(180.0, maxLon)
            )
        }

        var postcardFrame: PostcardFrame?
        private var changingPostcardProjection = false
        private weak var postcardCover: UIView?

        func coverPostcard(_ map: MLNMapView) {
            guard postcardCover?.superview == nil else { return }
            view.provider.awaitPostcardFrame(on: map)
            let cover = UIView(frame: map.bounds)
            cover.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            let fogColor: UIColor = .init(view.theme.colors.mapFogFill)
            cover.backgroundColor = fogColor.withAlphaComponent(1)
            map.addSubview(cover)
            postcardCover = cover
        }

        private func restoreAtlasPitchIfNeeded(on map: MLNMapView) {
            guard let generation = atlasPitchGeneration, view.provider.awaitsAtlasPitch(on: map, generation: generation),
                  map.delegate === self, map.window != nil, map.style != nil, !view.reduceMotion,
                  let pitch = view.provider.takeAtlasPitch(
                    on: map, generation: generation, settings: view.settings,
                    size: map.bounds.size, actual: Double(map.camera.pitch)
                  ) else { return }
            // Holding altitude fixed while tilting would change the current zoom.
            let camera = map.camera
            camera.pitch = CGFloat(pitch)
            camera.altitude = MLNAltitudeForZoomLevel(
                map.zoomLevel, camera.pitch, camera.centerCoordinate.latitude, map.bounds.size
            )
            map.setCamera(camera, animated: false)
            view.provider.updateLiveCameraPitch(Double(map.camera.pitch))
        }

        func mapViewDidFinishRenderingFrame(_ map: MLNMapView, fullyRendered: Bool) {
            if fullyRendered && view.settings.style == .atlasCorridor {
                view.provider.confirmAtlasSource(on: map)
                // A revision can invalidate the last camera callback while the new style loads.
                if view.provider.needsAtlasViewportFrame { publishAtlasViewport(on: map) }
            }
            restoreAtlasPitchIfNeeded(on: map)
            guard postcardFrame != nil, !changingPostcardProjection else { return }
            postcardFrame?.didRender(on: map, fullyRendered: fullyRendered)
            if !fullyRendered { coverPostcard(map) }
        }

        func mapViewDidBecomeIdle(_ map: MLNMapView) {
            restoreAtlasPitchIfNeeded(on: map)
            guard !changingPostcardProjection, let postcardFrame, let cover = postcardCover else { return }
            view.provider.acceptPostcard(postcardFrame, on: map, cover: cover)
        }

        func mapView(_ map: MLNMapView, didFinishLoading style: MLNStyle) {
            elevationFrame = nil
            elevationSyncCache.invalidate()
            cancelActiveCloudBandsTask()
            cloudBandsGate.resetForStyleChange()
            coveredFogBounds = nil
            lastFogZoom = nil
            if view.settings.style != .sharePostcard {
                let reader = MapCameraProjectionLayer(identifier: MapCameraProjectionLayer.layerID)
                reader.didProject = { [weak self, weak map, weak reader] next in
                    guard let self, let map, reader === self.projectionReader, let style = map.style else { return }
                    let model = MapElevation(theme: self.view.theme, pitch: next.pitch, projection: next.projection)
                    self.elevationFrame = next
                    #if canImport(Metal) && canImport(MetalKit)
                    let interacting = map.gestureRecognizers?.contains(where: {
                        $0.state == .began || $0.state == .changed
                    }) == true
                    self.macro58?.updateCamera(
                        frame: next,
                        isInteracting: interacting,
                        isRecordingActive: self.isLiveRecordingActive
                    )
                    if self.view.settings.isFogOverlayVisible {
                        self.reconcileMacroDeckLayer(
                            on: map,
                            style: style,
                            allowBuildingsUpdate: true
                        )
                    } else {
                        let sig = ElevationSyncSignature(
                            styleToken: UInt(bitPattern: ObjectIdentifier(style)),
                            themeKey: Cartography35PatternAtlas.themeCacheKey(for: self.view.theme),
                            zoom: next.zoom,
                            pitch: next.pitch,
                            maxSlope: next.projection.maxSlope,
                            heightFactor: model.heightFactor,
                            usesGpuMacroDeck: false,
                            macroLayerActive: false
                        )
                        let decision = self.elevationSyncCache.evaluate(
                            signature: sig,
                            rawHeightFactor: model.heightFactor,
                            allowBuildingsUpdate: true
                        )
                        if decision.shouldSyncDecks || decision.shouldUpdateBuildings {
                            Cartography35FogStyleApplier.syncElevation(
                                on: style,
                                model: model,
                                zoom: next.zoom,
                                updateBuildings: decision.shouldUpdateBuildings,
                                updateDecks: decision.shouldSyncDecks,
                                usesGpuMacroDeck: false,
                                cache: &self.elevationSyncCache
                            )
                        }
                    }
                    #else
                    let sig = ElevationSyncSignature(
                        styleToken: UInt(bitPattern: ObjectIdentifier(style)),
                        themeKey: Cartography35PatternAtlas.themeCacheKey(for: self.view.theme),
                        zoom: next.zoom,
                        pitch: next.pitch,
                        maxSlope: next.projection.maxSlope,
                        heightFactor: model.heightFactor,
                        usesGpuMacroDeck: false,
                        macroLayerActive: false
                    )
                    let decision = self.elevationSyncCache.evaluate(
                        signature: sig,
                        rawHeightFactor: model.heightFactor,
                        allowBuildingsUpdate: true
                    )
                    if decision.shouldSyncDecks || decision.shouldUpdateBuildings {
                        Cartography35FogStyleApplier.syncElevation(
                            on: style,
                            model: model,
                            zoom: next.zoom,
                            updateBuildings: decision.shouldUpdateBuildings,
                            updateDecks: decision.shouldSyncDecks,
                            usesGpuMacroDeck: false,
                            cache: &self.elevationSyncCache
                        )
                    }
                    #endif
                }
                projectionReader = reader
                style.addLayer(reader)
            } else {
                projectionReader = nil
            }
            // INVARIANT: Register Cartography 3.5 procedural cloud/stipple patterns synchronously in didFinishLoadingStyle.
            Cartography35PatternAtlas.registerImages(on: style, theme: view.theme)
            // Style loading can precede layout and must not replay a consumed or cancelled pitch.
            if view.settings.style != .atlasCorridor
                || (atlasPitchGeneration == nil && view.settings.cameraTrackingMode != .freePan) {
                applyStylePitch(on: map)
            }
            changingPostcardProjection = false
            syncDynamicOverlays(on: map, style: style)
            if view.settings.isRouteBuilderActive {
                fitCameraToRouteAndWaypoints(on: map, animated: false)
            }
        }

        private func applyStylePitch(on map: MLNMapView) {
            let camera = map.camera
            let resolvedPitch: Double
            #if DEBUG
            if let qaPitch = DebugMapCameraOverride.pitch {
                resolvedPitch = Cartography35HorizonPolicy.clampedPitch(qaPitch)
            } else {
                resolvedPitch = Cartography35HorizonPolicy.clampedPitch(view.settings.cameraPitchDeg)
            }
            #else
            resolvedPitch = Cartography35HorizonPolicy.clampedPitch(view.settings.cameraPitchDeg)
            #endif
            camera.pitch = protectsPostcardRoute ? 0 : CGFloat(resolvedPitch)
            map.camera = camera
            if !protectsPostcardRoute { view.provider.updateLiveCameraPitch(resolvedPitch) }
        }

        func fitCameraToRouteAndWaypoints(on map: MLNMapView, animated: Bool) {
            var coords: [CLLocationCoordinate2D] = []
            coords.reserveCapacity(view.provider.exactWaypoints.count + view.provider.atlasLine.count)
            for pin in view.provider.exactWaypoints where view.provider.plannerPreview == nil {
                coords.append(CLLocationCoordinate2D(latitude: pin.coordinate.latDeg, longitude: pin.coordinate.lonDeg))
            }
            for pt in view.provider.atlasLine {
                coords.append(CLLocationCoordinate2D(latitude: pt.latDeg, longitude: pt.lonDeg))
            }
            guard coords.count >= 2 else { return }

            var minLat = coords[0].latitude
            var maxLat = coords[0].latitude
            var minLon = coords[0].longitude
            var maxLon = coords[0].longitude
            for c in coords {
                minLat = min(minLat, c.latitude)
                maxLat = max(maxLat, c.latitude)
                minLon = min(minLon, c.longitude)
                maxLon = max(maxLon, c.longitude)
            }
            guard (maxLat - minLat) > 0.0002 || (maxLon - minLon) > 0.0002 else { return }

            let bounds = MLNCoordinateBounds(
                sw: CLLocationCoordinate2D(latitude: minLat, longitude: minLon),
                ne: CLLocationCoordinate2D(latitude: maxLat, longitude: maxLon)
            )
            // INVARIANT: MLNMapView.setCamera applies map.contentInset.bottom on top of edgePadding; subtract existing contentInset.bottom to avoid double-counting and keep pins 1..8 + route centered in the visible top map window.
            let measuredBottom = CGFloat(view.dynamicBottomInset ?? 0)
            let desiredBottom: CGFloat = view.settings.isRouteBuilderElevationExpanded
                ? max(measuredBottom + 24.0, 580.0)
                : max(measuredBottom + 24.0, 380.0)
            let remainingBottomPad = max(36.0, desiredBottom - map.contentInset.bottom)
            if view.provider.plannerPreview != nil {
                // A fitted camera converted to altitude and reapplied loses its padding on inset viewports.
                let top = max(120, map.safeAreaInsets.top + 76)
                let bottom = min(measuredBottom + 40, max(0, map.bounds.height - top - 56))
                map.setVisibleCoordinateBounds(
                    bounds, edgePadding: UIEdgeInsets(top: top, left: 48, bottom: bottom, right: 48),
                    animated: false, completionHandler: nil
                )
                return
            }
            let insets = UIEdgeInsets(top: 172, left: 56, bottom: remainingBottomPad, right: 56)
            let fitted = map.cameraThatFitsCoordinateBounds(bounds, edgePadding: insets)
            map.setCamera(fitted, withDuration: animated ? 0.28 : 0.0, animationTimingFunction: nil)
        }

        func syncDynamicOverlays(
            on map: MLNMapView,
            style overrideStyle: MLNStyle? = nil,
            plan: MapOverlaySyncPlan = .allOverlays
        ) {
            guard let style = overrideStyle ?? map.style else { return }
            if plan.syncDemRelief {
                syncDemReliefOverlay(on: style)
            }
            if plan.syncFog || plan.syncLiveRideOverlay {
                syncFogOverlay(on: map, style: style)
            }
            if plan.syncPrivacyZone {
                syncPrivacyZoneOverlay(on: map, style: style)
            }
            if plan.syncManualHexes {
                syncManualHexOverlays(on: style)
            }
            if plan.syncRoute {
                syncRouteOverlay(on: style, map: map)
            }
            if plan.syncLiveRideOverlay {
                syncLiveRideTrackOverlay(on: style)
            }
            if plan.syncExactWaypoints {
                syncExactWaypointPins(on: style)
            }
            if plan.syncElevationScrub {
                syncElevationScrubMarker(on: style)
            }
            if plan.syncManualHexes || plan.syncExactWaypoints || plan.syncElevationScrub || plan.syncRoute || plan.syncLiveRideOverlay {
                ensurePinsAboveRoute(on: style)
            }
            if plan.syncUserLocation || plan.syncLiveRideOverlay || plan.syncRoute {
                syncUserLocationPuck(on: map, style: style)
            }
        }

        private func syncManualHexOverlays(on style: MLNStyle) {
            let selected = view.provider.manualSelectedHexes
            guard view.settings.style == .atlasCorridor, !selected.isEmpty else {
                for layerId in [Self.manualHexPinsLayerId, Self.manualHexStrokeLayerId, Self.manualHexFillLayerId] {
                    if let layer = style.layer(withIdentifier: layerId) {
                        style.removeLayer(layer)
                    }
                }
                for sourceId in [Self.manualHexPinsSourceId, Self.manualHexPolygonsSourceId] {
                    if let source = style.source(withIdentifier: sourceId) {
                        style.removeSource(source)
                    }
                }
                return
            }

            for pinNumber in 1...ManualHexRoutePlanner.maxSelectedHexes {
                let imageName = "manual-hex-pin-\(pinNumber)"
                if let rendered = Self.renderNumberedAmberPinImage(number: pinNumber, theme: view.theme) {
                    style.setImage(rendered, forName: imageName)
                }
            }

            let polygonFeatures: [MLNPolygonFeature] = selected.map { hex in
                var ring = ManualHexRoutePlanner.makeHexPolygonCoordinates(center: hex.center, radiusMeters: 96.0)
                    .map { CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg) }
                return MLNPolygonFeature(coordinates: &ring, count: UInt(ring.count))
            }
            let polygonShape = MLNShapeCollectionFeature(shapes: polygonFeatures)

            let pinFeatures: [MLNPointFeature] = selected.enumerated().map { idx, hex in
                let feature = MLNPointFeature()
                feature.coordinate = CLLocationCoordinate2D(latitude: hex.center.latDeg, longitude: hex.center.lonDeg)
                let number = min(max(idx + 1, 1), ManualHexRoutePlanner.maxSelectedHexes)
                feature.attributes = ["icon": "manual-hex-pin-\(number)"]
                return feature
            }
            let pinShape = MLNShapeCollectionFeature(shapes: pinFeatures)

            if let polySource = style.source(withIdentifier: Self.manualHexPolygonsSourceId) as? MLNShapeSource {
                polySource.shape = polygonShape
            } else {
                let fillColor: UIColor = .init(view.theme.colors.accentAmber)
                let polySource = MLNShapeSource(identifier: Self.manualHexPolygonsSourceId, shape: polygonShape, options: nil)
                style.addSource(polySource)
                let fillLayer = MLNFillStyleLayer(identifier: Self.manualHexFillLayerId, source: polySource)
                fillLayer.fillColor = NSExpression(forConstantValue: fillColor)
                fillLayer.fillOpacity = NSExpression(forConstantValue: 0.30)
                let strokeLayer = MLNLineStyleLayer(identifier: Self.manualHexStrokeLayerId, source: polySource)
                strokeLayer.lineColor = NSExpression(forConstantValue: fillColor)
                strokeLayer.lineWidth = NSExpression(forConstantValue: 2.5)
                Cartography35FogStyleApplier.insertGroundedLayer(
                    strokeLayer,
                    in: style,
                    before: [
                        Self.routeCasingLayerId,
                        Self.routeLayerId,
                        Self.liveTrackCasingLayerId,
                        VectorFogLayerPolicy.fogHexFacetLayerId,
                        FogLayerZOrderPolicy.buildings3DLayerId,
                    ]
                )
                style.insertLayer(fillLayer, below: strokeLayer)
            }

            if let pinSource = style.source(withIdentifier: Self.manualHexPinsSourceId) as? MLNShapeSource {
                pinSource.shape = pinShape
            } else {
                let pinSource = MLNShapeSource(identifier: Self.manualHexPinsSourceId, shape: pinShape, options: nil)
                style.addSource(pinSource)
                let pinLayer = MLNSymbolStyleLayer(identifier: Self.manualHexPinsLayerId, source: pinSource)
                pinLayer.iconImageName = NSExpression(forKeyPath: "icon")
                pinLayer.iconAllowsOverlap = NSExpression(forConstantValue: true)
                pinLayer.iconIgnoresPlacement = NSExpression(forConstantValue: true)
                let layerIds = style.layers.map(\.identifier)
                let upperPinIds: Set<String> = [
                    Self.exactWaypointsLayerId,
                    Self.userLocationHaloLayerId,
                    Self.userLocationDotLayerId,
                    Self.directionalPuckLayerId,
                ]
                if let upperId = layerIds.first(where: { upperPinIds.contains($0) }),
                   let upperLayer = style.layer(withIdentifier: upperId) {
                    style.insertLayer(pinLayer, below: upperLayer)
                } else {
                    style.addLayer(pinLayer)
                }
            }
        }

        private func ensurePinsAboveRoute(on style: MLNStyle) {
            let topRouteIds: Set<String> = [
                Self.routeXrayLayerId,
                Self.liveTrackXrayLayerId,
            ]
            let layerIds = style.layers.map(\.identifier)
            guard let highestRouteIdx = layerIds.lastIndex(where: { topRouteIds.contains($0) }),
                  let highestRouteLayer = style.layer(withIdentifier: layerIds[highestRouteIdx]) else {
                return
            }
            var anchor: MLNStyleLayer = highestRouteLayer
            for topLayerId in [Self.elevationScrubLayerId, Self.manualHexPinsLayerId, Self.exactWaypointsLayerId] {
                guard let topLayer = style.layer(withIdentifier: topLayerId) else { continue }
                let currentIds = style.layers.map(\.identifier)
                if let topIdx = currentIds.firstIndex(of: topLayerId),
                   let anchorIdx = currentIds.firstIndex(of: anchor.identifier),
                   topIdx < anchorIdx {
                    style.removeLayer(topLayer)
                    style.insertLayer(topLayer, above: anchor)
                }
                anchor = topLayer
            }
        }

        private func syncExactWaypointPins(on style: MLNStyle) {
            let preview = view.provider.plannerPreview
            let pins = preview == nil ? view.provider.exactWaypoints : []
            guard view.settings.style == .atlasCorridor, !pins.isEmpty || preview?.isEmpty == false else {
                if let layer = style.layer(withIdentifier: Self.exactWaypointsLayerId) {
                    style.removeLayer(layer)
                }
                if let source = style.source(withIdentifier: Self.exactWaypointsSourceId) {
                    style.removeSource(source)
                }
                return
            }

            for pinNumber in 1...ExactWaypointRouteBuilder.maxWaypoints {
                let imageName = "exact-waypoint-pin-\(pinNumber)"
                if let rendered = Self.renderExactWaypointPinImage(number: pinNumber, theme: view.theme) {
                    style.setImage(rendered, forName: imageName)
                }
            }

            var features: [MLNPointFeature] = pins.enumerated().map { idx, pin in
                let feature = MLNPointFeature()
                feature.coordinate = CLLocationCoordinate2D(latitude: pin.coordinate.latDeg, longitude: pin.coordinate.lonDeg)
                let num = min(max(idx + 1, 1), ExactWaypointRouteBuilder.maxWaypoints)
                feature.attributes = ["icon": "exact-waypoint-pin-\(num)"]
                return feature
            }
            if let preview, let start = preview.first, let finish = preview.last {
                for label in ["A", "B", ""] {
                    if let image = Self.renderExactWaypointPinImage(number: 0, theme: view.theme, label: label) {
                        style.setImage(image, forName: "preview-" + (label.isEmpty ? "new" : label))
                    }
                }
                func append(_ point: RedactedGeoPoint, _ label: String) {
                    let feature = MLNPointFeature()
                    feature.coordinate = CLLocationCoordinate2D(latitude: point.latDeg, longitude: point.lonDeg)
                    feature.attributes = ["icon": "preview-" + label]
                    features.append(feature)
                }
                for point in view.provider.forecastMarkers where point != start && point != finish {
                    append(point, "new")
                }
                append(start, "A")
                if !view.provider.plannerLoop { append(finish, "B") }
            }
            let collection = MLNShapeCollectionFeature(shapes: features)

            if let source = style.source(withIdentifier: Self.exactWaypointsSourceId) as? MLNShapeSource {
                source.shape = collection
            } else {
                let source = MLNShapeSource(identifier: Self.exactWaypointsSourceId, shape: collection, options: nil)
                style.addSource(source)
                let layer = MLNSymbolStyleLayer(identifier: Self.exactWaypointsLayerId, source: source)
                layer.iconImageName = NSExpression(forKeyPath: "icon")
                layer.iconAllowsOverlap = NSExpression(forConstantValue: true)
                layer.iconIgnoresPlacement = NSExpression(forConstantValue: true)
                let layerIds = style.layers.map(\.identifier)
                let puckIds: Set<String> = [
                    Self.userLocationHaloLayerId,
                    Self.userLocationDotLayerId,
                    Self.directionalPuckLayerId,
                ]
                if let puckId = layerIds.first(where: { puckIds.contains($0) }),
                   let puckLayer = style.layer(withIdentifier: puckId) {
                    style.insertLayer(layer, below: puckLayer)
                } else {
                    style.addLayer(layer)
                }
            }
        }

        private func syncElevationScrubMarker(on style: MLNStyle) {
            guard let coord = view.provider.elevationScrubCoordinate,
                  view.settings.style == .atlasCorridor || view.settings.style == .reliefHillshade else {
                if let layer = style.layer(withIdentifier: Self.elevationScrubLayerId) {
                    style.removeLayer(layer)
                }
                if let source = style.source(withIdentifier: Self.elevationScrubSourceId) {
                    style.removeSource(source)
                }
                return
            }

            let feature = MLNPointFeature()
            feature.coordinate = CLLocationCoordinate2D(latitude: coord.latDeg, longitude: coord.lonDeg)
            if let source = style.source(withIdentifier: Self.elevationScrubSourceId) as? MLNShapeSource {
                source.shape = feature
            } else {
                let source = MLNShapeSource(identifier: Self.elevationScrubSourceId, shape: feature, options: nil)
                style.addSource(source)
                let layer = MLNCircleStyleLayer(identifier: Self.elevationScrubLayerId, source: source)
                let fillColor: UIColor = .init(view.theme.colors.accentPrimary)
                let borderColor: UIColor = .init(view.theme.colors.mapPinBorder)
                layer.circleRadius = NSExpression(forConstantValue: 7.5)
                layer.circleColor = NSExpression(forConstantValue: fillColor)
                layer.circleStrokeColor = NSExpression(forConstantValue: borderColor)
                layer.circleStrokeWidth = NSExpression(forConstantValue: 2.5)
                let layerIds = style.layers.map(\.identifier)
                let upperIds: Set<String> = [
                    Self.manualHexPinsLayerId,
                    Self.exactWaypointsLayerId,
                    Self.userLocationHaloLayerId,
                    Self.userLocationDotLayerId,
                    Self.directionalPuckLayerId,
                ]
                if let upperId = layerIds.first(where: { upperIds.contains($0) }),
                   let upperLayer = style.layer(withIdentifier: upperId) {
                    style.insertLayer(layer, below: upperLayer)
                } else {
                    style.addLayer(layer)
                }
            }
        }

        private static func renderExactWaypointPinImage(
            number: Int,
            theme: TvTheme,
            label: String? = nil
        ) -> UIImage? {
            let dot = label == ""
            let diameter = dot ? theme.metrics.spacingSm : theme.metrics.spacingXl + (label == nil ? theme.metrics.spacingXs : theme.metrics.spacingMd)
            let borderWidth = theme.elevation.dock.sunlightBorderWidth + theme.elevation.cardSubtle.sunlightBorderWidth * 0.5
            let badge = ZStack {
                Circle()
                    .fill(dot ? theme.colors.mapPinBorder : theme.colors.mapPinFill)
                Circle()
                    .strokeBorder(dot ? theme.colors.mapPinFill : theme.colors.mapPinBorder, lineWidth: borderWidth)
                Text(label ?? "\(number)")
                    .tvTextStyle(theme.typography.captionMetric)
                    .fontWeight(.bold)
                    .foregroundStyle(theme.colors.mapPinInk)
            }
            .frame(width: diameter, height: diameter)
            .tvTheme(theme)

            let renderer = ImageRenderer(content: badge)
            renderer.scale = UIScreen.main.scale
            return renderer.uiImage
        }

        private static func renderNumberedAmberPinImage(
            number: Int,
            theme: TvTheme
        ) -> UIImage? {
            renderExactWaypointPinImage(number: number, theme: theme)
        }

        private func syncUserLocationPuck(on map: MLNMapView, style: MLNStyle) {
            let isActiveRideHud = view.settings.style == .sunlightActiveRide
            let showPuck = isActiveRideHud || LiveMapLibreViewportProvider.shouldShowUserLocation(
                style: view.settings.style,
                isLocationAuthorized: view.settings.isLocationAuthorized,
                privacyZoneMasked: view.settings.privacyZoneMasked
            )
            let coord = LiveMapLibreViewportProvider.resolveUserLocationPuckCoordinate(
                isActiveRideHud: isActiveRideHud,
                mapUserLocation: map.showsUserLocation ? AtlasMapView.validCoordinate(from: map.userLocation?.location) : nil,
                latestUserLocation: view.latestUserLocation,
                liveSessionTrackLast: view.provider.liveSessionTrack.last
            )

            guard showPuck, let coord else {
                for layerId in [Self.directionalPuckLayerId, Self.userLocationDotLayerId, Self.userLocationHaloLayerId] {
                    if let layer = style.layer(withIdentifier: layerId) {
                        style.removeLayer(layer)
                    }
                }
                if let source = style.source(withIdentifier: Self.userLocationSourceId) {
                    style.removeSource(source)
                }
                return
            }

            let feature = MLNPointFeature()
            feature.coordinate = CLLocationCoordinate2D(latitude: coord.latDeg, longitude: coord.lonDeg)

            if isActiveRideHud {
                let bearingDeg = LiveMapLibreViewportProvider.resolvedActiveRideBearingDegrees(
                    liveTrack: view.provider.liveSessionTrack,
                    plannedRoute: view.provider.route,
                    fallbackHeading: view.settings.cameraBearingDeg
                )
                feature.attributes = ["bearing": bearingDeg]

                for legacyId in [Self.userLocationDotLayerId, Self.userLocationHaloLayerId] {
                    if let legacy = style.layer(withIdentifier: legacyId) {
                        style.removeLayer(legacy)
                    }
                }

                let styleId = ObjectIdentifier(style)
                let themeKey = "\(view.theme.preset.rawValue)-\(view.theme.mode.rawValue)"
                if cachedDirectionalPuckStyleId != styleId
                    || cachedDirectionalPuckThemeKey != themeKey
                    || style.image(forName: Self.directionalPuckImageId) == nil {
                    let puckImage: UIImage?
                    if let cached = Self.directionalPuckImageCache[themeKey] {
                        puckImage = cached
                    } else if let rendered = Self.renderDirectionalRiderPuckImage(theme: view.theme) {
                        Self.directionalPuckImageCache[themeKey] = rendered
                        puckImage = rendered
                    } else {
                        puckImage = nil
                    }
                    if let puckImage {
                        style.setImage(puckImage, forName: Self.directionalPuckImageId)
                        cachedDirectionalPuckStyleId = styleId
                        cachedDirectionalPuckThemeKey = themeKey
                    }
                }

                if let source = style.source(withIdentifier: Self.userLocationSourceId) as? MLNShapeSource {
                    source.shape = feature
                } else {
                    let source = MLNShapeSource(identifier: Self.userLocationSourceId, shape: feature, options: nil)
                    style.addSource(source)
                }

                if style.layer(withIdentifier: Self.directionalPuckLayerId) == nil,
                   let source = style.source(withIdentifier: Self.userLocationSourceId) {
                    let symbolLayer = MLNSymbolStyleLayer(identifier: Self.directionalPuckLayerId, source: source)
                    symbolLayer.iconImageName = NSExpression(forConstantValue: Self.directionalPuckImageId)
                    symbolLayer.iconRotation = NSExpression(forKeyPath: "bearing")
                    symbolLayer.iconRotationAlignment = NSExpression(forConstantValue: "map")
                    symbolLayer.iconAllowsOverlap = NSExpression(forConstantValue: true)
                    symbolLayer.iconIgnoresPlacement = NSExpression(forConstantValue: true)
                    style.addLayer(symbolLayer)
                }
                return
            }

            if let directional = style.layer(withIdentifier: Self.directionalPuckLayerId) {
                style.removeLayer(directional)
            }

            if let source = style.source(withIdentifier: Self.userLocationSourceId) as? MLNShapeSource {
                source.shape = feature
                return
            }

            let source = MLNShapeSource(identifier: Self.userLocationSourceId, shape: feature, options: nil)
            style.addSource(source)

            let haloLayer = MLNCircleStyleLayer(identifier: Self.userLocationHaloLayerId, source: source)
            let accentColor: UIColor = .init(view.theme.colors.accentCorridor)
            let ringColor: UIColor = .init(view.theme.colors.surfaceDock)
            haloLayer.circleRadius = NSExpression(forConstantValue: 18.0)
            haloLayer.circleColor = NSExpression(forConstantValue: accentColor)
            haloLayer.circleOpacity = NSExpression(forConstantValue: 0.22)
            style.addLayer(haloLayer)

            let dotLayer = MLNCircleStyleLayer(identifier: Self.userLocationDotLayerId, source: source)
            dotLayer.circleRadius = NSExpression(forConstantValue: 8.0)
            dotLayer.circleColor = NSExpression(forConstantValue: accentColor)
            dotLayer.circleStrokeColor = NSExpression(forConstantValue: ringColor)
            dotLayer.circleStrokeWidth = NSExpression(forConstantValue: 3.0)
            style.addLayer(dotLayer)
        }

        private static func renderDirectionalRiderPuckImage(theme: TvTheme) -> UIImage? {
            let outerDiameter = theme.metrics.spacing2xl + theme.metrics.spacingSm
            let innerDiameter = theme.metrics.spacingXl + theme.metrics.spacingSm
            let ringWidth = theme.metrics.spacingXs * 0.75
            let puck = ZStack {
                Circle()
                    .fill(theme.colors.accentRoutePrimary.opacity(0.22))
                    .frame(width: outerDiameter, height: outerDiameter)
                Circle()
                    .fill(theme.colors.accentRoutePrimary)
                    .frame(width: innerDiameter, height: innerDiameter)
                    .overlay(
                        Circle()
                            .strokeBorder(theme.colors.surfacePrimary, lineWidth: ringWidth)
                    )
                Image(systemName: "location.north.fill")
                    .font(theme.typography.symbolFont(size: theme.metrics.spacingMd + theme.metrics.spacingXs, weight: .bold))
                    .foregroundStyle(theme.colors.inkOnAccent)
            }
            .frame(width: outerDiameter, height: outerDiameter)
            .tvTheme(theme)

            let renderer = ImageRenderer(content: puck)
            renderer.scale = UIScreen.main.scale
            return renderer.uiImage
        }

        private typealias Dem = Cartography35DemReliefCache

        private func syncDemReliefOverlay(on style: MLNStyle) {
            let presentation = DemPresentation(theme: view.theme, reduceMotion: view.reduceMotion)
            let fade = MLNTransition(duration: presentation.duration, delay: 0)
            demReliefFadeOutTask?.cancel()
            demReliefFadeOutTask = nil
            var active = false
            if view.settings.isReliefMode, view.theme.mode != .sunlightHud,
               let dem = view.activeDemRelief, dem.bbox == view.packBBox,
               dem.packId == view.basemap?.deletingLastPathComponent().lastPathComponent,
               dem.presetKey == Cartography35PatternAtlas.themeCacheKey(for: view.theme) {
                if appliedDemDescriptorKey != dem.id || style.source(withIdentifier: Dem.hillshadeSourceId) == nil {
                    appliedDemDescriptorKey = installRelief(dem, on: style) ? dem.id : nil
                }
                active = appliedDemDescriptorKey == dem.id
            }
            guard let raster = style.layer(withIdentifier: Dem.hillshadeLayerId) as? MLNRasterStyleLayer,
                  let lines = style.layer(withIdentifier: Dem.contoursLineLayerId) as? MLNLineStyleLayer,
                  let labels = style.layer(withIdentifier: Dem.contoursLabelLayerId) as? MLNSymbolStyleLayer else { return }
            let contours = active && view.settings.isContoursVisible
            if active { raster.isVisible = true }
            if contours {
                lines.isVisible = true
                labels.isVisible = true
            }
            raster.rasterOpacityTransition = fade
            raster.rasterOpacity = NSExpression(forConstantValue: active ? 0.94 : 0)
            lines.lineOpacityTransition = fade
            lines.lineOpacity = contours
                ? NSExpression(mglJSONObject: ["case", ["==", ["get", "major"], 1], presentation.major, presentation.minor])
                : NSExpression(forConstantValue: 0)
            labels.textOpacityTransition = contours ? MLNTransition(duration: 0, delay: 0) : fade
            labels.textOpacity = NSExpression(forConstantValue: contours ? 1.0 : 0)
            if contours {
                #if DEBUG
                DemTiming.mark("labels-submitted")
                #endif
                return
            }
            demReliefFadeOutTask = Task { @MainActor [weak style] in
                try? await Task.sleep(for: .seconds(presentation.duration))
                guard !Task.isCancelled, let style else { return }
                style.layer(withIdentifier: Dem.hillshadeLayerId)?.isVisible = active
                style.layer(withIdentifier: Dem.contoursLineLayerId)?.isVisible = false
                style.layer(withIdentifier: Dem.contoursLabelLayerId)?.isVisible = false
                if !active {
                    for id in [Dem.contoursLabelLayerId, Dem.contoursLineLayerId, Dem.hillshadeLayerId] {
                        if let layer = style.layer(withIdentifier: id) { style.removeLayer(layer) }
                    }
                    for id in [Dem.contoursSourceId, Dem.hillshadeSourceId] {
                        if let source = style.source(withIdentifier: id) { style.removeSource(source) }
                    }
                }
            }
        }

        private func installRelief(_ dem: Cartography35DemReliefDescriptor, on style: MLNStyle) -> Bool {
            guard let water = style.layer(withIdentifier: "waterways")
                    ?? style.layer(withIdentifier: "waterways-tunnel") ?? style.layer(withIdentifier: "water"),
                  let buildings = style.layer(withIdentifier: FogLayerZOrderPolicy.buildings3DLayerId),
                  let shape = try? MLNShape(data: dem.contours, encoding: String.Encoding.utf8.rawValue) else { return false }
            for id in [Dem.contoursLabelLayerId, Dem.contoursLineLayerId, Dem.hillshadeLayerId] {
                if let layer = style.layer(withIdentifier: id) { style.removeLayer(layer) }
            }
            for id in [Dem.contoursSourceId, Dem.hillshadeSourceId] {
                if let source = style.source(withIdentifier: id) { style.removeSource(source) }
            }
            let b = dem.bbox
            let quad = MLNCoordinateQuad(
                topLeft: CLLocationCoordinate2D(latitude: b.maxLat, longitude: b.minLon),
                bottomLeft: CLLocationCoordinate2D(latitude: b.minLat, longitude: b.minLon),
                bottomRight: CLLocationCoordinate2D(latitude: b.minLat, longitude: b.maxLon),
                topRight: CLLocationCoordinate2D(latitude: b.maxLat, longitude: b.maxLon)
            )
            let hillshade = MLNImageSource(identifier: Dem.hillshadeSourceId, coordinateQuad: quad, image: UIImage(cgImage: dem.image))
            let contours = MLNShapeSource(identifier: Dem.contoursSourceId, shape: shape, options: nil)
            style.addSource(hillshade)
            style.addSource(contours)

            let raster = MLNRasterStyleLayer(identifier: Dem.hillshadeLayerId, source: hillshade)
            raster.minimumZoomLevel = 7
            raster.rasterResamplingMode = NSExpression(forConstantValue: "linear")
            raster.rasterOpacity = NSExpression(forConstantValue: 0)
            style.insertLayer(raster, below: water)

            let contourColor: UIColor = .init(view.theme.mapFog.contour.color)
            let haloColor: UIColor = .init(view.theme.mapFog.labelHalo.color)
            let color = contourColor.withAlphaComponent(1)
            let lines = MLNLineStyleLayer(identifier: Dem.contoursLineLayerId, source: contours)
            lines.minimumZoomLevel = 10.5
            lines.lineCap = NSExpression(forConstantValue: "round")
            lines.lineJoin = NSExpression(forConstantValue: "round")
            lines.lineColor = NSExpression(forConstantValue: color)
            lines.lineWidth = NSExpression(format: "TERNARY(major == 1, 1.75, 0.95)")
            lines.lineOpacity = NSExpression(forConstantValue: 0)
            style.insertLayer(lines, above: raster)

            let labels = MLNSymbolStyleLayer(identifier: Dem.contoursLabelLayerId, source: contours)
            labels.minimumZoomLevel = 11.5
            labels.predicate = NSPredicate(format: "major == 1")
            labels.symbolPlacement = NSExpression(forConstantValue: "line")
            labels.symbolSpacing = NSExpression(forConstantValue: 220)
            labels.text = NSExpression(mglJSONObject: ["concat", ["to-string", ["get", "ele"]], " м"])
            labels.textFontNames = NSExpression(forConstantValue: [OfflineAtlasStyle.fontRegular])
            labels.textFontSize = NSExpression(forConstantValue: 11)
            labels.textPadding = NSExpression(forConstantValue: 6)
            labels.maximumTextAngle = NSExpression(forConstantValue: 30)
            let elevationInk: UIColor = .init(view.theme.colors.inkPrimary)
            labels.textColor = NSExpression(forConstantValue: elevationInk)
            labels.textOpacity = NSExpression(forConstantValue: 0)
            labels.textHaloColor = NSExpression(forConstantValue: haloColor.withAlphaComponent(1))
            labels.textHaloWidth = NSExpression(forConstantValue: 1.8)
            labels.textHaloBlur = NSExpression(forConstantValue: 0.3)
            if let cloud = style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMicroLayerId) {
                style.insertLayer(labels, above: cloud)
            } else if let anchor = style.layers.first(where: { FogLayerZOrderPolicy.aboveFogLayerIds.contains($0.identifier) }) {
                style.insertLayer(labels, below: anchor)
            } else {
                style.insertLayer(labels, above: buildings)
            }
            return true
        }

        private func syncFogOverlay(on map: MLNMapView, style: MLNStyle) {
            if let legacyFog = style.layer(withIdentifier: Self.fogLayerId) {
                style.removeLayer(legacyFog)
            }
            let fogLayerIds = [
                VectorFogLayerPolicy.fogFrontierStrokeLayerId,
                VectorFogLayerPolicy.fogFrontierHaloLayerId,
                VectorFogLayerPolicy.fogFrontierMistOuterLayerId,
                VectorFogLayerPolicy.fogCloudMicroLayerId,
                VectorFogLayerPolicy.fogCloudCrownLayerId,
                VectorFogLayerPolicy.fogCloudMacroLayerId,
                VectorFogLayerPolicy.fogHexFacetLayerId,
                VectorFogLayerPolicy.fogFillLayerId,
                VectorFogLayerPolicy.legacyFogFillLayerId,
                VectorFogLayerPolicy.legacyFogHexFacetLayerId,
                VectorFogLayerPolicy.legacyFogFrontierHaloLayerId,
                VectorFogLayerPolicy.legacyFogFrontierStrokeLayerId,
            ]
            let fogSourceIds = [
                VectorFogLayerPolicy.deckSourceId,
                VectorFogLayerPolicy.fogFrontierSourceId,
                VectorFogLayerPolicy.fogHexFacetSourceId,
                VectorFogLayerPolicy.fogFillSourceId,
            ]

            guard view.settings.isFogOverlayVisible else {
                cancelActiveCloudBandsTask()
                cloudBandsGate.resetForStyleChange()
                elevationSyncCache.invalidate()
                #if canImport(Metal) && canImport(MetalKit)
                if let old = macro58 {
                    old.retire()
                    if style.layer(withIdentifier: old.identifier) === old {
                        style.removeLayer(old)
                    }
                    macro58 = nil
                }
                #endif
                for layerId in fogLayerIds {
                    if let existing = style.layer(withIdentifier: layerId) {
                        style.removeLayer(existing)
                    }
                }
                for sourceId in fogSourceIds {
                    if let existing = style.source(withIdentifier: sourceId) {
                        style.removeSource(existing)
                    }
                }
                return
            }

            let isColdOnboarding = view.settings.style == .coldStartFog
            let shouldMaskPrivacy = LiveMapLibreViewportProvider.shouldMaskPrivacyZones(
                style: view.settings.style,
                privacyZoneMasked: view.settings.privacyZoneMasked
            )
            // INVARIANT: Build sharp 120-deg H3 fog mask, frontier rings, and facets via C++20 NativeFogUnionSession
            // (TV_FOG_UNION_STYLE_SHARP_HEX, CHAIKIN = 0, zoom-LOD + overscan window, 0 per-frame H3 FFI calls).
            let visible = visibleGeoBounds(of: map)
            let rawViewport = visibleNativeViewport(of: map)
            let zoom = map.zoomLevel
            let fogGeo: FogUnionGeometry = isColdOnboarding
                ? .empty
                : view.provider.buildViewportSharpHexFogUnion(
                    visibleBounds: visible,
                    rawViewportBounds: rawViewport,
                    zoom: zoom,
                    maskPrivacyZones: shouldMaskPrivacy,
                    includeLiveSessionCells: !shouldMaskPrivacy
                )
            coveredFogBounds = FogViewportCoveragePolicy.expandedViewportBounds(
                minLat: rawViewport.minLat,
                maxLat: rawViewport.maxLat,
                minLon: rawViewport.minLon,
                maxLon: rawViewport.maxLon
            )
            lastFogZoom = zoom
            let protectPostcard = shouldMaskPrivacy && view.settings.style == .sharePostcard
            let isLiveInteractive = view.settings.style != .sharePostcard && !view.isPreview
            #if canImport(Metal) && canImport(MetalKit)
            let canHostMacro = isLiveInteractive && view.theme.mode != .sunlightHud
            if !canHostMacro {
                if let old = macro58 {
                    old.retire()
                    if style.layer(withIdentifier: old.identifier) === old {
                        style.removeLayer(old)
                    }
                    macro58 = nil
                }
            } else {
                if let old = macro58, old.style != nil && old.style !== style {
                    old.retire()
                    macro58 = nil
                }
                let maskEpoch = currentMacroMaskEpoch(maskPrivacyZones: shouldMaskPrivacy)
                let layer = macro58 ?? Macro58Layer(identifier: VectorFogLayerPolicy.fogCloudMacroLayerId)
                macro58 = layer
                layer.onReadinessChanged = { [weak self, weak map] in
                    guard let self, let map, let style = map.style else { return }
                    self.reconcileMacroDeckLayer(on: map, style: style)
                }
                let isEmptyMask = isColdOnboarding || (fogGeo.revealedHoles.isEmpty && fogGeo.enclosedFogIslands.isEmpty)
                layer.submit(
                    on: map,
                    theme: view.theme,
                    provider: view.provider,
                    maskEpoch: maskEpoch,
                    geometryRevision: view.provider.fogCellsRevision,
                    maskPrivacyZones: shouldMaskPrivacy,
                    includeLiveSessionCells: !shouldMaskPrivacy,
                    isEmptyMask: isEmptyMask,
                    cameraFrame: elevationFrame
                )
                let useGpuDeck = zoom >= SharpHexNativeFogUnionRunner.streetDetailMinZoom && layer.hasValidMacroDeckFrame
                elevationSyncCache.invalidate()
                let bandsPlan = scheduleCloudBandsIfNeeded(on: map, style: style, fogGeo: fogGeo, live: true)
                Cartography35FogStyleApplier.applyFogLayers(
                    on: style,
                    fogGeo: fogGeo,
                    theme: view.theme,
                    frame: elevationFrame,
                    live: true,
                    macroOverride: useGpuDeck ? layer : nil,
                    usesGpuMacroDeck: useGpuDeck,
                    deckShapeOverride: bandsPlan.override,
                    preserveExistingDeckShape: bandsPlan.preserveExisting
                )
                if useGpuDeck {
                    layer.setNeedsDisplay()
                }
                return
            }
            #endif
            elevationSyncCache.invalidate()
            let effectiveFogGeo = protectPostcard ? view.provider.postcardFog(fogGeo, viewport: rawViewport, zoom: zoom) : fogGeo
            let bandsPlan = scheduleCloudBandsIfNeeded(on: map, style: style, fogGeo: effectiveFogGeo, live: isLiveInteractive)
            Cartography35FogStyleApplier.applyFogLayers(
                on: style,
                fogGeo: effectiveFogGeo,
                theme: view.theme,
                frame: elevationFrame,
                live: isLiveInteractive,
                macroOverride: nil,
                usesGpuMacroDeck: false,
                deckShapeOverride: bandsPlan.override,
                preserveExistingDeckShape: bandsPlan.preserveExisting
            )
        }

        private func syncLiveRideTrackOverlay(on style: MLNStyle) {
            let pts = view.provider.liveSessionTrack
            let isAllowedStyle = view.settings.style == .sunlightActiveRide
                || view.settings.style == .atlasCorridor
                || view.settings.style == .postRideCelebration
            let shouldMaskPrivacy = LiveMapLibreViewportProvider.shouldMaskPrivacyZones(
                style: view.settings.style,
                privacyZoneMasked: view.settings.privacyZoneMasked
            )
            let segments: [[RedactedGeoPoint]] = isAllowedStyle
                ? (shouldMaskPrivacy
                    ? LiveMapLibreViewportProvider.filterRouteSegments(pts, excluding: view.provider.maskedPrivacyZones)
                    : (pts.count >= 2 ? [pts] : []))
                : []
            guard !segments.isEmpty else {
                for layerId in [
                    Self.liveTrackXrayLayerId,
                    Self.liveTrackCasingHudTopLayerId,
                    Self.liveTrackLayerId,
                    Self.liveTrackCasingLayerId,
                ] {
                    if let existing = style.layer(withIdentifier: layerId) {
                        style.removeLayer(existing)
                    }
                }
                if let source = style.source(withIdentifier: Self.liveTrackSourceId) {
                    style.removeSource(source)
                }
                return
            }

            let polylines: [MLNPolyline] = segments.map { seg in
                let coords = seg.map { CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg) }
                return MLNPolyline(coordinates: coords, count: UInt(coords.count))
            }
            let shape: MLNShape = polylines.count == 1 ? polylines[0] : MLNMultiPolyline(polylines: polylines)
            // INVARIANT: Active Ride HUD uses deep cobalt accentRoutePrimary (#002A80 in Sunlight HUD) matching Odin banner & H3 hexes.
            let trackColor: UIColor = view.settings.style == .sunlightActiveRide
                ? .init(view.theme.colors.accentRoutePrimary)
                : .init(view.theme.colors.mapTrack)
            let casingColor: UIColor = .init(view.theme.colors.mapRouteCasing)
            let xrayOpacity = RouteLineLayerPolicy.xrayOpacity(for: view.theme)
            let showsHudTopCasing = RouteLineLayerPolicy.showsHudTopCasing(for: view.theme)

            if let source = style.source(withIdentifier: Self.liveTrackSourceId) as? MLNShapeSource {
                source.shape = shape
                if let layer = style.layer(withIdentifier: Self.liveTrackLayerId) as? MLNLineStyleLayer {
                    layer.lineColor = NSExpression(forConstantValue: trackColor)
                }
                if let casing = style.layer(withIdentifier: Self.liveTrackCasingLayerId) as? MLNLineStyleLayer {
                    casing.lineColor = NSExpression(forConstantValue: casingColor)
                }
                if let hudTopCasing = style.layer(withIdentifier: Self.liveTrackCasingHudTopLayerId) as? MLNLineStyleLayer {
                    hudTopCasing.isVisible = showsHudTopCasing
                    hudTopCasing.lineColor = NSExpression(forConstantValue: casingColor)
                }
                if let xray = style.layer(withIdentifier: Self.liveTrackXrayLayerId) as? MLNLineStyleLayer {
                    xray.lineColor = NSExpression(forConstantValue: trackColor)
                    xray.lineOpacity = NSExpression(forConstantValue: NSNumber(value: xrayOpacity))
                }
                return
            }

            let source = MLNShapeSource(identifier: Self.liveTrackSourceId, shape: shape, options: nil)
            style.addSource(source)

            // Pass 1 (grounded strictly below buildings-3d): solid cased active track
            let casing = MLNLineStyleLayer(identifier: Self.liveTrackCasingLayerId, source: source)
            casing.lineColor = NSExpression(forConstantValue: casingColor)
            casing.lineWidth = NSExpression(forConstantValue: 7.0)
            casing.lineCap = NSExpression(forConstantValue: "round")
            casing.lineJoin = NSExpression(forConstantValue: "round")

            let line = MLNLineStyleLayer(identifier: Self.liveTrackLayerId, source: source)
            line.lineColor = NSExpression(forConstantValue: trackColor)
            line.lineWidth = NSExpression(forConstantValue: 4.5)
            line.lineCap = NSExpression(forConstantValue: "round")
            line.lineJoin = NSExpression(forConstantValue: "round")

            Cartography35FogStyleApplier.insertGroundedLayer(
                line,
                in: style,
                before: [
                    VectorFogLayerPolicy.fogHexFacetLayerId,
                    FogLayerZOrderPolicy.buildings3DLayerId,
                ]
            )
            style.insertLayer(casing, below: line)

            // Pass 2 (above place-city & 3D clouds, below scrub/pins/puck): translucent X-ray peek-through active track
            let hudTopCasing = MLNLineStyleLayer(identifier: Self.liveTrackCasingHudTopLayerId, source: source)
            hudTopCasing.isVisible = showsHudTopCasing
            hudTopCasing.lineColor = NSExpression(forConstantValue: casingColor)
            hudTopCasing.lineWidth = NSExpression(forConstantValue: 7.0)
            hudTopCasing.lineCap = NSExpression(forConstantValue: "round")
            hudTopCasing.lineJoin = NSExpression(forConstantValue: "round")

            let xrayLine = MLNLineStyleLayer(identifier: Self.liveTrackXrayLayerId, source: source)
            xrayLine.lineColor = NSExpression(forConstantValue: trackColor)
            xrayLine.lineWidth = NSExpression(forConstantValue: 4.5)
            xrayLine.lineOpacity = NSExpression(forConstantValue: NSNumber(value: xrayOpacity))
            xrayLine.lineCap = NSExpression(forConstantValue: "round")
            xrayLine.lineJoin = NSExpression(forConstantValue: "round")

            Cartography35FogStyleApplier.insertXrayRouteLayer(xrayLine, in: style)
            style.insertLayer(hudTopCasing, below: xrayLine)
        }

        private func syncRouteOverlay(on style: MLNStyle, map: MLNMapView) {
            let routeLayerIds = [
                Self.routeXrayLayerId,
                Self.routeCasingHudTopLayerId,
                Self.routeLayerId,
                Self.routeCasingLayerId,
            ]
            if view.settings.style == .coldStartFog || view.settings.style == .privacyZoneEditor {
                for layerId in routeLayerIds {
                    if let existingLayer = style.layer(withIdentifier: layerId) {
                        style.removeLayer(existingLayer)
                    }
                }
                if let existingSource = style.source(withIdentifier: Self.routeSourceId) {
                    style.removeSource(existingSource)
                }
                return
            }
            let shouldMaskPrivacy = LiveMapLibreViewportProvider.shouldMaskPrivacyZones(
                style: view.settings.style,
                privacyZoneMasked: view.settings.privacyZoneMasked
            )
            let line = view.settings.style == .atlasCorridor ? view.provider.atlasLine : view.provider.route
            let isPostcardTrack = view.settings.style == .sharePostcard
            let protectedTrack = protectsPostcardRoute
            let routeSegments: [[RedactedGeoPoint]]?
            if protectedTrack {
                routeSegments = PostcardRouteMask.segments(
                    line, zones: view.provider.maskedPrivacyZones, trim: view.provider.privacyTrimMeters, zoom: map.zoomLevel
                )
            } else {
                routeSegments = shouldMaskPrivacy
                    ? LiveMapLibreViewportProvider.filterRouteSegments(line, excluding: view.provider.maskedPrivacyZones)
                    : (line.count >= 2 ? [line] : [])
            }
            if isPostcardTrack {
                coverPostcard(map)
                postcardFrame = routeSegments.map { _ in
                    PostcardFrame(
                        map: map, revision: view.revision, masked: view.settings.privacyZoneMasked,
                        fogVisible: view.settings.isFogOverlayVisible, routeZoom: protectedTrack ? map.zoomLevel : nil
                    )
                }
            }

            guard let routeSegments, !routeSegments.isEmpty else {
                for layerId in routeLayerIds {
                    if let existingLayer = style.layer(withIdentifier: layerId) {
                        style.removeLayer(existingLayer)
                    }
                }
                if let existingSource = style.source(withIdentifier: Self.routeSourceId) {
                    style.removeSource(existingSource)
                }
                return
            }

            let polylines = routeSegments.map { segment -> MLNPolyline in
                let coords = segment.map { CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg) }
                return MLNPolyline(coordinates: coords, count: UInt(coords.count))
            }
            let shape: MLNShape = polylines.count == 1 ? polylines[0] : MLNMultiPolyline(polylines: polylines)
            let stroke: UIColor = .init(view.theme.colors.accentRoutePrimary)
            let casingColor: UIColor = .init(view.theme.colors.mapRouteCasing)
            let selectedLightPreview = view.isPreview && !view.settings.isRouteBuilderActive &&
                view.theme.mode == .atlasLight && !view.theme.isDarkAppearance
            let xrayOpacity = selectedLightPreview ? 1.0 : RouteLineLayerPolicy.xrayOpacity(for: view.theme)
            let showsHudTopCasing = RouteLineLayerPolicy.showsHudTopCasing(for: view.theme)
            let lineWidthExpr: NSExpression = isPostcardTrack
                ? NSExpression(forConstantValue: PostcardRouteMask.strokeWidth)
                : NSExpression(
                    forMLNInterpolating: .zoomLevelVariable,
                    curveType: .linear,
                    parameters: nil,
                    stops: NSExpression(forConstantValue: [
                        10: NSNumber(value: RouteLineLayerPolicy.routeWidthMinPt),
                        15: NSNumber(value: RouteLineLayerPolicy.routeWidthMaxPt),
                    ])
                )
            let casingWidthExpr: NSExpression = isPostcardTrack
                ? NSExpression(forConstantValue: PostcardRouteMask.casingWidth)
                : NSExpression(
                    forMLNInterpolating: .zoomLevelVariable,
                    curveType: .linear,
                    parameters: nil,
                    stops: NSExpression(forConstantValue: [
                        10: NSNumber(value: RouteLineLayerPolicy.routeCasingWidthMinPt),
                        15: NSNumber(value: RouteLineLayerPolicy.routeCasingWidthMaxPt),
                    ])
                )

            if let existingSource = style.source(withIdentifier: Self.routeSourceId) as? MLNShapeSource {
                existingSource.shape = shape
                if let existingCasing = style.layer(withIdentifier: Self.routeCasingLayerId) as? MLNLineStyleLayer {
                    existingCasing.lineColor = NSExpression(forConstantValue: casingColor)
                    existingCasing.lineWidth = casingWidthExpr
                    existingCasing.lineDashPattern = nil
                }
                if let existingLayer = style.layer(withIdentifier: Self.routeLayerId) as? MLNLineStyleLayer {
                    existingLayer.lineColor = NSExpression(forConstantValue: stroke)
                    existingLayer.lineWidth = lineWidthExpr
                    existingLayer.lineDashPattern = nil
                }
                if let existingHudCasing = style.layer(withIdentifier: Self.routeCasingHudTopLayerId) as? MLNLineStyleLayer {
                    existingHudCasing.isVisible = showsHudTopCasing
                    existingHudCasing.lineColor = NSExpression(forConstantValue: casingColor)
                    existingHudCasing.lineWidth = casingWidthExpr
                    existingHudCasing.lineDashPattern = nil
                }
                if let existingXray = style.layer(withIdentifier: Self.routeXrayLayerId) as? MLNLineStyleLayer {
                    existingXray.lineColor = NSExpression(forConstantValue: stroke)
                    existingXray.lineWidth = lineWidthExpr
                    existingXray.lineOpacity = NSExpression(forConstantValue: NSNumber(value: xrayOpacity))
                    existingXray.lineDashPattern = nil
                }
                return
            }

            let source = MLNShapeSource(
                identifier: Self.routeSourceId, shape: shape, options: protectedTrack ? [.simplificationTolerance: 0] : nil
            )
            style.addSource(source)

            // INVARIANT: Pass 1 grounded below buildings-3d — 100% solid 2-layer cased route (0 dashes).
            let casingLayer = MLNLineStyleLayer(identifier: Self.routeCasingLayerId, source: source)
            casingLayer.lineColor = NSExpression(forConstantValue: casingColor)
            casingLayer.lineWidth = casingWidthExpr
            casingLayer.lineCap = NSExpression(forConstantValue: "round")
            casingLayer.lineJoin = NSExpression(forConstantValue: "round")
            casingLayer.lineDashPattern = nil

            let layer = MLNLineStyleLayer(identifier: Self.routeLayerId, source: source)
            layer.lineColor = NSExpression(forConstantValue: stroke)
            layer.lineWidth = lineWidthExpr
            layer.lineCap = NSExpression(forConstantValue: "round")
            layer.lineJoin = NSExpression(forConstantValue: "round")
            layer.lineDashPattern = nil

            Cartography35FogStyleApplier.insertGroundedLayer(
                layer,
                in: style,
                before: [
                    Self.liveTrackCasingLayerId,
                    VectorFogLayerPolicy.fogHexFacetLayerId,
                    FogLayerZOrderPolicy.buildings3DLayerId,
                ]
            )
            style.insertLayer(casingLayer, below: layer)

            // INVARIANT: Pass 2 above place-city & 3D clouds, strictly below pins/cursor/puck — translucent peek-through (100% opaque + white casing in Sunlight HUD).
            let hudTopCasingLayer = MLNLineStyleLayer(identifier: Self.routeCasingHudTopLayerId, source: source)
            hudTopCasingLayer.isVisible = showsHudTopCasing
            hudTopCasingLayer.lineColor = NSExpression(forConstantValue: casingColor)
            hudTopCasingLayer.lineWidth = casingWidthExpr
            hudTopCasingLayer.lineCap = NSExpression(forConstantValue: "round")
            hudTopCasingLayer.lineJoin = NSExpression(forConstantValue: "round")
            hudTopCasingLayer.lineDashPattern = nil

            let xrayLayer = MLNLineStyleLayer(identifier: Self.routeXrayLayerId, source: source)
            xrayLayer.lineColor = NSExpression(forConstantValue: stroke)
            xrayLayer.lineWidth = lineWidthExpr
            xrayLayer.lineOpacity = NSExpression(forConstantValue: NSNumber(value: xrayOpacity))
            xrayLayer.lineCap = NSExpression(forConstantValue: "round")
            xrayLayer.lineJoin = NSExpression(forConstantValue: "round")
            xrayLayer.lineDashPattern = nil

            Cartography35FogStyleApplier.insertXrayRouteLayer(
                xrayLayer,
                in: style,
                before: [Self.liveTrackCasingHudTopLayerId, Self.liveTrackXrayLayerId]
            )
            style.insertLayer(hudTopCasingLayer, below: xrayLayer)
        }

        func syncPrivacyZoneOverlay(on map: MLNMapView, style overrideStyle: MLNStyle? = nil) {
            guard let style = overrideStyle ?? map.style else { return }
            guard view.settings.style == .privacyZoneEditor, let previewCenter = view.privacyPreviewCenter else {
                removePrivacyZoneOverlay(from: style)
                return
            }

            let ringPoints = LiveMapLibreViewportProvider.makePrivacyCircleCoordinates(
                center: previewCenter,
                radiusMeters: Double(view.settings.privacyRadiusMeters),
                segments: 48
            )
            var ringCoords = ringPoints.map { CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg) }
            if let first = ringCoords.first {
                ringCoords.append(first)
            }
            let polygon = MLNPolygon(coordinates: &ringCoords, count: UInt(ringCoords.count))
            let centerPoint = MLNPointFeature()
            centerPoint.coordinate = CLLocationCoordinate2D(latitude: previewCenter.latDeg, longitude: previewCenter.lonDeg)

            if let circleSource = style.source(withIdentifier: Self.privacyCircleSourceId) as? MLNShapeSource,
               let centerSource = style.source(withIdentifier: Self.privacyCenterSourceId) as? MLNShapeSource {
                circleSource.shape = polygon
                centerSource.shape = centerPoint
                return
            }

            removePrivacyZoneOverlay(from: style)

            let circleSource = MLNShapeSource(identifier: Self.privacyCircleSourceId, shape: polygon, options: nil)
            style.addSource(circleSource)

            let fillLayer = MLNFillStyleLayer(identifier: Self.privacyFillLayerId, source: circleSource)
            let baseFillColor: UIColor = .init(view.theme.colors.mapPrivacyZone)
            fillLayer.fillColor = NSExpression(forConstantValue: baseFillColor.withAlphaComponent(1.0))
            fillLayer.fillOpacity = NSExpression(forConstantValue: view.theme.rawColors.mapPrivacyZone.alpha)

            let strokeLayer = MLNLineStyleLayer(identifier: Self.privacyStrokeLayerId, source: circleSource)
            let strokeColor: UIColor = .init(view.theme.colors.accentCorridor)
            strokeLayer.lineColor = NSExpression(forConstantValue: strokeColor)
            strokeLayer.lineWidth = NSExpression(forConstantValue: 2.5)
            strokeLayer.lineDashPattern = NSExpression(forConstantValue: [6, 4])

            let centerSource = MLNShapeSource(identifier: Self.privacyCenterSourceId, shape: centerPoint, options: nil)
            style.addSource(centerSource)

            let centerLayer = MLNCircleStyleLayer(identifier: Self.privacyCenterLayerId, source: centerSource)
            let centerFillColor: UIColor = .init(view.theme.colors.surfaceInversePill)
            let centerStrokeColor: UIColor = .init(view.theme.colors.surfaceDock)
            centerLayer.circleRadius = NSExpression(forConstantValue: 7.0)
            centerLayer.circleColor = NSExpression(forConstantValue: centerFillColor)
            centerLayer.circleStrokeColor = NSExpression(forConstantValue: centerStrokeColor)
            centerLayer.circleStrokeWidth = NSExpression(forConstantValue: 2.5)

            // Anchor privacy-zone-* explicitly above place-city and strictly below Pass-2 X-ray routes & pins.
            let layerIds = style.layers.map(\.identifier)
            if let upperAnchorId = FogLayerZOrderPolicy.lowestPrivacyZoneUpperAnchorLayerId(in: layerIds),
               let upperAnchor = style.layer(withIdentifier: upperAnchorId) {
                style.insertLayer(centerLayer, below: upperAnchor)
            } else if let placeCity = style.layer(withIdentifier: FogLayerZOrderPolicy.placeCityLayerId) {
                style.insertLayer(centerLayer, above: placeCity)
            } else {
                style.addLayer(centerLayer)
            }
            style.insertLayer(strokeLayer, below: centerLayer)
            style.insertLayer(fillLayer, below: strokeLayer)
        }

        private func removePrivacyZoneOverlay(from style: MLNStyle) {
            for layerId in [Self.privacyCenterLayerId, Self.privacyStrokeLayerId, Self.privacyFillLayerId] {
                if let layer = style.layer(withIdentifier: layerId) {
                    style.removeLayer(layer)
                }
            }
            for sourceId in [Self.privacyCenterSourceId, Self.privacyCircleSourceId] {
                if let source = style.source(withIdentifier: sourceId) {
                    style.removeSource(source)
                }
            }
        }
    }
}
#endif
