import Foundation
import simd

struct Macro58Gate<Key: Equatable>: Sendable where Key: Sendable {
    private var pending: (UUID, Key)?
    private var published: Key?
    var visible: Bool { published != nil }

    mutating func revoke() {
        pending = nil
        published = nil
    }

    mutating func issue(_ key: Key) -> UUID {
        if published != key { published = nil }
        let ticket = UUID()
        pending = (ticket, key)
        return ticket
    }

    mutating func complete(_ ticket: UUID, current: Key?, success: Bool) -> Bool {
        guard let (wanted, key) = pending, wanted == ticket else { return false }
        pending = nil
        published = success && current == key ? key : nil
        return visible
    }
}

enum Macro58Edges {
    typealias Point = (lat: Double, lon: Double)

    static func match(cells: [[Point]], rings: [[Point]]) -> Bool {
        typealias Vertex = SIMD2<Int64>
        func perimeter(_ paths: [[Point]]) -> Set<SIMD4<Int64>>? {
            var edges = Set<SIMD4<Int64>>()
            for path in paths {
                var vertices: [Vertex] = []
                for p in path {
                    guard abs(p.lat) < 86, abs(p.lon) <= 360 else { return nil }
                    vertices.append(Vertex(Int64((p.lat * 1e9).rounded()), Int64((p.lon * 1e9).rounded())))
                }
                if vertices.first == vertices.last && !vertices.isEmpty { vertices.removeLast() }
                guard vertices.count >= 3, var a = vertices.last else { return nil }
                for b in vertices {
                    guard a != b else { return nil }
                    let forward = a.x < b.x || (a.x == b.x && a.y < b.y)
                    let edge = forward ? SIMD4(a.x, a.y, b.x, b.y) : SIMD4(b.x, b.y, a.x, a.y)
                    if !edges.insert(edge).inserted { edges.remove(edge) }
                    a = b
                }
            }
            return edges
        }
        guard let expected = perimeter(cells), !expected.isEmpty else { return false }
        return perimeter(rings) == expected
    }
}

struct Macro58Rows: Sendable {
    static let maxVertices = 65_536
    static let maxSpans = 262_144

    let offsets: [UInt32]
    let spans: [SIMD2<UInt32>]

    private struct BucketedEdge {
        let a: SIMD2<Double>
        let b: SIMD2<Double>
        let yMax: Int
    }

    // INVARIANT: ADR-0007 §2.3 — O(H + V_frustum) row-interval edge bucketing with all-row fallback only for w <= 0 edges; empty M0 returns 0 spans (never nil).
    init?(rings: [[SIMD2<Double>]], inverse: simd_double3x3, width: Int, height: Int) {
        guard (1...8192).contains(width), (1...8192).contains(height) else { return nil }

        // Validate projective ground transform at top and bottom scanlines (linearity guarantees all interior rows).
        for y in [0, height - 1] {
            let left = inverse * SIMD3(0.0, Double(y) + 0.5, 1.0)
            let right = inverse * SIMD3(Double(width), Double(y) + 0.5, 1.0)
            guard left.z.isFinite, right.z.isFinite, left.z > 0, right.z > 0 else { return nil }
            let start = SIMD2(left.x, left.y) / left.z
            let axis = SIMD2(right.x, right.y) / right.z - start
            let length2 = simd_length_squared(axis)
            guard length2.isFinite, length2 > 0 else { return nil }
        }

        if rings.isEmpty {
            self.offsets = [UInt32](repeating: 0, count: height + 1)
            self.spans = []
            return
        }

        var totalVertices = 0
        for ring in rings {
            guard ring.count >= 3 else { return nil }
            totalVertices += ring.count
            guard totalVertices <= Self.maxVertices else { return nil }
        }

        let det = inverse.determinant
        guard det.isFinite, abs(det) > 0 else { return nil }
        let forward = inverse.inverse
        let forwardValid = (0..<3).allSatisfy { c in
            forward[c].x.isFinite && forward[c].y.isFinite && forward[c].z.isFinite
        }
        guard forwardValid else { return nil }

        var bucketedEdges = ContiguousArray<BucketedEdge>()
        bucketedEdges.reserveCapacity(totalVertices)
        var bucketStarts = [Int]()
        bucketStarts.reserveCapacity(totalVertices)
        var allRowEdges = ContiguousArray<(SIMD2<Double>, SIMD2<Double>)>()

        var startCounts = [Int](repeating: 0, count: height)

        for ring in rings {
            guard var a = ring.last else { return nil }
            guard a.x.isFinite, a.y.isFinite else { return nil }
            for b in ring {
                guard b.x.isFinite, b.y.isFinite else { return nil }
                if a != b {
                    let pa = forward * SIMD3(a.x, a.y, 1.0)
                    let pb = forward * SIMD3(b.x, b.y, 1.0)
                    if pa.z.isFinite && pb.z.isFinite && pa.z > 1e-9 && pb.z > 1e-9 {
                        let ya = pa.y / pa.z
                        let yb = pb.y / pb.z
                        if ya.isFinite && yb.isFinite {
                            let loY = min(ya, yb)
                            let hiY = max(ya, yb)
                            let maxScreenY = Double(height) + 1.0
                            // Clamp in Double before Int conversion so extreme near-plane ratios (|y| >= 2^63) never trap.
                            if hiY >= -1.0 && loY <= maxScreenY {
                                let clampedLo = min(max(loY - 0.5, -1.0), maxScreenY)
                                let clampedHi = min(max(hiY - 0.5, -1.0), maxScreenY)
                                // ±1 row pad prevents floating-point rounding misses at half-integer scanline centers.
                                let yMin = max(0, Int(floor(clampedLo)) - 1)
                                let yMax = min(height - 1, Int(ceil(clampedHi)) + 1)
                                if yMin <= yMax {
                                    bucketedEdges.append(BucketedEdge(a: a, b: b, yMax: yMax))
                                    bucketStarts.append(yMin)
                                    startCounts[yMin] += 1
                                }
                            }
                        } else {
                            allRowEdges.append((a, b))
                        }
                    } else {
                        allRowEdges.append((a, b))
                    }
                }
                a = b
            }
        }

        // CSR row-start index: O(H + V) flat storage without per-row heap allocations.
        var rowStartOffsets = [Int](repeating: 0, count: height + 1)
        for y in 0..<height {
            rowStartOffsets[y + 1] = rowStartOffsets[y] + startCounts[y]
        }
        var rowStartEdges = [Int](repeating: 0, count: bucketedEdges.count)
        var cursor = rowStartOffsets
        for idx in 0..<bucketedEdges.count {
            let yMin = bucketStarts[idx]
            rowStartEdges[cursor[yMin]] = idx
            cursor[yMin] += 1
        }

        var offsets: [UInt32] = []
        offsets.reserveCapacity(height + 1)
        offsets.append(0)
        var spans: [SIMD2<UInt32>] = []
        var crossings: [Double] = []
        var activeEdges: [Int] = []
        activeEdges.reserveCapacity(min(256, bucketedEdges.count))

        let widthD = Double(width)
        for y in 0..<height {
            let left = inverse * SIMD3(0.0, Double(y) + 0.5, 1.0)
            let right = inverse * SIMD3(widthD, Double(y) + 0.5, 1.0)
            guard left.z > 0, right.z > 0 else { return nil }
            let start = SIMD2(left.x, left.y) / left.z
            let axis = SIMD2(right.x, right.y) / right.z - start
            let length2 = simd_length_squared(axis)
            guard length2.isFinite, length2 > 0 else { return nil }
            let normal = SIMD2(-axis.y, axis.x)

            // Expire inactive edges in-place.
            var writeIdx = 0
            for readIdx in 0..<activeEdges.count {
                let edgeIdx = activeEdges[readIdx]
                if bucketedEdges[edgeIdx].yMax >= y {
                    activeEdges[writeIdx] = edgeIdx
                    writeIdx += 1
                }
            }
            if writeIdx < activeEdges.count {
                activeEdges.removeSubrange(writeIdx..<activeEdges.count)
            }

            // Activate edges starting at row y.
            let begin = rowStartOffsets[y]
            let end = rowStartOffsets[y + 1]
            if begin < end {
                for pos in begin..<end {
                    activeEdges.append(rowStartEdges[pos])
                }
            }

            crossings.removeAll(keepingCapacity: true)
            for edgeIdx in activeEdges {
                let e = bucketedEdges[edgeIdx]
                let p = simd_dot(e.a - start, normal)
                let q = simd_dot(e.b - start, normal)
                guard p.isFinite, q.isFinite else { return nil }
                if (p > 0) != (q > 0) {
                    let hit = e.a + (e.b - e.a) * (p / (p - q))
                    let t = min(1.0, max(0.0, simd_dot(hit - start, axis) / length2))
                    let x = widthD * t * left.z / ((1.0 - t) * right.z + t * left.z)
                    guard x.isFinite else { return nil }
                    crossings.append(x)
                }
            }
            for (ea, eb) in allRowEdges {
                let p = simd_dot(ea - start, normal)
                let q = simd_dot(eb - start, normal)
                guard p.isFinite, q.isFinite else { return nil }
                if (p > 0) != (q > 0) {
                    let hit = ea + (eb - ea) * (p / (p - q))
                    let t = min(1.0, max(0.0, simd_dot(hit - start, axis) / length2))
                    let x = widthD * t * left.z / ((1.0 - t) * right.z + t * left.z)
                    guard x.isFinite else { return nil }
                    crossings.append(x)
                }
            }
            guard crossings.count.isMultiple(of: 2) else { return nil }
            crossings.sort()
            for i in stride(from: 0, to: crossings.count, by: 2) {
                let lo = UInt32(min(max(ceil(crossings[i] - 0.5), 0.0), widthD))
                let hi = UInt32(min(max(ceil(crossings[i + 1] - 0.5), 0.0), widthD))
                if hi > lo { spans.append(SIMD2(lo, hi)) }
            }
            guard spans.count <= Self.maxSpans else { return nil }
            offsets.append(UInt32(spans.count))
        }
        self.offsets = offsets
        self.spans = spans
    }

    func open(x: Int, y: Int) -> Bool {
        (Int(offsets[y])..<Int(offsets[y + 1])).contains { i in
            Int(spans[i].x) <= x && x < Int(spans[i].y)
        }
    }
}

struct FogCellsRevisionKey: Equatable, Hashable, Sendable {
    let cellsRevision: UInt64
    let liveSessionCellsRevision: UInt64
    let includeLiveSessionCells: Bool
}

struct FogPrivacyRevisionKey: Equatable, Hashable, Sendable {
    let privacyMaskEpoch: UInt64
    let maskPrivacyZones: Bool
}

struct MacroMaskEpoch: Equatable, Hashable, Sendable {
    let providerPrivacyEpoch: UInt64
    let maskPrivacyZones: Bool
    let styleEpoch: UInt64
}

struct Macro58SdfBinding: Equatable, Sendable {
    let anchorLatDeg: Double
    let anchorLonDeg: Double
    let widthMeters: Double
    let heightMeters: Double
    let metersPerTexel: Double
    let widthPx: UInt32
    let heightPx: UInt32
}

#if canImport(MapLibre) && canImport(Metal) && canImport(MetalKit)
import CoreLocation
import TraVerseAppCore

struct Macro58Plane: Sendable {
    let mask: Macro58Rows
    let uniforms: [SIMD4<Float>]
    let groundUniforms: [SIMD4<Float>]
    let sdfScaleBias: SIMD4<Float>
    let featherWidthM: Float
    let subtexelZeroBiasM: Float
    let hasSdf: Bool
    let overscanMarginOk: Bool
    let overscanExceededFeather: Bool

    init?(matrix: simd_double4x4, center: CLLocationCoordinate2D, zoom: Double, height: Double,
          width: Int, rows: Int, rings: [[RedactedGeoPoint]], sdf: Macro58SdfBinding?) {
        guard width > 0, rows > 0, (11...22).contains(zoom), CLLocationCoordinate2DIsValid(center),
              height.isFinite, height >= 0 else { return nil }
        let world = 512.0 * exp2(zoom)
        let cosLat = cos(center.latitude * .pi / 180.0)
        guard cosLat > 1e-6 else { return nil }
        let ppm = world / (40_075_016.68557849 * cosLat)
        let pixelToNDC = simd_double3x3(
            SIMD3(2.0 / Double(width), 0, 0),
            SIMD3(0, -2.0 / Double(rows), 0),
            SIMD3(-1, 1, 1)
        )
        func xyw(_ p: SIMD4<Double>) -> SIMD3<Double> { SIMD3(p.x, p.y, p.w) }
        func inverse(_ m: simd_double4x4, _ z: Double) -> simd_double3x3 {
            simd_double3x3(xyw(m[0]), xyw(m[1]), xyw(m[3] + m[2] * z)).inverse * pixelToNDC
        }
        let focus = inverse(matrix, 0) * SIMD3(Double(width) / 2.0, Double(rows) / 2.0, 1.0)
        guard focus.z.isFinite, focus.z > 0, focus.x.isFinite else { return nil }
        let canonicalX = (center.longitude + 180.0) * world / 360.0
        let copy = ((focus.x / focus.z - canonicalX) / world).rounded()
        func northing(_ lat: Double) -> Double { (1.0 - asinh(tan(lat * .pi / 180.0)) / .pi) * world / 2.0 }
        let origin = SIMD2(canonicalX + copy * world, northing(center.latitude))
        var local = matrix
        local[3] = matrix * SIMD4(origin.x, origin.y, 0, 1)
        let ground = inverse(local, 0)
        let deck = inverse(local, height)
        for x in [0.0, Double(width)] {
            for y in [0.0, Double(rows)] {
                let p = SIMD3(x, y, 1.0)
                let g = ground * p
                guard g.z.isFinite, g.z > 0, abs(g.x / g.z) < world / 4.0, (deck * p).z > 0 else { return nil }
            }
        }

        var paths: [[SIMD2<Double>]] = []
        paths.reserveCapacity(rings.count)
        for ring in rings {
            guard ring.count >= 4, ring.first == ring.last else { return nil }
            var path: [SIMD2<Double>] = []
            path.reserveCapacity(ring.count)
            for v in ring {
                guard abs(v.latDeg) < 85.051129, v.lonDeg.isFinite else { return nil }
                let x = (v.lonDeg - center.longitude).remainder(dividingBy: 360.0) * world / 360.0
                if let prev = path.last, abs(x - prev.x) >= world / 2.0 { return nil }
                path.append(SIMD2(x, northing(v.latDeg) - origin.y))
            }
            paths.append(path)
        }

        guard let coverage = Macro58Rows(rings: paths, inverse: ground, width: width, height: rows) else { return nil }
        mask = coverage

        let period = Double(Cartography35PatternAtlas.cloudMacroSizePx) / 2.0
        let t = deck.transpose
        let u = (t[0] + t[2] * origin.x.remainder(dividingBy: period)) / period
        let v = (t[1] + t[2] * origin.y.remainder(dividingBy: period)) / period
        let depth = t[0] * local[0].z + t[1] * local[1].z + t[2] * (local[3].z + height * local[2].z)
        let packed = [u, v, t[2], depth].map { SIMD4<Float>(Float($0.x), Float($0.y), Float($0.z), 0) }
        guard packed.allSatisfy({ $0.x.isFinite && $0.y.isFinite && $0.z.isFinite }) else { return nil }
        uniforms = packed

        if paths.isEmpty {
            // Empty M0 renders a uniform full-fog deck without SDF feathering or revocation.
            groundUniforms = [.zero, .zero, SIMD4<Float>(0, 0, 1, 0)]
            sdfScaleBias = SIMD4<Float>(0, 0, 0.5, 0.5)
            featherWidthM = 0
            subtexelZeroBiasM = 0
            hasSdf = false
            overscanMarginOk = true
            overscanExceededFeather = false
            return
        }

        guard let sdf,
              sdf.widthMeters.isFinite, sdf.heightMeters.isFinite, sdf.metersPerTexel.isFinite,
              sdf.widthMeters > 0, sdf.heightMeters > 0, sdf.metersPerTexel > 0,
              sdf.widthPx >= 4, sdf.heightPx >= 4,
              abs(sdf.anchorLatDeg) < 85.051129, sdf.anchorLonDeg.isFinite else { return nil }

        let cosAnchor = cos(sdf.anchorLatDeg * .pi / 180.0)
        guard cosAnchor > 1e-6 else { return nil }
        // INVARIANT: Exact anchor-local Mercator meters matching fog_volumetric_sdf.cpp geo_to_anchor_local_m (0.0 half-texel offset).
        let metersPerWorldPx = (40_075_016.68557849 * cosAnchor) / world
        let anchorOffsetX = (sdf.anchorLonDeg - center.longitude).remainder(dividingBy: 360.0) * world / 360.0
        let anchorOffsetY = northing(sdf.anchorLatDeg) - origin.y

        let gt = ground.transpose
        let eastRow = (gt[0] - anchorOffsetX * gt[2]) * metersPerWorldPx
        let northRow = -(gt[1] - anchorOffsetY * gt[2]) * metersPerWorldPx
        let wRow = gt[2]
        let groundPacked = [eastRow, northRow, wRow].map { SIMD4<Float>(Float($0.x), Float($0.y), Float($0.z), 0) }
        let scaleBias = SIMD4<Float>(Float(1.0 / sdf.widthMeters), Float(-1.0 / sdf.heightMeters), 0.5, 0.5)
        guard groundPacked.allSatisfy({ $0.x.isFinite && $0.y.isFinite && $0.z.isFinite }),
              scaleBias.x.isFinite, scaleBias.y.isFinite else { return nil }

        let featherM = max(32.0, 32.0 / ppm)
        let marginU = 2.0 / Double(sdf.widthPx)
        let marginV = 2.0 / Double(sdf.heightPx)
        let featherPadU = featherM / sdf.widthMeters
        let featherPadV = featherM / sdf.heightMeters
        var marginOk = true
        var exceededFeather = false
        for x in [0.0, Double(width)] {
            for y in [0.0, Double(rows)] {
                let p = SIMD3(x, y, 1.0)
                let gw = simd_dot(wRow, p)
                guard gw > 0 else { return nil }
                let eastM = simd_dot(eastRow, p) / gw
                let northM = simd_dot(northRow, p) / gw
                let uvX = eastM / sdf.widthMeters + 0.5
                let uvY = -northM / sdf.heightMeters + 0.5
                if uvX < marginU || uvX > 1.0 - marginU || uvY < marginV || uvY > 1.0 - marginV {
                    marginOk = false
                }
                if uvX < -featherPadU || uvX > 1.0 + featherPadU || uvY < -featherPadV || uvY > 1.0 + featherPadV {
                    exceededFeather = true
                }
            }
        }

        groundUniforms = groundPacked
        sdfScaleBias = scaleBias
        featherWidthM = Float(featherM)
        subtexelZeroBiasM = Float(0.25 * sdf.metersPerTexel)
        hasSdf = true
        overscanMarginOk = marginOk
        overscanExceededFeather = exceededFeather
    }
}
#endif
