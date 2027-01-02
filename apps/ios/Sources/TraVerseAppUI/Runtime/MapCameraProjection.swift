import Foundation
import simd

struct MapCameraProjection: Equatable, Sendable {
    let eyeZM: Double
    let maxSlope: Double

    static let grounded = Self(eyeZM: 0, maxSlope: .infinity)

    static func resolve(_ projection: simd_double4x4, zoom: Double, pitch: Double,
                        latitude: Double, longitude: Double) -> Self {
        guard zoom.isFinite, latitude.isFinite, longitude.isFinite, pitch.isFinite,
              abs(latitude) < 86, abs(pitch) < 90 else { return .grounded }
        let world = 512 * exp2(zoom)
        let lat = latitude * .pi / 180
        let pixelsPerMeter = world / (40_075_016.68557849 * cos(lat))
        let x = world * (longitude + 180) / 360
        let y = world * (1 - asinh(tan(lat)) / .pi) / 2
        let zCoefficient = abs(projection.columns.2.w)
        guard zCoefficient.isFinite, zCoefficient > 1e-12 else { return .grounded }
        let zUnitsPerMeter = pixelsPerMeter * cos(pitch * .pi / 180) / zCoefficient
        let local = simd_double4x4(
            SIMD4(pixelsPerMeter, 0, 0, 0), SIMD4(0, pixelsPerMeter, 0, 0),
            SIMD4(0, 0, zUnitsPerMeter, 0), SIMD4(x, y, 0, 1)
        )
        return resolveLocal(projection * local)
    }

    static func resolveLocal(_ matrix: simd_double4x4) -> Self {
        let inverse = matrix.inverse
        let origin = inverse.columns.2
        guard abs(origin.w) > 1e-14 else { return .grounded }
        let eye = origin / origin.w
        guard eye.z.isFinite, eye.z > 0 else { return .grounded }
        var slope = 0.0
        for x in [-1.0, 1.0] {
            for y in [-1.0, 1.0] {
                let point = inverse * SIMD4(x, y, 0, 1)
                let direction = point - eye * point.w
                let horizontal = hypot(direction.x, direction.y)
                guard horizontal.isFinite, direction.z.isFinite, direction.z < -1e-4 else {
                    return Self(eyeZM: eye.z, maxSlope: .infinity)
                }
                slope = max(slope, horizontal / -direction.z)
            }
        }
        return Self(eyeZM: eye.z, maxSlope: slope)
    }
}

#if canImport(MapLibre) && canImport(UIKit)
import MapLibre

final class MapCameraProjectionLayer: MLNCustomStyleLayer {
    struct Frame: Equatable, Sendable {
        let projection: MapCameraProjection
        let zoom: Double
        let pitch: Double
        let bearing: Double
        let centerLatDeg: Double
        let centerLonDeg: Double
        let viewportWidthPt: Double
        let viewportHeightPt: Double
        let nearClippedProjColMajor: [Double]
    }

    static let layerID = "map-camera-projection"
    var didProject: (@MainActor (Frame) -> Void)?
    private var last: Frame?

    @MainActor func resetLastFrame() {
        last = nil
    }

    override func draw(in mapView: MLNMapView, with context: MLNStyleLayerDrawingContext) {
        let m = context.nearClippedProjectionMatrix
        let matrix = simd_double4x4(
            SIMD4(m.m00, m.m01, m.m02, m.m03), SIMD4(m.m10, m.m11, m.m12, m.m13),
            SIMD4(m.m20, m.m21, m.m22, m.m23), SIMD4(m.m30, m.m31, m.m32, m.m33)
        )
        let pitch = asin(min(1, hypot(m.m03, m.m13))) * 180 / .pi
        let projection = MapCameraProjection.resolve(matrix, zoom: context.zoomLevel, pitch: pitch,
            latitude: context.centerCoordinate.latitude, longitude: context.centerCoordinate.longitude)
        let colMajor = [
            m.m00, m.m01, m.m02, m.m03,
            m.m10, m.m11, m.m12, m.m13,
            m.m20, m.m21, m.m22, m.m23,
            m.m30, m.m31, m.m32, m.m33,
        ]
        let frame = Frame(
            projection: projection,
            zoom: context.zoomLevel,
            pitch: pitch,
            bearing: context.direction,
            centerLatDeg: context.centerCoordinate.latitude,
            centerLonDeg: context.centerCoordinate.longitude,
            viewportWidthPt: Double(context.size.width),
            viewportHeightPt: Double(context.size.height),
            nearClippedProjColMajor: colMajor
        )
        #if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
        if Thread.isMainThread {
            MainActor.assumeIsolated {
                let id = VectorFogLayerPolicy.fogCloudMacroLayerId
                (mapView.style?.layer(withIdentifier: id) as? Macro58Layer)?.observe58(self, mapView, context)
            }
        }
        #endif
        guard frame != last else { return }
        last = frame
        // INVARIANT: Never mutate MLNStyle while MapLibre is traversing layers inside draw(in:with:).
        Task { @MainActor [weak self] in
            guard let self, self.last == frame else { return }
            self.didProject?(frame)
        }
    }
}
#endif
