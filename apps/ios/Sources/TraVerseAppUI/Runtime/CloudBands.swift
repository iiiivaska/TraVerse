#if canImport(MapLibre) && canImport(UIKit)
import CoreGraphics
import Foundation
import MapLibre

enum CloudBands {
    // Lower bounds on distance from M0; dense 32..336 m spacing keeps 4 flat plateau rings (Δz = 0) across pitches.
    static let clearances: [Double] = [0, 32, 64, 96, 128, 160, 192, 216, 240, 268, 300, 336, 486, 729]

    static func shape(_ geometry: FogUnionGeometry) -> MLNShape? {
        typealias Ring = [[Double]]
        var features: [[String: Any]] = []
        let world: Ring = [[-180, -85], [180, -85], [180, 85], [-180, 85], [-180, -85]]
        func add(_ loops: [Ring], _ band: String) {
            features.append(["type": "Feature", "properties": ["band": band],
                             "geometry": ["type": "Polygon", "coordinates": loops]])
        }
        func collection() -> MLNShape? {
            guard let data = try? JSONSerialization.data(withJSONObject: [
                "type": "FeatureCollection", "features": features
            ] as [String: Any]) else { return nil }
            return try? MLNShape(data: data, encoding: String.Encoding.utf8.rawValue)
        }
        let rings = geometry.revealedHoles + geometry.enclosedFogIslands
        if rings.isEmpty {
            add([world], "world")
            return collection()
        }
        guard let origin = rings.first?.first, rings.count <= 256,
              rings.reduce(0, { $0 + $1.count }) <= 15_000 else { return nil }
        let latitude = rings.flatMap { $0 }.map { abs($0.latDeg) }.max() ?? 90
        guard latitude < 84 else { return nil }
        let radius = 6_378_137.0 * cos((latitude + 0.1) * .pi / 180)
        let north = asinh(tan(origin.latDeg * .pi / 180))
        let opening = CGMutablePath()
        for ring in rings {
            guard ring.count >= 4, ring.allSatisfy({
                abs($0.lonDeg - origin.lonDeg) < 10 && abs($0.lonDeg) < 179 && abs($0.latDeg) <= latitude
            }) else { return nil }
            opening.addLines(between: ring.map {
                CGPoint(x: radius * ($0.lonDeg - origin.lonDeg) * .pi / 180,
                        y: radius * (asinh(tan($0.latDeg * .pi / 180)) - north))
            })
            opening.closeSubpath()
        }
        let holes = opening.normalized(using: .evenOdd)
        guard !holes.isEmpty else { return nil }
        func loops(_ component: CGPath) -> [Ring] {
            var result: [Ring] = []
            var ring: Ring = []
            component.applyWithBlock { pointer in
                let element = pointer.pointee
                switch element.type {
                case .moveToPoint, .addLineToPoint:
                    let point = element.points[0]
                    ring.append([origin.lonDeg + point.x / radius * 180 / .pi,
                                 atan(sinh(north + point.y / radius)) * 180 / .pi])
                case .closeSubpath:
                    if ring.count >= 3, let first = ring.first {
                        if ring.last != first { ring.append(first) }
                        result.append(ring)
                    }
                    ring = []
                default: break
                }
            }
            return result
        }
        var inner = holes
        for index in clearances.indices.dropFirst() {
            let stroke = holes.copy(strokingWithWidth: 2 * (clearances[index] + 4),
                                    lineCap: .round, lineJoin: .round, miterLimit: 2)
            let outer = holes.union(stroke).flattened(threshold: 0.25)
            guard !outer.isEmpty, inner.subtracting(outer).isEmpty else { return nil }
            for part in outer.subtracting(inner).componentsSeparated() {
                let paths = loops(part)
                guard !paths.isEmpty else { return nil }
                add(paths, String(index - 1))
            }
            inner = outer
        }
        var exterior = [world]
        let last = String(clearances.count - 1)
        for part in inner.componentsSeparated() {
            let paths = loops(part)
            guard let outer = paths.first else { return nil }
            exterior.append(outer)
            for island in paths.dropFirst() { add([island], last) }
        }
        guard exterior.count > 1 else { return nil }
        add(exterior, last)
        return collection()
    }
}
#endif
