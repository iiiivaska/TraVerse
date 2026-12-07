import Foundation
import simd

#if canImport(MapLibre) && canImport(Metal)
import MapLibre
import Metal

/// MapLibre Native iOS Metal `MLNCustomStyleLayer` host (ADR-002 §2.1–2.2).
/// Inserted above roads and 3D `fill-extrusion` buildings to composite atmospheric Fog of War
/// modulated by the half-resolution R8 visibility texture without depth-clipping artifacts.
public final class FogOfWarStyleLayer: MLNCustomStyleLayer {
    private weak var controller: MapFogEngineController?
    private var shimmerStartTimestamp: CFAbsoluteTime = CFAbsoluteTimeGetCurrent()

    public init(identifier: String, controller: MapFogEngineController) {
        self.controller = controller
        super.init(identifier: identifier)
    }

    public override func didMove(to mapView: MLNMapView) {
        super.didMove(to: mapView)
        shimmerStartTimestamp = CFAbsoluteTimeGetCurrent()
        controller?.invalidateVisibilityMask()
    }

    public override func willMove(from mapView: MLNMapView) {
        controller?.invalidateVisibilityMask()
        super.willMove(from: mapView)
    }

    public override func draw(in mapView: MLNMapView, with context: MLNStyleLayerDrawingContext) {
        guard let controller else { return }
        if controller.renderBudget == .background0Fps {
            return
        }

        if let latest = controller.acquireLatestGeometry() {
            let vpWidth = max(1, Int(context.size.width * context.scale))
            let vpHeight = max(1, Int(context.size.height * context.scale))
            let proj = convertProjectionMatrix(context.projectionMatrix)
            _ = controller.updateFogGeometry(
                buffer: latest,
                viewportPixels: (vpWidth, vpHeight),
                projectionMatrix: proj,
                projectionZoom: context.zoomLevel
            )
        }

        #if MLN_RENDER_BACKEND_METAL
        if let encoder = self.renderEncoder {
            let elapsed = Float(CFAbsoluteTimeGetCurrent() - shimmerStartTimestamp)
            controller.metalPipeline.encodePass2(
                encoder: encoder,
                visualConfig: controller.fogStyle,
                renderBudget: controller.renderBudget,
                shimmerTimeSeconds: elapsed
            )
        }
        #endif
    }

    private func convertProjectionMatrix(_ m: MLNMatrix4) -> simd_double4x4 {
        simd_double4x4(
            SIMD4<Double>(m.m00, m.m01, m.m02, m.m03),
            SIMD4<Double>(m.m10, m.m11, m.m12, m.m13),
            SIMD4<Double>(m.m20, m.m21, m.m22, m.m23),
            SIMD4<Double>(m.m30, m.m31, m.m32, m.m33)
        )
    }
}
#endif
