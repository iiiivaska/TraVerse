import CoreImage
import MapFogEngine
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem

@MainActor
public final class LiveMapLibreViewportProvider: TraVerseMapViewportProviding {
    let basemap: URL
    let route: [RedactedGeoPoint]
    let cells: [FogCellInput]
    let center: RedactedGeoPoint

    public init(installedPack: URL, regionPacksRoot: URL, route: [RedactedGeoPoint], cells: [FogCellInput], center: RedactedGeoPoint) throws {
        let root = regionPacksRoot.resolvingSymlinksInPath().standardizedFileURL
        let basemap = installedPack.appendingPathComponent("basemap.pmtiles").resolvingSymlinksInPath().standardizedFileURL
        guard basemap.isFileURL, basemap.deletingLastPathComponent().deletingLastPathComponent().path == root.path,
              try basemap.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile == true else { throw CocoaError(.fileReadNoPermission) }
        self.basemap = basemap
        self.route = route
        self.cells = cells
        self.center = center
    }

    public func makeMapViewport(context: TraVerseMapViewportContext, onSelectCoordinate: ((RedactedGeoPoint) -> Void)?) -> AnyView {
        guard context.style != .sharePostcard else { return AnyView(context.mapFogTokens.fog.color) }
        #if canImport(MapLibre) && canImport(UIKit)
        return AnyView(AtlasMapView(provider: self, settings: context, select: onSelectCoordinate))
        #else
        return AnyView(OffscreenAtlasMask(provider: self, settings: context))
        #endif
    }

    func makeController() throws -> MapFogEngineController {
        let controller = try MapFogEngineController()
        try controller.setExploredCells(cells)
        return controller
    }
}

private struct OffscreenAtlasMask: View {
    let provider: LiveMapLibreViewportProvider
    let settings: TraVerseMapViewportContext
    @State private var mask: CGImage?

    var body: some View {
        GeometryReader { proxy in
            settings.mapFogTokens.fog.color
                .mask {
                    if let mask { Image(decorative: mask, scale: 1).resizable().luminanceToAlpha() }
                    else { Rectangle() }
                }
                .task(id: proxy.size) {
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

private struct AtlasMapView: UIViewRepresentable {
    @Environment(\.tvTheme) var theme
    let provider: LiveMapLibreViewportProvider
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
        MapLibreLogClamp.configure(profile: .release)
        MLNLoggingConfiguration.shared.loggingLevel = .error
        MLNLoggingConfiguration.shared.handler = { _, _, _, message in
            MapLibreLogClamp.ingestMapLibreLog(severity: .error, rawMessage: message)
        }
        let map = MLNMapView(frame: .zero, styleJSON: context.coordinator.style(self))
        map.delegate = context.coordinator
        map.automaticallyAdjustsContentInset = false
        map.contentInset.bottom = viewDockInset
        map.setCenter(CLLocationCoordinate2D(latitude: provider.center.latDeg, longitude: provider.center.lonDeg),
            zoomLevel: 15, animated: false)
        if let style = map.style { context.coordinator.mapView(map, didFinishLoading: style) }
        map.addGestureRecognizer(UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.tapped(_:))))
        return map
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        let delegate = context.coordinator
        let previous = delegate.view
        let changed = previous.theme.mode != theme.mode || previous.settings.isReliefMode != settings.isReliefMode ||
            previous.settings.isFogOverlayVisible != settings.isFogOverlayVisible || previous.provider !== provider
        delegate.view = self
        if changed { map.styleJSON = delegate.style(self) }
    }

    final class Coordinator: NSObject, MLNMapViewDelegate {
        var view: AtlasMapView
        let controller: MapFogEngineController?
        @MainActor init(_ view: AtlasMapView) {
            self.view = view
            controller = try? view.provider.makeController()
        }

        func style(_ view: AtlasMapView) -> String {
            (try? OfflineAtlasStyle.json(basemap: view.provider.basemap, theme: view.theme, relief: view.settings.isReliefMode)) ?? "{}"
        }

        @objc func tapped(_ gesture: UITapGestureRecognizer) {
            guard let map = gesture.view as? MLNMapView else { return }
            let point = map.convert(gesture.location(in: map), toCoordinateFrom: map)
            view.select?(RedactedGeoPoint(latDeg: point.latitude, lonDeg: point.longitude))
        }

        func mapView(_ map: MLNMapView, regionDidChangeAnimated animated: Bool) {
            let bounds = map.visibleCoordinateBounds
            _ = try? controller?.submitViewport(bbox: .init(minLat: bounds.sw.latitude, maxLat: bounds.ne.latitude,
                minLon: bounds.sw.longitude, maxLon: bounds.ne.longitude), zoom: map.zoomLevel, pitchDeg: map.camera.pitch)
            (map.style?.layer(withIdentifier: "fog") as? MLNCustomStyleLayer)?.setNeedsDisplay()
        }

        func mapView(_ map: MLNMapView, didFinishLoading style: MLNStyle) {
            guard style.layer(withIdentifier: "route") == nil, style.layer(withIdentifier: "fog") == nil else { return }
            let camera = map.camera
            camera.pitch = view.settings.isReliefMode ? 42 : 0
            map.camera = camera
            if view.settings.isFogOverlayVisible, let controller {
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
