import CoreImage
import MapFogEngine
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem

@MainActor
public final class LiveMapLibreViewportProvider: TraVerseMapViewportProviding, ObservableObject {
    public nonisolated static let defaultOverviewCenter = RedactedGeoPoint(latDeg: 55.751244, lonDeg: 37.618423)

    private let regionPacksRoot: URL
    public private(set) var basemap: URL?
    public private(set) var route: [RedactedGeoPoint]
    private(set) var cells: [FogCellInput]
    @Published private(set) var revision: UInt64 = 0
    @Published public private(set) var recenterRevision: UInt64 = 0
    @Published public private(set) var privacyZonePreviewCenter: RedactedGeoPoint?
    public private(set) var maskedPrivacyZones: [NativeCircle] = []
    private var reloadID: UInt64 = 0
    private let viewports = NSHashTable<AtlasFogViewport>.weakObjects()
    public private(set) var center: RedactedGeoPoint
    #if canImport(MapLibre) && canImport(UIKit)
    private weak var latestPostcardMapView: MLNMapView?
    #endif

    public nonisolated static func shouldShowUserLocation(
        style: TraVerseMapBackdropStyle,
        isLocationAuthorized: Bool
    ) -> Bool {
        style != .sharePostcard && isLocationAuthorized
    }

    public var hasInstalledPack: Bool { basemap != nil }

    public init(installedPack: URL, regionPacksRoot: URL, route: [RedactedGeoPoint], cells: [FogCellInput], center: RedactedGeoPoint) throws {
        let root = regionPacksRoot.resolvingSymlinksInPath().standardizedFileURL
        self.regionPacksRoot = root
        self.basemap = try Self.validatedBasemapURL(installedPack: installedPack, regionPacksRoot: root)
        self.route = route
        self.cells = cells
        self.center = center
    }

    public init(
        regionPacksRoot: URL,
        route: [RedactedGeoPoint] = [],
        cells: [FogCellInput] = [],
        center: RedactedGeoPoint = LiveMapLibreViewportProvider.defaultOverviewCenter
    ) {
        self.regionPacksRoot = regionPacksRoot.resolvingSymlinksInPath().standardizedFileURL
        self.basemap = nil
        self.route = route
        self.cells = cells
        self.center = center
    }

    public func mountInstalledPack(
        _ installedPack: URL,
        center: RedactedGeoPoint? = nil,
        route: [RedactedGeoPoint]? = nil
    ) throws {
        let validated = try Self.validatedBasemapURL(installedPack: installedPack, regionPacksRoot: regionPacksRoot)
        self.basemap = validated
        if let center { self.center = center }
        if let route { self.route = route }
        revision &+= 1
    }

    public func updateRoute(_ route: [RedactedGeoPoint]) {
        self.route = route
        revision &+= 1
    }

    public static func firstInstalledPackDirectory(in regionPacksRoot: URL) -> URL? {
        let fm = FileManager.default
        let root = regionPacksRoot.resolvingSymlinksInPath().standardizedFileURL
        guard let children = try? fm.contentsOfDirectory(
            at: root,
            includingPropertiesForKeys: [.isDirectoryKey],
            options: [.skipsHiddenFiles]
        ) else {
            return nil
        }
        for candidate in children.sorted(by: { $0.lastPathComponent < $1.lastPathComponent }) {
            let isDir = (try? candidate.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) == true
            guard isDir else { continue }
            let manifestURL = candidate.appendingPathComponent("manifest.json")
            if fm.fileExists(atPath: manifestURL.path),
               (try? validatedBasemapURL(installedPack: candidate, regionPacksRoot: root)) != nil {
                return candidate
            }
        }
        return nil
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
        recenterRevision &+= 1
    }

    public func setPrivacyZonePreviewCenter(_ center: RedactedGeoPoint?) {
        guard privacyZonePreviewCenter != center else { return }
        privacyZonePreviewCenter = center
    }

    public func updateMaskedPrivacyZones(_ zones: [NativeCircle]) {
        let same = maskedPrivacyZones.count == zones.count && zip(maskedPrivacyZones, zones).allSatisfy { lhs, rhs in
            lhs.lat == rhs.lat && lhs.lon == rhs.lon && lhs.radiusMeters == rhs.radiusMeters
        }
        guard !same else { return }
        maskedPrivacyZones = zones
        for viewport in viewports.allObjects where viewport.excludesPrivacyZones {
            let filtered = Self.filterCells(cells, excluding: zones)
            try? viewport.replaceCells(filtered)
        }
        revision &+= 1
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

    public static let minPerExportTrimMeters: Double = 50.0
    public static let maxPerExportTrimMeters: Double = 150.0

    public static func resolvePerExportTrimMeters(_ override: Double? = nil) -> Double {
        if let override, override.isFinite {
            return max(minPerExportTrimMeters, min(override, maxPerExportTrimMeters))
        }
        return Double.random(in: minPerExportTrimMeters...maxPerExportTrimMeters)
    }

    public static func isCoordinate(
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
        var segments: [[RedactedGeoPoint]] = []
        var current: [RedactedGeoPoint] = []
        let epsilon = 1e-9

        for idx in 0..<(points.count - 1) {
            let start = points[idx]
            let end = points[idx + 1]
            var allowed: [(Double, Double)] = [(0.0, 1.0)]

            for zone in activeZones {
                let effectiveRadius = zone.radiusMeters + trimMeters
                guard let clipped = clippedParameterRange(
                    start: start,
                    end: end,
                    centerLat: zone.lat,
                    centerLon: zone.lon,
                    radiusMeters: effectiveRadius
                ) else {
                    continue
                }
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
                let segStart = lo <= epsilon ? start : interpolateCoordinate(start, end, t: lo)
                let segEnd = hi >= 1.0 - epsilon ? end : interpolateCoordinate(start, end, t: hi)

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

    private static func clippedParameterRange(
        start: RedactedGeoPoint,
        end: RedactedGeoPoint,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Double
    ) -> (lower: Double, upper: Double)? {
        let metersPerDegLat = 111_320.0
        let cosLat = max(1e-6, cos(centerLat * .pi / 180.0))
        let metersPerDegLon = metersPerDegLat * cosLat

        let ax = (start.lonDeg - centerLon) * metersPerDegLon
        let ay = (start.latDeg - centerLat) * metersPerDegLat
        let bx = (end.lonDeg - centerLon) * metersPerDegLon
        let by = (end.latDeg - centerLat) * metersPerDegLat

        let dx = bx - ax
        let dy = by - ay
        let a = dx * dx + dy * dy
        let c = ax * ax + ay * ay - radiusMeters * radiusMeters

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

    public static func filterCells(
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
        reloadID &+= 1
        let request = reloadID
        let updated = try await Task.detached(priority: .userInitiated) {
            try await readIDs().map { id in
                let center = try nativeCore.cellToLatLng(id)
                let parent = try nativeCore.cellToParent(id, resolution: 7)
                return FogCellInput(cellId: id, parentBucketId: parent, centerLat: center.lat, centerLon: center.lon)
            }
        }.value
        guard request == reloadID, updated != cells else { return }
        let maskedForShare = Self.filterCells(updated, excluding: maskedPrivacyZones)
        for viewport in viewports.allObjects {
            try viewport.replaceCells(viewport.excludesPrivacyZones ? maskedForShare : updated)
        }
        cells = updated
        revision &+= 1
    }

    func openViewport(excludesPrivacyZones: Bool = false) throws -> AtlasFogViewport {
        let controller = try makeController(excludesPrivacyZones: excludesPrivacyZones)
        let viewport = AtlasFogViewport(controller: controller, excludesPrivacyZones: excludesPrivacyZones)
        viewports.add(viewport)
        return viewport
    }

    func makeController(excludesPrivacyZones: Bool = false) throws -> MapFogEngineController {
        let controller = try MapFogEngineController()
        let initialCells = excludesPrivacyZones ? Self.filterCells(cells, excluding: maskedPrivacyZones) : cells
        try controller.setExploredCells(initialCells)
        return controller
    }

    #if canImport(MapLibre) && canImport(UIKit)
    fileprivate func registerMapView(_ mapView: MLNMapView, style: TraVerseMapBackdropStyle) {
        if style == .sharePostcard {
            latestPostcardMapView = mapView
        }
    }

    public func capturePostcardSnapshotImage() -> UIImage? {
        guard let mapView = latestPostcardMapView,
              mapView.bounds.width > 1,
              mapView.bounds.height > 1 else {
            return nil
        }
        let renderer = UIGraphicsImageRenderer(bounds: mapView.bounds)
        return renderer.image { _ in
            mapView.drawHierarchy(in: mapView.bounds, afterScreenUpdates: false)
        }
    }
    #endif
}

@MainActor
final class AtlasFogViewport {
    let controller: MapFogEngineController
    let excludesPrivacyZones: Bool
    var redraw: (() -> Void)?
    private var camera: (bounds: GeoBoundingBox, zoom: Double, pitch: Double)?
    private var pendingGeneration: UInt64?

    init(controller: MapFogEngineController, excludesPrivacyZones: Bool = false) {
        self.controller = controller
        self.excludesPrivacyZones = excludesPrivacyZones
    }

    @discardableResult
    func submit(bounds: GeoBoundingBox, zoom: Double, pitch: Double) throws -> UInt64 {
        camera = (bounds, zoom, pitch)
        let generation = try controller.submitViewport(bbox: bounds, zoom: zoom, pitchDeg: pitch)
        pendingGeneration = generation
        if redraw != nil {
            Task { [weak self, controller] in
                let ready = await Task.detached {
                    controller.waitLatestGeometry(minGenerationId: generation) != nil
                }.value
                if ready, let self, self.pendingGeneration == generation { self.redraw?() }
            }
        }
        return generation
    }

    func replaceCells(_ cells: [FogCellInput]) throws {
        try controller.setExploredCells(cells)
        controller.invalidateVisibilityMask()
        if let camera { try submit(bounds: camera.bounds, zoom: camera.zoom, pitch: camera.pitch) }
    }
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
                    let shouldMaskPrivacy = settings.style == .sharePostcard && settings.privacyZoneMasked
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

#if canImport(MapLibre) && canImport(UIKit)
import MapLibre
import UIKit

private struct LiveAtlasMapHost: View {
    @ObservedObject var provider: LiveMapLibreViewportProvider
    let settings: TraVerseMapViewportContext
    let select: ((RedactedGeoPoint) -> Void)?

    var body: some View {
        AtlasMapView(
            provider: provider,
            basemap: provider.basemap,
            center: provider.center,
            revision: provider.revision,
            recenterRevision: provider.recenterRevision,
            privacyPreviewCenter: provider.privacyZonePreviewCenter,
            settings: settings,
            select: select
        )
        .id(ObjectIdentifier(provider))
    }
}

private struct AtlasMapView: UIViewRepresentable {
    @Environment(\.tvTheme) var theme
    let provider: LiveMapLibreViewportProvider
    let basemap: URL?
    let center: RedactedGeoPoint
    let revision: UInt64
    let recenterRevision: UInt64
    let privacyPreviewCenter: RedactedGeoPoint?
    let settings: TraVerseMapViewportContext
    let select: ((RedactedGeoPoint) -> Void)?

    private var viewDockInset: CGFloat {
        switch settings.style {
        case .atlasCorridor, .sunlightActiveRide, .reliefHillshade: return theme.metrics.touchHudPrimary * 3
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
        map.delegate = context.coordinator
        context.coordinator.viewport?.redraw = { [weak map] in
            (map?.style?.layer(withIdentifier: "fog") as? MLNCustomStyleLayer)?.setNeedsDisplay()
        }
        map.automaticallyAdjustsContentInset = false
        map.contentInset.bottom = viewDockInset
        let isPostcard = settings.style == .sharePostcard
        // INVARIANT: Never enable showsUserLocation while .notDetermined — MapLibre's MLNLocationManager would prematurely trigger the iOS GPS prompt on Welcome and bypass #166 delayed start.
        map.showsUserLocation = LiveMapLibreViewportProvider.shouldShowUserLocation(
            style: settings.style,
            isLocationAuthorized: settings.isLocationAuthorized
        )
        map.logoView.isHidden = isPostcard
        map.attributionButton.isHidden = isPostcard
        map.isScrollEnabled = !isPostcard
        map.isZoomEnabled = !isPostcard
        map.isRotateEnabled = !isPostcard
        map.isPitchEnabled = !isPostcard
        map.setCenter(
            CLLocationCoordinate2D(latitude: center.latDeg, longitude: center.lonDeg),
            zoomLevel: basemap == nil ? 10 : (isPostcard ? 13 : 15),
            animated: false
        )
        provider.registerMapView(map, style: settings.style)
        if let style = map.style { context.coordinator.mapView(map, didFinishLoading: style) }
        map.addGestureRecognizer(UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.tapped(_:))))
        return map
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        let delegate = context.coordinator
        let previous = delegate.view
        let basemapChanged = previous.basemap != basemap
        let styleModeChanged = (previous.settings.style == .sharePostcard) != (settings.style == .sharePostcard) ||
            (previous.settings.style == .sunlightActiveRide) != (settings.style == .sunlightActiveRide) ||
            previous.settings.privacyZoneMasked != settings.privacyZoneMasked
        let changed = previous.theme.mode != theme.mode || previous.settings.isReliefMode != settings.isReliefMode ||
            previous.settings.isFogOverlayVisible != settings.isFogOverlayVisible || previous.provider !== provider ||
            basemapChanged || previous.revision != revision || styleModeChanged
        let recenterRequested = previous.recenterRevision != recenterRevision
        let privacyOverlayChanged = previous.settings.style != settings.style ||
            previous.privacyPreviewCenter != privacyPreviewCenter ||
            previous.settings.privacyRadiusMeters != settings.privacyRadiusMeters

        delegate.view = self
        provider.registerMapView(map, style: settings.style)

        let isPostcard = settings.style == .sharePostcard
        // INVARIANT: Never enable showsUserLocation while .notDetermined — MapLibre's MLNLocationManager would prematurely trigger the iOS GPS prompt on Welcome and bypass #166 delayed start.
        map.showsUserLocation = LiveMapLibreViewportProvider.shouldShowUserLocation(
            style: settings.style,
            isLocationAuthorized: settings.isLocationAuthorized
        )
        map.logoView.isHidden = isPostcard
        map.attributionButton.isHidden = isPostcard
        map.isScrollEnabled = !isPostcard
        map.isZoomEnabled = !isPostcard
        map.isRotateEnabled = !isPostcard
        map.isPitchEnabled = !isPostcard
        if previous.settings.style != settings.style {
            map.contentInset.bottom = viewDockInset
        }

        if changed {
            map.styleJSON = delegate.style(self)
            if basemapChanged, basemap != nil {
                map.setCenter(
                    CLLocationCoordinate2D(latitude: center.latDeg, longitude: center.lonDeg),
                    zoomLevel: 14,
                    animated: false
                )
            }
        } else if privacyOverlayChanged {
            delegate.syncPrivacyZoneOverlay(on: map)
        }

        if recenterRequested {
            let targetCoordinate: CLLocationCoordinate2D
            if let userLocation = map.userLocation?.location,
               userLocation.horizontalAccuracy > 0,
               CLLocationCoordinate2DIsValid(userLocation.coordinate),
               !(userLocation.coordinate.latitude == 0 && userLocation.coordinate.longitude == 0) {
                targetCoordinate = userLocation.coordinate
            } else {
                targetCoordinate = CLLocationCoordinate2D(latitude: center.latDeg, longitude: center.lonDeg)
            }
            map.setCenter(targetCoordinate, zoomLevel: 14, animated: true)
        }
    }

    @MainActor final class Coordinator: NSObject, @preconcurrency MLNMapViewDelegate {
        private static let privacyCircleSourceId = "privacy-zone-circle-source"
        private static let privacyFillLayerId = "privacy-zone-fill"
        private static let privacyStrokeLayerId = "privacy-zone-stroke"
        private static let privacyCenterSourceId = "privacy-zone-center-source"
        private static let privacyCenterLayerId = "privacy-zone-center"

        var view: AtlasMapView
        let viewport: AtlasFogViewport?
        init(_ view: AtlasMapView) {
            self.view = view
            let shouldMaskPrivacy = view.settings.style == .sharePostcard && view.settings.privacyZoneMasked
            viewport = try? view.provider.openViewport(excludesPrivacyZones: shouldMaskPrivacy)
        }

        func style(_ view: AtlasMapView) -> String {
            (try? OfflineAtlasStyle.json(basemap: view.basemap, theme: view.theme, relief: view.settings.isReliefMode)) ?? "{}"
        }

        @objc func tapped(_ gesture: UITapGestureRecognizer) {
            guard let map = gesture.view as? MLNMapView else { return }
            let point = map.convert(gesture.location(in: map), toCoordinateFrom: map)
            let geoPoint = RedactedGeoPoint(latDeg: point.latitude, lonDeg: point.longitude)
            if view.settings.style == .privacyZoneEditor, view.select != nil {
                view.provider.setPrivacyZonePreviewCenter(geoPoint)
            }
            view.select?(geoPoint)
        }

        func mapView(_ map: MLNMapView, regionDidChangeAnimated animated: Bool) {
            let bounds = map.visibleCoordinateBounds
            _ = try? viewport?.submit(bounds: .init(minLat: bounds.sw.latitude, maxLat: bounds.ne.latitude,
                minLon: bounds.sw.longitude, maxLon: bounds.ne.longitude), zoom: map.zoomLevel, pitch: map.camera.pitch)
        }

        func mapView(_ map: MLNMapView, didFinishLoading style: MLNStyle) {
            if style.layer(withIdentifier: "route") == nil && style.layer(withIdentifier: "fog") == nil {
                let camera = map.camera
                camera.pitch = view.settings.isReliefMode ? 42 : 0
                map.camera = camera
                if view.settings.isFogOverlayVisible, let controller = viewport?.controller {
                    let tint = view.theme.mapFog.fog
                    controller.setRenderBudget(view.settings.style == .sunlightActiveRide ? .hudCruise20Fps : .interactive60Fps)
                    controller.setFogStyle(.init(opacity: tint.alpha, fogTintRgba: .init(r: Float(tint.red), g: Float(tint.green), b: Float(tint.blue)),
                        isRecordingActive: view.settings.style == .sunlightActiveRide))
                    let layer = AtlasFogLayer(controller)
                    style.addLayer(layer)
                    mapView(map, regionDidChangeAnimated: false)
                }
                let shouldMaskPrivacy = view.settings.style == .sharePostcard && view.settings.privacyZoneMasked
                let routeSegments: [[RedactedGeoPoint]] = shouldMaskPrivacy
                    ? LiveMapLibreViewportProvider.filterRouteSegments(view.provider.route, excluding: view.provider.maskedPrivacyZones)
                    : (view.provider.route.count >= 2 ? [view.provider.route] : [])
                if !routeSegments.isEmpty {
                    let polylines = routeSegments.map { segment -> MLNPolyline in
                        let coords = segment.map { CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg) }
                        return MLNPolyline(coordinates: coords, count: UInt(coords.count))
                    }
                    let shape: MLNShape = polylines.count == 1 ? polylines[0] : MLNMultiPolyline(polylines: polylines)
                    let source = MLNShapeSource(identifier: "planned-route", shape: shape, options: nil)
                    style.addSource(source)
                    let layer = MLNLineStyleLayer(identifier: "route", source: source)
                    let stroke: UIColor = .init(view.theme.colors.mapCorridorStroke)
                    layer.lineColor = NSExpression(forConstantValue: stroke)
                    layer.lineWidth = NSExpression(forConstantValue: view.theme.metrics.spacingXs)
                    style.addLayer(layer)
                }
            }
            syncPrivacyZoneOverlay(on: map, style: style)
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
            style.addLayer(fillLayer)

            let strokeLayer = MLNLineStyleLayer(identifier: Self.privacyStrokeLayerId, source: circleSource)
            let strokeColor: UIColor = .init(view.theme.colors.accentCorridor)
            strokeLayer.lineColor = NSExpression(forConstantValue: strokeColor)
            strokeLayer.lineWidth = NSExpression(forConstantValue: 2.5)
            strokeLayer.lineDashPattern = NSExpression(forConstantValue: [6, 4])
            style.addLayer(strokeLayer)

            let centerSource = MLNShapeSource(identifier: Self.privacyCenterSourceId, shape: centerPoint, options: nil)
            style.addSource(centerSource)

            let centerLayer = MLNCircleStyleLayer(identifier: Self.privacyCenterLayerId, source: centerSource)
            let centerFillColor: UIColor = .init(view.theme.colors.surfaceInversePill)
            let centerStrokeColor: UIColor = .init(view.theme.colors.surfaceDock)
            centerLayer.circleRadius = NSExpression(forConstantValue: 7.0)
            centerLayer.circleColor = NSExpression(forConstantValue: centerFillColor)
            centerLayer.circleStrokeColor = NSExpression(forConstantValue: centerStrokeColor)
            centerLayer.circleStrokeWidth = NSExpression(forConstantValue: 2.5)
            style.addLayer(centerLayer)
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

private final class AtlasFogLayer: MLNCustomStyleLayer {
    let driver: FogStyleLayerDriver
    init(_ controller: MapFogEngineController) {
        driver = FogStyleLayerDriver(controller: controller)
        super.init(identifier: "fog")
    }
    override func didMove(to mapView: MLNMapView) { driver.didAttachToMap() }
    override func willMove(from mapView: MLNMapView) { driver.willDetachFromMap() }
    override func draw(in mapView: MLNMapView, with context: MLNStyleLayerDrawingContext) {
        let m = context.projectionMatrix
        let matrix = simd_double4x4(.init(m.m00, m.m01, m.m02, m.m03), .init(m.m10, m.m11, m.m12, m.m13),
            .init(m.m20, m.m21, m.m22, m.m23), .init(m.m30, m.m31, m.m32, m.m33))
        driver.drawMetalFrame(projectionMatrix: matrix, zoomLevel: context.zoomLevel,
            viewportPixels: (Int(context.size.width * mapView.contentScaleFactor), Int(context.size.height * mapView.contentScaleFactor)),
            renderEncoder: renderEncoder)
    }
}
#endif
