import Compression
import Foundation

public struct RideableHexSnapshot: Sendable, Equatable, CustomStringConvertible, CustomDebugStringConvertible {
    public static let srtmVoidElevationMeters: Int16 = -32768
    private static let minValidElevationMeters: Int16 = -500
    private static let maxValidElevationMeters: Int16 = 9000
    public static let empty = RideableHexSnapshot(sortedH3Ids: [], elevationsMeters: [])

    public let sortedH3Ids: [UInt64]
    public let elevationsMeters: [Int16]

    public var count: Int { sortedH3Ids.count }
    public var isEmpty: Bool { sortedH3Ids.isEmpty }
    public var description: String { "RideableHexSnapshot(count=\(sortedH3Ids.count))" }
    public var debugDescription: String { description }

    public init(sortedH3Ids: [UInt64], elevationsMeters: [Int16]) {
        precondition(sortedH3Ids.count == elevationsMeters.count, "sortedH3Ids and elevationsMeters must have equal length")
        self.sortedH3Ids = sortedH3Ids
        self.elevationsMeters = elevationsMeters
    }

    public func containsCell(_ cellId: UInt64) -> Bool {
        binarySearchIndex(of: cellId) != nil
    }

    public func elevationOrNull(_ cellId: UInt64) -> Int? {
        guard let idx = binarySearchIndex(of: cellId) else { return nil }
        let raw = elevationsMeters[idx]
        return Self.isValidElevationMeters(raw) ? Int(raw) : nil
    }

    public static func isValidElevationMeters(_ elevation: Int16) -> Bool {
        elevation != srtmVoidElevationMeters &&
            elevation >= minValidElevationMeters &&
            elevation <= maxValidElevationMeters
    }

    private func binarySearchIndex(of cellId: UInt64) -> Int? {
        var lo = 0
        var hi = sortedH3Ids.count - 1
        while lo <= hi {
            let mid = (lo + hi) >> 1
            let current = sortedH3Ids[mid]
            if current < cellId {
                lo = mid + 1
            } else if current > cellId {
                hi = mid - 1
            } else {
                return mid
            }
        }
        return nil
    }
}

public final class RegionPackDemProvider: @unchecked Sendable {
    public static let hexIndexFilename = "hex_index.bin.zst"
    public static let srtmVoidElevationMeters: Int16 = -32768
    public static let defaultFreshnessCheckIntervalSeconds: TimeInterval = 5.0

    private static let minValidElevationMeters: Int16 = -500
    private static let maxValidElevationMeters: Int16 = 9000
    private static let h3Res10: Int32 = 10
    private static let tvhxVersion: UInt16 = 1
    private static let headerBytes = 24
    private static let recordBytes = 12
    private static let maxRecords = 4_000_000
    private static let maxCompressedBytes = 64 * 1024 * 1024
    private static let maxDecompressedBytes = 64 * 1024 * 1024
    private static let metersPerDegLat = 111_320.0
    private static let weightSmoothingM2 = 400.0
    private static let boundaryNeighborMaxMeters = 140.0

    private struct FileFingerprint: Equatable {
        let path: String
        let inode: UInt64
        let modifiedSeconds: TimeInterval
        let size: UInt64
    }

    private final class HexDemTable: Sendable {
        let h3Ids: [UInt64]
        let elevations: [Int16]

        init(h3Ids: [UInt64], elevations: [Int16]) {
            self.h3Ids = h3Ids
            self.elevations = elevations
        }

        func containsCell(_ cellId: UInt64) -> Bool {
            var lo = 0
            var hi = h3Ids.count - 1
            while lo <= hi {
                let mid = (lo + hi) >> 1
                let current = h3Ids[mid]
                if current < cellId {
                    lo = mid + 1
                } else if current > cellId {
                    hi = mid - 1
                } else {
                    return true
                }
            }
            return false
        }

        func lookupValidElevation(_ cellId: UInt64) -> Int16? {
            var lo = 0
            var hi = h3Ids.count - 1
            while lo <= hi {
                let mid = (lo + hi) >> 1
                let current = h3Ids[mid]
                if current < cellId {
                    lo = mid + 1
                } else if current > cellId {
                    hi = mid - 1
                } else {
                    let raw = elevations[mid]
                    return Self.isValid(raw) ? raw : nil
                }
            }
            return nil
        }

        private static func isValid(_ elev: Int16) -> Bool {
            elev != RegionPackDemProvider.srtmVoidElevationMeters &&
                elev >= RegionPackDemProvider.minValidElevationMeters &&
                elev <= RegionPackDemProvider.maxValidElevationMeters
        }
    }

    private final class DemSnapshot: Sendable {
        let fingerprints: [FileFingerprint]
        let tables: [HexDemTable]
        let tablesByPackId: [String: HexDemTable]

        init(fingerprints: [FileFingerprint], tables: [HexDemTable], tablesByPackId: [String: HexDemTable]) {
            self.fingerprints = fingerprints
            self.tables = tables
            self.tablesByPackId = tablesByPackId
        }

        func lookupValidElevation(_ cellId: UInt64) -> Int16? {
            for table in tables {
                if let elev = table.lookupValidElevation(cellId) {
                    return elev
                }
            }
            return nil
        }
    }

    private let regionPacksDirectory: URL
    private let nativeCore: any NativeCoreBridging
    private let freshnessCheckIntervalSeconds: TimeInterval
    private let lock = NSLock()
    private let reloadLock = NSLock()
    private var cachedSnapshot = DemSnapshot(fingerprints: [], tables: [], tablesByPackId: [:])
    private var hasCheckedFilesystem = false
    private var lastFreshnessCheckTime: CFAbsoluteTime = -.infinity
    private var _reloadCount = 0
    private var _fileReadCount = 0
    private var _directoryScanCount = 0

    public var reloadCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return _reloadCount
    }

    public var fileReadCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return _fileReadCount
    }

    public var directoryScanCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return _directoryScanCount
    }

    public init(
        regionPacksDirectory: URL,
        nativeCore: any NativeCoreBridging,
        freshnessCheckIntervalSeconds: TimeInterval = RegionPackDemProvider.defaultFreshnessCheckIntervalSeconds
    ) {
        self.regionPacksDirectory = regionPacksDirectory
        self.nativeCore = nativeCore
        self.freshnessCheckIntervalSeconds = max(0.0, freshnessCheckIntervalSeconds)
    }

    public func invalidateSnapshot() {
        lock.lock()
        hasCheckedFilesystem = false
        lastFreshnessCheckTime = -.infinity
        lock.unlock()
    }

    public var elevationProvider: NativeElevationProvider {
        { [weak self] lat, lon in
            self?.elevationMeters(latitude: lat, longitude: lon)
        }
    }

    public func loadedHexCount() -> Int {
        loadSnapshotIfNeeded().tables.reduce(0) { $0 + $1.h3Ids.count }
    }

    public func countUnlockedHexesInPack(packId: String, unlockedHexIds: Set<UInt64>) -> Int? {
        guard Self.isSafePackLookupId(packId) else { return nil }
        guard let table = loadSnapshotIfNeeded().tablesByPackId[packId] else { return nil }
        var matched = 0
        for cellId in unlockedHexIds where table.containsCell(cellId) {
            matched += 1
        }
        return matched
    }

    public func totalRideableHexCount(packId: String) -> Int? {
        guard Self.isSafePackLookupId(packId) else { return nil }
        return loadSnapshotIfNeeded().tablesByPackId[packId]?.h3Ids.count
    }

    public func rideableHexSnapshot(packId: String) -> RideableHexSnapshot? {
        guard Self.isSafePackLookupId(packId) else { return nil }
        guard let table = loadSnapshotIfNeeded().tablesByPackId[packId] else { return nil }
        return RideableHexSnapshot(sortedH3Ids: table.h3Ids, elevationsMeters: table.elevations)
    }

    private static func isSafePackLookupId(_ packId: String) -> Bool {
        !packId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
            !packId.contains("/") &&
            !packId.contains("\\") &&
            packId != "." &&
            packId != ".."
    }

    private struct RingNeighborSample {
        let lat: Double
        let lon: Double
        let elev: Double
    }

    private struct CachedRingNeighborhood {
        let originCell: UInt64
        let hasOriginElev: Bool
        let samples: [RingNeighborSample]
    }

    public func elevationMeters(latitude latDeg: Double, longitude lonDeg: Double) -> Double? {
        guard latDeg.isFinite, lonDeg.isFinite, (-90.0...90.0).contains(latDeg), (-180.0...180.0).contains(lonDeg) else {
            return nil
        }
        let snapshot = loadSnapshotIfNeeded()
        guard !snapshot.tables.isEmpty else { return nil }

        guard let originCell = try? nativeCore.latLngToCell(lat: latDeg, lon: lonDeg, resolution: Self.h3Res10) else {
            return nil
        }
        let neighborhood = buildRingNeighborhood(originCell: originCell, snapshot: snapshot)
        return Self.evaluateElevation(latitude: latDeg, longitude: lonDeg, neighborhood: neighborhood)
    }

    public func elevationMetersBatch(points: [(lat: Double, lng: Double)]) -> [Double?] {
        guard !points.isEmpty else { return [] }
        let snapshot = loadSnapshotIfNeeded()
        guard !snapshot.tables.isEmpty else {
            return [Double?](repeating: nil, count: points.count)
        }
        var results = [Double?](repeating: nil, count: points.count)
        // INVARIANT: Cache only the 1-ring H3 neighbor samples for lastCellId and evaluate the local tangent plane
        // at each exact (lat, lon) so elevationMetersBatch matches elevationMeters continuously inside every ~132m hex.
        var cachedNeighborhood: CachedRingNeighborhood?
        for (idx, pt) in points.enumerated() {
            let latDeg = pt.lat
            let lonDeg = pt.lng
            guard latDeg.isFinite, lonDeg.isFinite,
                  (-90.0...90.0).contains(latDeg), (-180.0...180.0).contains(lonDeg) else {
                continue
            }
            guard let originCell = try? nativeCore.latLngToCell(lat: latDeg, lon: lonDeg, resolution: Self.h3Res10) else {
                continue
            }
            let neighborhood: CachedRingNeighborhood
            if let existing = cachedNeighborhood, existing.originCell == originCell {
                neighborhood = existing
            } else {
                neighborhood = buildRingNeighborhood(originCell: originCell, snapshot: snapshot)
                cachedNeighborhood = neighborhood
            }
            results[idx] = Self.evaluateElevation(latitude: latDeg, longitude: lonDeg, neighborhood: neighborhood)
        }
        return results
    }

    private func buildRingNeighborhood(
        originCell: UInt64,
        snapshot: DemSnapshot
    ) -> CachedRingNeighborhood {
        let hasOriginElev = snapshot.lookupValidElevation(originCell) != nil
        let ringCells = (try? nativeCore.gridDiskK1(originCell)) ?? [originCell]
        var samples = [RingNeighborSample]()
        samples.reserveCapacity(ringCells.count)
        for cell in ringCells {
            guard let elev = snapshot.lookupValidElevation(cell),
                  let center = try? nativeCore.cellToLatLng(cell) else { continue }
            samples.append(RingNeighborSample(lat: center.lat, lon: center.lon, elev: Double(elev)))
        }
        return CachedRingNeighborhood(originCell: originCell, hasOriginElev: hasOriginElev, samples: samples)
    }

    private static func evaluateElevation(
        latitude latDeg: Double,
        longitude lonDeg: Double,
        neighborhood: CachedRingNeighborhood
    ) -> Double? {
        guard !neighborhood.samples.isEmpty else { return nil }
        let cosLat = max(1e-6, cos(latDeg * .pi / 180.0))
        var xs = [Double]()
        var ys = [Double]()
        var zs = [Double]()
        xs.reserveCapacity(neighborhood.samples.count)
        ys.reserveCapacity(neighborhood.samples.count)
        zs.reserveCapacity(neighborhood.samples.count)
        var minZ = Double.infinity
        var maxZ = -Double.infinity
        var minDist = Double.infinity

        for sample in neighborhood.samples {
            let dx = (sample.lon - lonDeg) * Self.metersPerDegLat * cosLat
            let dy = (sample.lat - latDeg) * Self.metersPerDegLat
            let z = sample.elev
            xs.append(dx)
            ys.append(dy)
            zs.append(z)
            if z < minZ { minZ = z }
            if z > maxZ { maxZ = z }
            let d = hypot(dx, dy)
            if d < minDist { minDist = d }
        }

        if zs.count == 1 {
            return (neighborhood.hasOriginElev || minDist <= Self.boundaryNeighborMaxMeters) ? zs[0] : nil
        }

        // INVARIANT: ADR-002/003 — local tangent-plane fit over 1-ring H3 Res 10 centers preserves continuous slope inside ~132 m hexes and across hex boundaries while staying exact on flat terrain.
        let fitted = Self.solveLocalLinearElevation(xs: xs, ys: ys, zs: zs)
        return min(maxZ, max(minZ, fitted))
    }

    private func loadSnapshotIfNeeded() -> DemSnapshot {
        let now = CFAbsoluteTimeGetCurrent()
        lock.lock()
        if hasCheckedFilesystem,
           freshnessCheckIntervalSeconds > 0.0,
           (now - lastFreshnessCheckTime) < freshnessCheckIntervalSeconds {
            let snap = cachedSnapshot
            lock.unlock()
            return snap
        }
        lock.unlock()

        reloadLock.lock()
        defer { reloadLock.unlock() }

        let nowInReload = CFAbsoluteTimeGetCurrent()
        lock.lock()
        if hasCheckedFilesystem,
           freshnessCheckIntervalSeconds > 0.0,
           (nowInReload - lastFreshnessCheckTime) < freshnessCheckIntervalSeconds {
            let snap = cachedSnapshot
            lock.unlock()
            return snap
        }
        _directoryScanCount += 1
        lock.unlock()

        let latestFiles = discoverHexIndexFiles()
        let latestPairs: [(URL, FileFingerprint)] = latestFiles.compactMap { url in
            Self.fingerprint(for: url).map { (url, $0) }
        }
        let latestFingerprints = latestPairs.map(\.1)

        lock.lock()
        if cachedSnapshot.fingerprints == latestFingerprints {
            hasCheckedFilesystem = true
            lastFreshnessCheckTime = CFAbsoluteTimeGetCurrent()
            let snap = cachedSnapshot
            lock.unlock()
            return snap
        }
        _reloadCount += 1
        lock.unlock()

        var tables = [HexDemTable]()
        var tablesByPackId = [String: HexDemTable]()
        var fingerprints = [FileFingerprint]()
        for (file, observedFp) in latestPairs {
            if let (table, actualFp) = readAndParseWithRetry(file: file) {
                tables.append(table)
                let packName = file.deletingLastPathComponent().lastPathComponent
                if Self.isSafePackLookupId(packName) {
                    tablesByPackId[packName] = table
                }
                fingerprints.append(actualFp)
            } else if FileManager.default.fileExists(atPath: file.path) {
                // INVARIANT: negative-cache corrupt/unreadable pack fingerprint so repeated lookups never thrash disk/CPU until the file changes.
                fingerprints.append(observedFp)
            }
        }
        let next = DemSnapshot(fingerprints: fingerprints, tables: tables, tablesByPackId: tablesByPackId)
        lock.lock()
        cachedSnapshot = next
        hasCheckedFilesystem = true
        lastFreshnessCheckTime = CFAbsoluteTimeGetCurrent()
        lock.unlock()
        return next
    }

    private func discoverHexIndexFiles() -> [URL] {
        let fm = FileManager.default
        guard fm.fileExists(atPath: regionPacksDirectory.path) else { return [] }
        let direct = regionPacksDirectory.appendingPathComponent(Self.hexIndexFilename, isDirectory: false)
        if fm.fileExists(atPath: direct.path) {
            return [direct]
        }
        guard let children = try? fm.contentsOfDirectory(at: regionPacksDirectory, includingPropertiesForKeys: [.isDirectoryKey], options: []) else {
            return []
        }
        var found = [URL]()
        for child in children {
            let name = child.lastPathComponent
            if name.hasPrefix(".") || name.hasSuffix(".tmp") || name.hasSuffix(".partial") { continue }
            var isDir: ObjCBool = false
            guard fm.fileExists(atPath: child.path, isDirectory: &isDir), isDir.boolValue else { continue }
            let candidate = child.appendingPathComponent(Self.hexIndexFilename, isDirectory: false)
            if fm.fileExists(atPath: candidate.path) {
                found.append(candidate)
            }
        }
        found.sort { $0.path < $1.path }
        return found
    }

    private func readAndParseWithRetry(file: URL) -> (HexDemTable, FileFingerprint)? {
        for attempt in 0..<2 {
            guard let fp = Self.fingerprint(for: file), fp.size > 0, fp.size <= UInt64(Self.maxCompressedBytes) else {
                if attempt == 1 { return nil }
                continue
            }
            guard let raw = try? Data(contentsOf: file) else {
                if attempt == 1 { return nil }
                continue
            }
            lock.lock()
            _fileReadCount += 1
            lock.unlock()
            guard let payload = decompressPayload(raw),
                  let table = Self.parseTvhx(payload) else {
                return nil
            }
            let updatedFp = FileFingerprint(
                path: fp.path,
                inode: fp.inode,
                modifiedSeconds: fp.modifiedSeconds,
                size: UInt64(raw.count)
            )
            return (table, updatedFp)
        }
        return nil
    }

    private func decompressPayload(_ raw: Data) -> Data? {
        guard raw.count >= 4 else { return nil }
        let b0 = raw[raw.startIndex]
        let b1 = raw[raw.startIndex + 1]
        let b2 = raw[raw.startIndex + 2]
        let b3 = raw[raw.startIndex + 3]

        // Zstandard frame magic: 28 B5 2F FD
        if b0 == 0x28 && b1 == 0xB5 && b2 == 0x2F && b3 == 0xFD {
            return try? nativeCore.decompressZstd(raw, maxOutputBytes: Self.maxDecompressedBytes)
        }
        // Fallback TVZ1 codec: "TVZ1" + uint32_le uncompressed_len + RFC 1950 zlib stream
        if raw.count >= 14 && b0 == 0x54 && b1 == 0x56 && b2 == 0x5A && b3 == 0x31 {
            let expectedLen = Int(Self.readU32LE(raw, offset: 4))
            guard expectedLen > 0 && expectedLen <= Self.maxDecompressedBytes else { return nil }
            let cmf = raw[raw.startIndex + 8]
            let flg = raw[raw.startIndex + 9]
            guard (cmf & 0x0F) == 8, (flg & 0x20) == 0, (Int(cmf) * 256 + Int(flg)) % 31 == 0 else { return nil }
            let deflateStart = raw.startIndex + 10
            let deflateEnd = raw.endIndex - 4
            guard deflateEnd > deflateStart else { return nil }
            let expectedAdler = Self.readU32BE(raw, offset: raw.count - 4)
            let deflateSlice = raw[deflateStart..<deflateEnd]
            var output = Data(count: expectedLen)
            let decodedLen: Int = output.withUnsafeMutableBytes { dstBuf in
                deflateSlice.withUnsafeBytes { srcBuf in
                    guard let dstPtr = dstBuf.bindMemory(to: UInt8.self).baseAddress,
                          let srcPtr = srcBuf.bindMemory(to: UInt8.self).baseAddress else { return 0 }
                    return compression_decode_buffer(dstPtr, expectedLen, srcPtr, deflateSlice.count, nil, COMPRESSION_ZLIB)
                }
            }
            guard decodedLen == expectedLen, Self.adler32(output) == expectedAdler else { return nil }
            return output
        }
        // Uncompressed raw TVHX
        if b0 == 0x54 && b1 == 0x56 && b2 == 0x48 && b3 == 0x58 {
            return raw
        }
        return nil
    }

    private static func parseTvhx(_ payload: Data) -> HexDemTable? {
        guard payload.count >= headerBytes else { return nil }
        guard payload[0] == 0x54, payload[1] == 0x56, payload[2] == 0x48, payload[3] == 0x58 else { return nil }
        let version = readU16LE(payload, offset: 4)
        let h3Res = payload[6]
        let recordCount = Int(readU32LE(payload, offset: 8))
        let expectedCrc = readU32LE(payload, offset: 20)

        guard version == tvhxVersion, h3Res == UInt8(h3Res10), recordCount <= maxRecords else { return nil }
        guard headerBytes + recordCount * recordBytes == payload.count else { return nil }

        let actualCrc = crc32IEEE(payload, offset: headerBytes, count: payload.count - headerBytes)
        guard actualCrc == expectedCrc else { return nil }

        var h3Ids = [UInt64]()
        var elevations = [Int16]()
        h3Ids.reserveCapacity(recordCount)
        elevations.reserveCapacity(recordCount)
        for i in 0..<recordCount {
            let base = headerBytes + i * recordBytes
            let h3 = readU64LE(payload, offset: base)
            let elev = Int16(bitPattern: readU16LE(payload, offset: base + 8))
            if i > 0 && h3 <= h3Ids[i - 1] {
                return nil
            }
            h3Ids.append(h3)
            elevations.append(elev)
        }
        return HexDemTable(h3Ids: h3Ids, elevations: elevations)
    }

    private static func solveLocalLinearElevation(xs: [Double], ys: [Double], zs: [Double]) -> Double {
        let count = zs.count
        var s1 = 0.0, sx = 0.0, sy = 0.0
        var sxx = 0.0, sxy = 0.0, syy = 0.0
        var sz = 0.0, sxz = 0.0, syz = 0.0

        for i in 0..<count {
            let x = xs[i], y = ys[i], z = zs[i]
            let w = 1.0 / (x * x + y * y + weightSmoothingM2)
            s1 += w
            sx += w * x
            sy += w * y
            sxx += w * x * x
            sxy += w * x * y
            syy += w * y * y
            sz += w * z
            sxz += w * x * z
            syz += w * y * z
        }

        if count >= 3 {
            let det = det3(s1, sx, sy, sx, sxx, sxy, sy, sxy, syy)
            let scale = s1 * sxx * syy
            if scale > 0.0 && abs(det) > 1e-6 * scale {
                let detA = det3(sz, sx, sy, sxz, sxx, sxy, syz, sxy, syy)
                let z0 = detA / det
                if z0.isFinite { return z0 }
            }
        }

        let meanX = sx / s1
        let meanY = sy / s1
        var cxx = 0.0, cxy = 0.0, cyy = 0.0
        for i in 0..<count {
            let dx = xs[i] - meanX
            let dy = ys[i] - meanY
            let w = 1.0 / (xs[i] * xs[i] + ys[i] * ys[i] + weightSmoothingM2)
            cxx += w * dx * dx
            cxy += w * dx * dy
            cyy += w * dy * dy
        }
        let trace = cxx + cyy
        if trace > 1e-6 {
            let diff = cxx - cyy
            let lambda = 0.5 * (trace + sqrt(diff * diff + 4.0 * cxy * cxy))
            var ux = cxy
            var uy = lambda - cxx
            if hypot(ux, uy) < 1e-9 {
                ux = lambda - cyy
                uy = cxy
            }
            let norm = hypot(ux, uy)
            if norm > 1e-9 {
                ux /= norm
                uy /= norm
                var st = 0.0, stt = 0.0, stz = 0.0
                for i in 0..<count {
                    let t = xs[i] * ux + ys[i] * uy
                    let w = 1.0 / (xs[i] * xs[i] + ys[i] * ys[i] + weightSmoothingM2)
                    st += w * t
                    stt += w * t * t
                    stz += w * t * zs[i]
                }
                let det2 = s1 * stt - st * st
                if abs(det2) > 1e-6 * s1 * stt {
                    let z0 = (sz * stt - st * stz) / det2
                    if z0.isFinite { return z0 }
                }
            }
        }
        return sz / s1
    }

    private static func det3(
        _ a: Double, _ b: Double, _ c: Double,
        _ d: Double, _ e: Double, _ f: Double,
        _ g: Double, _ h: Double, _ i: Double
    ) -> Double {
        a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
    }

    private static func fingerprint(for url: URL) -> FileFingerprint? {
        guard let attrs = try? FileManager.default.attributesOfItem(atPath: url.path) else { return nil }
        let inode = (attrs[.systemFileNumber] as? NSNumber)?.uint64Value ?? 0
        let size = (attrs[.size] as? NSNumber)?.uint64Value ?? 0
        let mod = (attrs[.modificationDate] as? Date)?.timeIntervalSince1970 ?? 0
        return FileFingerprint(path: url.path, inode: inode, modifiedSeconds: mod, size: size)
    }

    private static func readU16LE(_ data: Data, offset: Int) -> UInt16 {
        let base = data.startIndex + offset
        return UInt16(data[base]) | (UInt16(data[base + 1]) << 8)
    }

    private static func readU32LE(_ data: Data, offset: Int) -> UInt32 {
        let base = data.startIndex + offset
        return UInt32(data[base]) |
            (UInt32(data[base + 1]) << 8) |
            (UInt32(data[base + 2]) << 16) |
            (UInt32(data[base + 3]) << 24)
    }

    private static func readU32BE(_ data: Data, offset: Int) -> UInt32 {
        let base = data.startIndex + offset
        return (UInt32(data[base]) << 24) |
            (UInt32(data[base + 1]) << 16) |
            (UInt32(data[base + 2]) << 8) |
            UInt32(data[base + 3])
    }

    private static func readU64LE(_ data: Data, offset: Int) -> UInt64 {
        let lo = UInt64(readU32LE(data, offset: offset))
        let hi = UInt64(readU32LE(data, offset: offset + 4))
        return lo | (hi << 32)
    }

    private static func adler32(_ data: Data) -> UInt32 {
        var s1: UInt32 = 1
        var s2: UInt32 = 0
        for byte in data {
            s1 = (s1 + UInt32(byte)) % 65521
            s2 = (s2 + s1) % 65521
        }
        return (s2 << 16) | s1
    }

    private static func crc32IEEE(_ data: Data, offset: Int, count: Int) -> UInt32 {
        var crc: UInt32 = 0xFFFF_FFFF
        let start = data.startIndex + offset
        let end = start + count
        var idx = start
        while idx < end {
            crc ^= UInt32(data[idx])
            for _ in 0..<8 {
                let mask = UInt32(bitPattern: -Int32(crc & 1))
                crc = (crc >> 1) ^ (0xEDB8_8320 & mask)
            }
            idx += 1
        }
        return ~crc
    }
}
