import CoreGraphics
import Foundation
import TraVerseAppCore
#if canImport(MapLibre) && canImport(UIKit)
import CoreLocation
import MapLibre
#endif

struct CloudBandsRevisionGate: Sendable {
    private(set) var generation: UInt64 = 0
    private(set) var lastAppliedDigest: UInt64?
    private(set) var lastAppliedStyleToken: UInt?
    private(set) var cachedBands: (digest: UInt64, bands: [CloudBands.BandPolygon])?

    /// Records that `deckSource.shape` was overwritten by non-banded geometry (empty `"world"`,
    /// `!live` / `sunlightHud` `fogFillShape`, or style reload). Invalidates in-flight async work
    /// and clears applied state while retaining `cachedBands` for fast reuse.
    mutating func markNonBandedFallbackApplied() {
        generation &+= 1
        lastAppliedDigest = nil
        lastAppliedStyleToken = nil
    }

    mutating func resetForStyleChange() {
        markNonBandedFallbackApplied()
    }

    mutating func invalidate() {
        generation &+= 1
        lastAppliedDigest = nil
        lastAppliedStyleToken = nil
        cachedBands = nil
    }

    func cachedBands(forDigest digest: UInt64) -> [CloudBands.BandPolygon]? {
        guard let cached = cachedBands, cached.digest == digest else { return nil }
        return cached.bands
    }

    func isAlreadyApplied(digest: UInt64, styleToken: UInt) -> Bool {
        lastAppliedDigest == digest && lastAppliedStyleToken == styleToken
    }

    mutating func markApplied(digest: UInt64, styleToken: UInt, bands: [CloudBands.BandPolygon]) {
        generation &+= 1
        lastAppliedDigest = digest
        lastAppliedStyleToken = styleToken
        cachedBands = (digest, bands)
    }

    mutating func beginAsyncBuild() -> UInt64 {
        generation &+= 1
        lastAppliedDigest = nil
        lastAppliedStyleToken = nil
        return generation
    }

    mutating func commitAsyncResult(
        generation: UInt64,
        digest: UInt64,
        styleToken: UInt,
        currentStyleToken: UInt?,
        bands: [CloudBands.BandPolygon]
    ) -> Bool {
        guard self.generation == generation,
              let currentStyleToken,
              currentStyleToken == styleToken else {
            return false
        }
        lastAppliedDigest = digest
        lastAppliedStyleToken = styleToken
        cachedBands = (digest, bands)
        return true
    }
}

enum CloudBands {
    // Lower bounds on distance from M0; dense 32..336 m spacing keeps 4 flat plateau rings (Δz = 0) across pitches.
    static let clearances: [Double] = [0, 32, 64, 96, 128, 160, 192, 216, 240, 268, 300, 336, 486, 729]
    // INVARIANT: Threshold <= 1.5 m stays strictly inside the +4 m outward stroke margin (distance >= clearance + 2.5 m, M0 == 0).
    static let flatteningThresholdMeters: CGFloat = 1.5

    struct BandPolygon: Sendable, Equatable {
        let band: String
        let exterior: [RedactedGeoPoint]
        let holes: [[RedactedGeoPoint]]
    }

    static func digest(of geometry: FogUnionGeometry) -> UInt64 {
        var h: UInt64 = 14_695_981_039_346_656_037
        @inline(__always)
        func mix(_ value: UInt64) {
            h ^= value
            h &*= 1_099_511_628_211
        }
        let groups = [geometry.revealedHoles, geometry.enclosedFogIslands]
        for group in groups {
            mix(UInt64(group.count))
            for ring in group {
                mix(UInt64(ring.count))
                for pt in ring {
                    mix(pt.latDeg.bitPattern)
                    mix(pt.lonDeg.bitPattern)
                }
            }
        }
        return h
    }

    static func buildBands(
        _ geometry: FogUnionGeometry,
        isCancelled: @Sendable () -> Bool = { Task.isCancelled }
    ) -> [BandPolygon]? {
        if isCancelled() || Task.isCancelled { return nil }
        let world: [RedactedGeoPoint] = [
            RedactedGeoPoint(latDeg: -85, lonDeg: -180),
            RedactedGeoPoint(latDeg: -85, lonDeg: 180),
            RedactedGeoPoint(latDeg: 85, lonDeg: 180),
            RedactedGeoPoint(latDeg: 85, lonDeg: -180),
            RedactedGeoPoint(latDeg: -85, lonDeg: -180),
        ]
        let rings = geometry.revealedHoles + geometry.enclosedFogIslands
        if rings.isEmpty {
            return [BandPolygon(band: "world", exterior: world, holes: [])]
        }
        guard let origin = rings.first?.first,
              origin.latDeg.isFinite, origin.lonDeg.isFinite,
              rings.count <= 256,
              rings.reduce(0, { $0 + $1.count }) <= 15_000 else { return nil }
        var maxAbsLat = 0.0
        for ring in rings {
            for pt in ring {
                guard pt.latDeg.isFinite, pt.lonDeg.isFinite else { return nil }
                maxAbsLat = max(maxAbsLat, abs(pt.latDeg))
            }
        }
        let latitude = maxAbsLat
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
        if isCancelled() || Task.isCancelled { return nil }
        let holes = opening.normalized(using: .evenOdd)
        guard !holes.isEmpty else { return nil }

        func loops(_ component: CGPath) -> [[RedactedGeoPoint]] {
            var result: [[RedactedGeoPoint]] = []
            var ring: [RedactedGeoPoint] = []
            component.applyWithBlock { pointer in
                let element = pointer.pointee
                switch element.type {
                case .moveToPoint, .addLineToPoint:
                    let point = element.points[0]
                    ring.append(RedactedGeoPoint(
                        latDeg: atan(sinh(north + point.y / radius)) * 180 / .pi,
                        lonDeg: origin.lonDeg + point.x / radius * 180 / .pi
                    ))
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

        var result: [BandPolygon] = []
        result.reserveCapacity(clearances.count * 2)
        var inner = holes
        for index in clearances.indices.dropFirst() {
            if isCancelled() || Task.isCancelled { return nil }
            let stroke = holes.copy(strokingWithWidth: 2 * (clearances[index] + 4),
                                    lineCap: .round, lineJoin: .round, miterLimit: 2)
            let outer = holes.union(stroke).flattened(threshold: flatteningThresholdMeters)
            if isCancelled() || Task.isCancelled { return nil }
            guard !outer.isEmpty, inner.subtracting(outer).isEmpty else { return nil }
            let bandLabel = String(index - 1)
            for part in outer.subtracting(inner).componentsSeparated() {
                let paths = loops(part)
                guard let ext = paths.first else { return nil }
                result.append(BandPolygon(band: bandLabel, exterior: ext, holes: Array(paths.dropFirst())))
            }
            inner = outer
        }
        if isCancelled() || Task.isCancelled { return nil }
        var worldHoles: [[RedactedGeoPoint]] = []
        let last = String(clearances.count - 1)
        for part in inner.componentsSeparated() {
            let paths = loops(part)
            guard let outer = paths.first else { return nil }
            worldHoles.append(outer)
            for island in paths.dropFirst() {
                result.append(BandPolygon(band: last, exterior: island, holes: []))
            }
        }
        guard !worldHoles.isEmpty else { return nil }
        result.append(BandPolygon(band: last, exterior: world, holes: worldHoles))
        return result
    }

    #if canImport(MapLibre) && canImport(UIKit)
    static func makeShape(from bands: [BandPolygon]) -> MLNShape? {
        guard !bands.isEmpty else { return nil }
        var features: [MLNPolygonFeature] = []
        features.reserveCapacity(bands.count)
        for band in bands where band.exterior.count >= 4 {
            var extCoords = band.exterior.map { CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg) }
            let interiorPolys: [MLNPolygon] = band.holes.compactMap { hole in
                guard hole.count >= 4 else { return nil }
                var coords = hole.map { CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg) }
                return MLNPolygon(coordinates: &coords, count: UInt(coords.count))
            }
            let feature = MLNPolygonFeature(
                coordinates: &extCoords,
                count: UInt(extCoords.count),
                interiorPolygons: interiorPolys.isEmpty ? nil : interiorPolys
            )
            feature.attributes = ["band": band.band]
            features.append(feature)
        }
        guard !features.isEmpty else { return nil }
        return MLNShapeCollectionFeature(shapes: features)
    }

    static func shape(_ geometry: FogUnionGeometry) -> MLNShape? {
        guard let bands = buildBands(geometry) else { return nil }
        return makeShape(from: bands)
    }
    #endif
}
