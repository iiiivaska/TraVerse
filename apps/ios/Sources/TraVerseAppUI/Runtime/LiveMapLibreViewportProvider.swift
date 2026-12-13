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
    private var reloadID: UInt64 = 0
    private let viewports = NSHashTable<AtlasFogViewport>.weakObjects()
    public private(set) var center: RedactedGeoPoint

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

    public func makeMapViewport(context: TraVerseMapViewportContext, onSelectCoordinate: ((RedactedGeoPoint) -> Void)?) -> AnyView {
        guard context.style != .sharePostcard else { return AnyView(context.mapFogTokens.fog.color) }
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
        for viewport in viewports.allObjects {
            try viewport.replaceCells(updated)
        }
        cells = updated
        revision &+= 1
    }

    func openViewport() throws -> AtlasFogViewport {
        let viewport = AtlasFogViewport(controller: try makeController())
        viewports.add(viewport)
        return viewport
    }

    func makeController() throws -> MapFogEngineController {
        let controller = try MapFogEngineController()
        try controller.setExploredCells(cells)
        return controller
    }
}

@MainActor
final class AtlasFogViewport {
    let controller: MapFogEngineController
    var redraw: (() -> Void)?
    private var camera: (bounds: GeoBoundingBox, zoom: Double, pitch: Double)?
    private var pendingGeneration: UInt64?

    init(controller: MapFogEngineController) { self.controller = controller }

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
                    guard let geometry = try? renderer?.renderSnapshot(maskedCells: provider.cells, maskedCorridors: [],
                        viewport: bounds, zoom: 14, pixelSize: pixels).geometry, let controller = try? provider.makeController() else { return }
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
        map.setCenter(
            CLLocationCoordinate2D(latitude: center.latDeg, longitude: center.lonDeg),
            zoomLevel: basemap == nil ? 10 : 15,
            animated: false
        )
        if let style = map.style { context.coordinator.mapView(map, didFinishLoading: style) }
        map.addGestureRecognizer(UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.tapped(_:))))
        return map
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        let delegate = context.coordinator
        let previous = delegate.view
        let basemapChanged = previous.basemap != basemap
        let changed = previous.theme.mode != theme.mode || previous.settings.isReliefMode != settings.isReliefMode ||
            previous.settings.isFogOverlayVisible != settings.isFogOverlayVisible || previous.provider !== provider ||
            basemapChanged || previous.revision != revision
        delegate.view = self
        if changed {
            map.styleJSON = delegate.style(self)
            if basemapChanged, basemap != nil {
                map.setCenter(
                    CLLocationCoordinate2D(latitude: center.latDeg, longitude: center.lonDeg),
                    zoomLevel: 14,
                    animated: false
                )
            }
        }
    }

    @MainActor final class Coordinator: NSObject, @preconcurrency MLNMapViewDelegate {
        var view: AtlasMapView
        let viewport: AtlasFogViewport?
        init(_ view: AtlasMapView) {
            self.view = view
            viewport = try? view.provider.openViewport()
        }

        func style(_ view: AtlasMapView) -> String {
            (try? OfflineAtlasStyle.json(basemap: view.basemap, theme: view.theme, relief: view.settings.isReliefMode)) ?? "{}"
        }

        @objc func tapped(_ gesture: UITapGestureRecognizer) {
            guard let map = gesture.view as? MLNMapView else { return }
            let point = map.convert(gesture.location(in: map), toCoordinateFrom: map)
            view.select?(RedactedGeoPoint(latDeg: point.latitude, lonDeg: point.longitude))
        }

        func mapView(_ map: MLNMapView, regionDidChangeAnimated animated: Bool) {
            let bounds = map.visibleCoordinateBounds
            _ = try? viewport?.submit(bounds: .init(minLat: bounds.sw.latitude, maxLat: bounds.ne.latitude,
                minLon: bounds.sw.longitude, maxLon: bounds.ne.longitude), zoom: map.zoomLevel, pitch: map.camera.pitch)
        }

        func mapView(_ map: MLNMapView, didFinishLoading style: MLNStyle) {
            guard style.layer(withIdentifier: "route") == nil, style.layer(withIdentifier: "fog") == nil else { return }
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
            let coordinates = view.provider.route.map { CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg) }
            guard coordinates.count >= 2 else { return }
            let line = MLNPolyline(coordinates: coordinates, count: UInt(coordinates.count))
            let source = MLNShapeSource(identifier: "planned-route", shape: line, options: nil)
            style.addSource(source)
            let layer = MLNLineStyleLayer(identifier: "route", source: source)
            let stroke: UIColor = .init(view.theme.colors.mapCorridorStroke)
            layer.lineColor = NSExpression(forConstantValue: stroke)
            layer.lineWidth = NSExpression(forConstantValue: view.theme.metrics.spacingXs)
            style.addLayer(layer)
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
