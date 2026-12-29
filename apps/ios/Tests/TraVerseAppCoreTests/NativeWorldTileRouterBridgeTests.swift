import Foundation
import XCTest
@testable import TraVerseAppCore

final class NativeWorldTileRouterBridgeTests: XCTestCase {
    private static func resolveUnifiedDylibPath() -> String? {
        if let envPath = ProcessInfo.processInfo.environment["TRAVERSE_NATIVE_CORE_DYLIB"],
           !envPath.isEmpty,
           FileManager.default.fileExists(atPath: envPath) {
            return envPath
        }
        return nil
    }

    func testLP64StructLayoutsAndAdr006Redaction() {
        XCTAssertEqual(WorldTileRouterLP64Layout.packEntrySize, 56)
        XCTAssertEqual(WorldTileRouterLP64Layout.packEntryAlignment, 8)
        XCTAssertEqual(WorldTileRouterLP64Layout.packIdOffset, 0)
        XCTAssertEqual(WorldTileRouterLP64Layout.pathOffset, 8)
        XCTAssertEqual(WorldTileRouterLP64Layout.minLonOffset, 16)
        XCTAssertEqual(WorldTileRouterLP64Layout.minLatOffset, 24)
        XCTAssertEqual(WorldTileRouterLP64Layout.maxLonOffset, 32)
        XCTAssertEqual(WorldTileRouterLP64Layout.maxLatOffset, 40)
        XCTAssertEqual(WorldTileRouterLP64Layout.priorityRankOffset, 48)
        XCTAssertEqual(WorldTileRouterLP64Layout.isClippedPolyOffset, 52)
        XCTAssertEqual(WorldTileRouterLP64Layout.isWorldBaseOffset, 53)

        XCTAssertEqual(WorldTileRouterLP64Layout.tileResultSize, 32)
        XCTAssertEqual(WorldTileRouterLP64Layout.tileResultAlignment, 8)
        XCTAssertEqual(WorldTileRouterLP64Layout.resultDataOffset, 0)
        XCTAssertEqual(WorldTileRouterLP64Layout.resultLenOffset, 8)
        XCTAssertEqual(WorldTileRouterLP64Layout.resultGenerationOffset, 16)
        XCTAssertEqual(WorldTileRouterLP64Layout.resultIsGzippedOffset, 24)
        XCTAssertEqual(WorldTileRouterLP64Layout.resultWasMergedOffset, 25)
        XCTAssertEqual(WorldTileRouterLP64Layout.resultSourcePackCountOffset, 26)

        let entry = NativeWorldPackEntry(
            packId: "ru-mow-moscow",
            basemapPmtilesPath: "/private/var/mobile/secret/ru-mow-moscow.pmtiles",
            minLon: 37.31,
            minLat: 55.52,
            maxLon: 37.91,
            maxLat: 55.92,
            priorityRank: 10,
            isClippedPoly: true
        )
        XCTAssertFalse("\(entry)".contains("/private/var/mobile/secret"))
        XCTAssertFalse("\(entry)".contains("55.52"))
        XCTAssertFalse("\(entry)".contains("37.31"))

        let res = NativeWorldTileResult(status: .ok, data: Data([0x1a, 0x05]), generation: 3, isGzipped: false, wasMerged: true, sourcePackCount: 2)
        XCTAssertTrue("\(res)".contains("bytes=2"))
        XCTAssertTrue("\(res)".contains("merged=true"))
    }

    func testLiveWorldTileRouterSinglePackBorderMergeAnd20PackFdCap() throws {
        guard let dylibPath = Self.resolveUnifiedDylibPath() else {
            throw XCTSkip("Set TRAVERSE_NATIVE_CORE_DYLIB to run live unified native world tile router tests.")
        }

        let bridge = try DlopenNativeCoreBridge(libraryPath: dylibPath)
        defer { bridge.close() }

        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("tv_swift_world_router_\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        let z: UInt8 = 10
        let xInterior: UInt32 = 618
        let yInterior: UInt32 = 320
        let xBorder: UInt32 = 619
        let yBorder: UInt32 = 320

        let iBox = Self.tileToLonLatBBox(z: z, x: xInterior, y: yInterior)
        let bBox = Self.tileToLonLatBBox(z: z, x: xBorder, y: yBorder)
        let midLon = 0.5 * (bBox.minLon + bBox.maxLon)

        let mvtInterior = Self.encodeSingleLayerMvt(layerName: "building", featureId: 501, props: ["height": "22"])
        let mvtBorderA = Self.encodeSingleLayerMvt(layerName: "transportation", featureId: 1001, props: ["class": "cycleway"])
        let mvtBorderB = Self.encodeSingleLayerMvt(layerName: "transportation", featureId: 1002, props: ["surface": "gravel"])

        let packAURL = tmpDir.appendingPathComponent("ru-mow-moscow.pmtiles")
        let packBURL = tmpDir.appendingPathComponent("ru-mos-region.pmtiles")
        try Self.writeSyntheticPmTiles(
            to: packAURL,
            tiles: [
                (Self.zxyToTileId(z: z, x: xInterior, y: yInterior), mvtInterior),
                (Self.zxyToTileId(z: z, x: xBorder, y: yBorder), mvtBorderA),
            ],
            gzipStored: true
        )
        try Self.writeSyntheticPmTiles(
            to: packBURL,
            tiles: [(Self.zxyToTileId(z: z, x: xBorder, y: yBorder), mvtBorderB)],
            gzipStored: false
        )

        let router = try bridge.makeWorldTileRouter(maxOpenFiles: 8)
        XCTAssertEqual(try router.maxOpenFiles(), 8)
        XCTAssertFalse(router.isClosed)

        // 1. Reject invalid paths & NaN bboxes before mutating table
        XCTAssertThrowsError(try router.setPacks([
            NativeWorldPackEntry(packId: "bad", basemapPmtilesPath: "/tmp/../etc/passwd", minLon: 37, minLat: 55, maxLon: 38, maxLat: 56),
        ]))
        XCTAssertThrowsError(try router.setPacks([
            NativeWorldPackEntry(packId: "bad2", basemapPmtilesPath: packAURL.path, minLon: .nan, minLat: 55, maxLon: 38, maxLat: 56),
        ]))
        XCTAssertEqual(try router.generation(), 0)

        // 2. Register 2 clipped packs intersecting at (10, 619, 320)
        let gen1 = try router.setPacks([
            NativeWorldPackEntry(
                packId: "ru-mow-moscow",
                basemapPmtilesPath: packAURL.path,
                minLon: iBox.minLon,
                minLat: iBox.minLat,
                maxLon: midLon,
                maxLat: iBox.maxLat,
                priorityRank: 10,
                isClippedPoly: true
            ),
            NativeWorldPackEntry(
                packId: "ru-mos-region",
                basemapPmtilesPath: packBURL.path,
                minLon: midLon,
                minLat: bBox.minLat,
                maxLon: bBox.maxLon + 0.5,
                maxLat: bBox.maxLat,
                priorityRank: 5,
                isClippedPoly: true
            ),
        ])
        XCTAssertEqual(gen1, 1)
        XCTAssertEqual(try router.generation(), 1)

        // 3. Single-pack interior pass-through (zero-copy gzipped bytes)
        let interior = try router.getTile(z: z, x: xInterior, y: yInterior)
        XCTAssertEqual(interior.status, .ok)
        XCTAssertTrue(interior.isGzipped)
        XCTAssertFalse(interior.wasMerged)
        XCTAssertEqual(interior.sourcePackCount, 1)
        XCTAssertEqual(interior.generation, 1)
        XCTAssertEqual(interior.data, Self.gzipStored(mvtInterior))

        // 4. 2-pack border tile MVT layer merge (0 duplicate layer names!)
        let border = try router.getTile(z: z, x: xBorder, y: yBorder)
        XCTAssertEqual(border.status, .ok)
        XCTAssertFalse(border.isGzipped)
        XCTAssertTrue(border.wasMerged)
        XCTAssertEqual(border.sourcePackCount, 2)
        let mergedData = try XCTUnwrap(border.data)
        XCTAssertEqual(Self.extractMvtLayerNames(mergedData), ["transportation"])

        // 5. Invalid zoom & miss
        XCTAssertEqual(try router.getTile(z: 23, x: 0, y: 0).status, .invalidArg)
        XCTAssertEqual(try router.getTile(z: z, x: 50, y: 50).status, .notFound)

        // 6. 20 simultaneous packs with maxOpenFiles = 8 -> concurrent reads stay strictly <= 8 FDs
        var manyPacks: [NativeWorldPackEntry] = []
        manyPacks.reserveCapacity(20)
        for i in 0..<20 {
            let tx: UInt32 = 420 + UInt32(i)
            let ty: UInt32 = 320
            let box = Self.tileToLonLatBBox(z: z, x: tx, y: ty)
            let url = tmpDir.appendingPathComponent("pack_\(i).pmtiles")
            let tile = Self.encodeSingleLayerMvt(layerName: "place", featureId: UInt64(10 + i), props: ["id": "\(i)"])
            try Self.writeSyntheticPmTiles(to: url, tiles: [(Self.zxyToTileId(z: z, x: tx, y: ty), tile)], gzipStored: (i % 2 == 0))
            manyPacks.append(
                NativeWorldPackEntry(
                    packId: "pack-\(i)",
                    basemapPmtilesPath: url.path,
                    minLon: box.minLon,
                    minLat: box.minLat,
                    maxLon: box.maxLon,
                    maxLat: box.maxLat,
                    priorityRank: 10
                )
            )
        }
        let gen2 = try router.setPacks(manyPacks)
        XCTAssertEqual(gen2, 2)

        let group = DispatchGroup()
        let errLock = NSLock()
        var concurrentError: String?
        for t in 0..<6 {
            group.enter()
            DispatchQueue.global(qos: .userInitiated).async {
                defer { group.leave() }
                for step in 0..<25 {
                    let idx = (t * 5 + step) % 20
                    do {
                        let r = try router.getTile(z: z, x: 420 + UInt32(idx), y: 320)
                        let fds = try router.openFdCount()
                        if r.status != .ok || (r.data?.isEmpty ?? true) || fds > 8 {
                            errLock.lock()
                            concurrentError = "Unexpected tile/FD state: status=\(r.status) fds=\(fds)"
                            errLock.unlock()
                        }
                    } catch {
                        errLock.lock()
                        concurrentError = "Concurrent read threw: \(error)"
                        errLock.unlock()
                    }
                }
            }
        }
        group.wait()
        XCTAssertNil(concurrentError)
        XCTAssertLessThanOrEqual(try router.openFdCount(), 8)

        // Double-close safety
        router.close()
        router.close()
        XCTAssertTrue(router.isClosed)
        XCTAssertThrowsError(try router.getTile(z: z, x: xInterior, y: yInterior))
    }

    // MARK: - Synthetic PMTiles v3 & MVT Helpers

    private static func tileToLonLatBBox(z: UInt8, x: UInt32, y: UInt32) -> (minLon: Double, minLat: Double, maxLon: Double, maxLat: Double) {
        let n = Double(UInt64(1) << UInt64(z))
        let minLon = (Double(x) / n) * 360.0 - 180.0
        let maxLon = (Double(x + 1) / n) * 360.0 - 180.0
        let maxLat = atan(sinh(Double.pi * (1.0 - 2.0 * Double(y) / n))) * 180.0 / Double.pi
        let minLat = atan(sinh(Double.pi * (1.0 - 2.0 * Double(y + 1) / n))) * 180.0 / Double.pi
        return (minLon, minLat, maxLon, maxLat)
    }

    private static func zxyToTileId(z: UInt8, x: UInt32, y: UInt32) -> UInt64 {
        if z == 0 { return 0 }
        let n = UInt64(1) << UInt64(z)
        let base = ((UInt64(1) << UInt64(2 * Int(z))) - 1) / 3
        var tx = UInt64(x)
        var ty = UInt64(y)
        var d: UInt64 = 0
        var s = n >> 1
        while s > 0 {
            let rx: UInt64 = (tx & s) != 0 ? 1 : 0
            let ry: UInt64 = (ty & s) != 0 ? 1 : 0
            d += s * s * ((3 * rx) ^ ry)
            if ry == 0 {
                if rx == 1 {
                    tx = (n - 1) - tx
                    ty = (n - 1) - ty
                }
                swap(&tx, &ty)
            }
            s >>= 1
        }
        return base + d
    }

    private static func appendVarint(_ dst: inout Data, _ value: UInt64) {
        var v = value
        while v >= 0x80 {
            dst.append(UInt8((v & 0x7F) | 0x80))
            v >>= 7
        }
        dst.append(UInt8(v))
    }

    private static func appendLeU16(_ dst: inout Data, _ v: UInt16) {
        dst.append(UInt8(v & 0xFF))
        dst.append(UInt8((v >> 8) & 0xFF))
    }

    private static func appendLeU32(_ dst: inout Data, _ v: UInt32) {
        for shift in stride(from: 0, to: 32, by: 8) {
            dst.append(UInt8((v >> shift) & 0xFF))
        }
    }

    private static func appendLeU64(_ dst: inout Data, _ v: UInt64) {
        for shift in stride(from: 0, to: 64, by: 8) {
            dst.append(UInt8((v >> shift) & 0xFF))
        }
    }

    private static func appendPbBytes(_ dst: inout Data, field: UInt64, payload: Data) {
        appendVarint(&dst, (field << 3) | 2)
        appendVarint(&dst, UInt64(payload.count))
        dst.append(payload)
    }

    private static func crc32(_ data: Data) -> UInt32 {
        var crc: UInt32 = 0xFFFF_FFFF
        for byte in data {
            crc ^= UInt32(byte)
            for _ in 0..<8 {
                crc = (crc >> 1) ^ ((crc & 1) != 0 ? 0xEDB8_8320 : 0)
            }
        }
        return ~crc
    }

    private static func gzipStored(_ raw: Data) -> Data {
        var out = Data([0x1F, 0x8B, 0x08, 0x00, 0, 0, 0, 0, 0x00, 0xFF])
        out.append(0x01)
        let len16 = UInt16(raw.count)
        appendLeU16(&out, len16)
        appendLeU16(&out, ~len16)
        out.append(raw)
        appendLeU32(&out, crc32(raw))
        appendLeU32(&out, UInt32(raw.count))
        return out
    }

    private static func encodeSingleLayerMvt(layerName: String, featureId: UInt64, props: [String: String]) -> Data {
        let sortedProps = props.sorted { $0.key < $1.key }
        var feat = Data()
        appendVarint(&feat, (1 << 3) | 0)
        appendVarint(&feat, featureId)
        var tags = Data()
        for idx in sortedProps.indices {
            appendVarint(&tags, UInt64(idx))
            appendVarint(&tags, UInt64(idx))
        }
        appendPbBytes(&feat, field: 2, payload: tags)
        appendVarint(&feat, (3 << 3) | 0)
        appendVarint(&feat, 2)
        appendPbBytes(&feat, field: 4, payload: Data([0x09, 0x04, 0x04, 0x0A, 0x08, 0x08]))

        var layer = Data()
        appendVarint(&layer, (15 << 3) | 0)
        appendVarint(&layer, 2)
        appendPbBytes(&layer, field: 1, payload: Data(layerName.utf8))
        appendPbBytes(&layer, field: 2, payload: feat)
        for (k, _) in sortedProps {
            appendPbBytes(&layer, field: 3, payload: Data(k.utf8))
        }
        for (_, v) in sortedProps {
            var valPb = Data()
            appendPbBytes(&valPb, field: 1, payload: Data(v.utf8))
            appendPbBytes(&layer, field: 4, payload: valPb)
        }
        appendVarint(&layer, (5 << 3) | 0)
        appendVarint(&layer, 4096)

        var tile = Data()
        appendPbBytes(&tile, field: 3, payload: layer)
        return tile
    }

    private static func writeSyntheticPmTiles(to url: URL, tiles: [(UInt64, Data)], gzipStored useGzip: Bool) throws {
        let sorted = tiles.sorted { $0.0 < $1.0 }
        var blob = Data()
        var offsets: [UInt64] = []
        var lengths: [UInt64] = []
        for (_, rawMvt) in sorted {
            let stored = useGzip ? gzipStored(rawMvt) : rawMvt
            offsets.append(UInt64(blob.count))
            lengths.append(UInt64(stored.count))
            blob.append(stored)
        }

        var rawDir = Data()
        appendVarint(&rawDir, UInt64(sorted.count))
        var lastId: UInt64 = 0
        for (tid, _) in sorted {
            appendVarint(&rawDir, tid - lastId)
            lastId = tid
        }
        for _ in sorted { appendVarint(&rawDir, 1) }
        for len in lengths { appendVarint(&rawDir, len) }
        for i in sorted.indices {
            if i > 0 && offsets[i] == offsets[i - 1] + lengths[i - 1] {
                appendVarint(&rawDir, 0)
            } else {
                appendVarint(&rawDir, offsets[i] + 1)
            }
        }
        let dirBytes = useGzip ? gzipStored(rawDir) : rawDir

        var file = Data("PMTiles".utf8)
        file.append(3)
        appendLeU64(&file, 127)
        appendLeU64(&file, UInt64(dirBytes.count))
        appendLeU64(&file, 127 + UInt64(dirBytes.count))
        appendLeU64(&file, 0)
        appendLeU64(&file, 127 + UInt64(dirBytes.count))
        appendLeU64(&file, 0)
        appendLeU64(&file, 127 + UInt64(dirBytes.count))
        appendLeU64(&file, UInt64(blob.count))
        appendLeU64(&file, UInt64(sorted.count))
        appendLeU64(&file, UInt64(sorted.count))
        appendLeU64(&file, UInt64(sorted.count))
        file.append(1)
        file.append(useGzip ? 2 : 1)
        file.append(useGzip ? 2 : 1)
        file.append(1)
        file.append(7)
        file.append(14)
        while file.count < 127 { file.append(0) }
        file.append(dirBytes)
        file.append(blob)
        try file.write(to: url, options: .atomic)
    }

    private static func extractMvtLayerNames(_ data: Data) -> [String] {
        var pos = 0
        func readVarint(_ end: Int) -> UInt64 {
            var res: UInt64 = 0
            var shift: UInt64 = 0
            while pos < end {
                let b = UInt64(data[pos])
                pos += 1
                res |= (b & 0x7F) << shift
                if (b & 0x80) == 0 { return res }
                shift += 7
            }
            return res
        }

        var names: [String] = []
        while pos < data.count {
            _ = readVarint(data.count)
            let llen = Int(readVarint(data.count))
            let lEnd = pos + llen
            while pos < lEnd {
                let ltag = readVarint(lEnd)
                let lfn = ltag >> 3
                let lwt = ltag & 7
                if lwt == 0 {
                    _ = readVarint(lEnd)
                } else if lwt == 2 {
                    let blen = Int(readVarint(lEnd))
                    if lfn == 1, let s = String(data: data[pos..<(pos + blen)], encoding: .utf8) {
                        names.append(s)
                    }
                    pos += blen
                } else {
                    break
                }
            }
        }
        return names
    }
}
