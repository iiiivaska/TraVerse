import Compression
import CryptoKit
import Foundation

enum Issue381ReleaseFixtures {
    private static func decode(_ text: String) throws -> Data {
        guard let data = Data(base64Encoded: text) else { throw CocoaError(.fileReadCorruptFile) }
        return data
    }

    private static func digest(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    private static func artifact(_ filename: String, _ bytes: Data) -> [String: Any] {
        ["filename": filename, "bytes": bytes.count, "sha256": digest(bytes)]
    }

    static func write(packID: String, catalogs: URL, transport: URL) throws {
        // PMTiles v3 with one empty vector layer and a deflated USTAR with three synthetic TVTILEv1 members.
        let map = try decode(
            "UE1UaWxlcwN/AAAAAAAAABkAAAAAAAAAmAAAAAAAAABDAAAAAAAAANsAAAAAAAAAAAAAAAAAAADbAAAAAAAAABAAAAAAAAAAAQAA" +
            "AAAAAAABAAAAAAAAAAEAAAAAAAAAAQIBAQAAwAtaFmDGOiFgMYAWAOxgIQCQHm0WMNlNIR+LCAAAAAAAAhNjZGAUYAQAXZZFxwUA" +
            "AAAfiwgAAAAAAAITq1YqS00uyS+Kz0msTC0qVrKKrlbKTFGyUipJLS7JTSxQ0lFKy0zNSQHKVNfWxtYCAOD7i3swAAAAGg4KB3Rl" +
            "c3RtYXAogCB4Ag==")
        let compressed = try decode(
            "7dU9DsIwDIZhH4UT4M+O29ADMFRirLp3omPF3/mJOqGOSEFI/Z7FkZdMbwIFknoXx+sySx0o2oh1FtsJ2Md53eewJAfIDzzvj+lW" +
            "rpR9Gsahv5xfJrRLpmhcw/K/9d+wf/ZPtXn5/6GngKYOld6AL/rP7uyf/RMRUS1v")
        var bytes = [UInt8](repeating: 0, count: 4096)
        let size = compression_decode_buffer(&bytes, 4096, Array(compressed), compressed.count, nil, COMPRESSION_ZLIB)
        guard size == 4096 else { throw CocoaError(.fileReadCorruptFile) }
        let tar = Data(bytes)
        let tileHash = digest(Data("TVTILEv1".utf8))
        let epoch = "synthetic-381"
        let bbox = ["min_lat": 55.75, "max_lat": 56.0, "min_lon": 37.5, "max_lon": 37.75]

        func pack(_ version: String, count: Int, denominator: String, crc: String,
                  rawHash: String, index: String) throws -> [String: Any] {
            let hex = try decode(index)
            let path = "packs/\(packID)/\(version)"
            let directory = transport.appendingPathComponent("\(version)/\(path)")
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try map.write(to: directory.appendingPathComponent("basemap.pmtiles"))
            try tar.write(to: directory.appendingPathComponent("routing.tar"))
            try hex.write(to: directory.appendingPathComponent("hex_index.bin.zst"))

            var hexInfo = artifact("hex_index.bin.zst", hex)
            hexInfo["hex_count"] = count
            hexInfo["compression_codec"] = "zstd"
            hexInfo["h3_resolution"] = 10
            hexInfo["format_version"] = 1
            hexInfo["payload_crc32"] = crc
            hexInfo["uncompressed_bytes"] = 24 + count * 12
            hexInfo["uncompressed_sha256"] = rawHash
            var mapInfo = artifact("basemap.pmtiles", map)
            mapInfo["min_zoom"] = 0
            mapInfo["max_zoom"] = 0
            let manifest: [String: Any] = [
                "schema_version": 1, "pack_id": packID, "pack_version": version, "graph_epoch_id": epoch,
                "epoch_fingerprint_sha256": digest(tar), "graph_lua_sha256": digest(Data("synthetic".utf8)),
                "osm_timestamp": "2026-12-12T00:00:00Z", "valhalla_version": "3.9.3",
                "valhalla_graph_schema_version": "3.9", "min_compatible_abi_version": 1,
                "h3_library_version": "4.5.1", "hex_denominator_version": denominator, "bbox": bbox,
                "owned_l2_tile_ids": [840390], "ancestor_l0_l1_tile_ids": ["0/003/294", "1/052/417"],
                "ancestor_sha256": ["0/003/294.gph": tileHash, "1/052/417.gph": tileHash],
                "tiles_by_level": ["0": 1, "1": 1, "2": 1],
                "artifacts": ["basemap_pmtiles": mapInfo, "routing_tar": artifact("routing.tar", tar),
                              "hex_index_bin_zst": hexInfo]
            ]
            let data = try JSONSerialization.data(withJSONObject: manifest, options: [.sortedKeys, .withoutEscapingSlashes])
            try data.write(to: directory.appendingPathComponent("manifest.json"))
            return [
                "pack_id": packID, "display_name": "Москва", "bbox": bbox, "epoch": epoch, "hex_count": count,
                "total_bytes": data.count + map.count + tar.count + hex.count,
                "manifest_path": "\(path)/manifest.json", "manifest_sha256": digest(data)
            ]
        }

        // Zstd TVHX v1 from pack_hex_index. A and B intersect the same two of the three seedRide cells.
        let a = try pack("A", count: 4, denominator: "981319962", crc: "bbc90c3e",
                         rawHash: "a1dec236b3251cc4f714f5be7a358244352199e61973138ad979fa8a2f534d3c",
                         index: "KLUv/SRItQEAtAJUVkhYAQAKAQQAAAB4AHgA4C4AAD4Mybv/f8CrpxqhCHgAAQH//3/D/9GrAwCADLCxb5Qnj4CkGA==")
        let b = try pack("B", count: 6, denominator: "1516162061", crc: "6cf7cbfb",
                         rawHash: "b6b4dd4ca66edcfe495d3fd6ebd3c05fa82ead25d6e65d4f64210f4fbdb1e5da",
                         index: "KLUv/SRg7QEA5AJUVkhYAQAKAQYAAAB4AHgA4C4AAPvL92z/f8CrpxqhCHgAAQH//3/B/3/D/9GrBQCADLARGAZ2841CBm0Caxc=")

        func catalog(_ label: String, _ pack: [String: Any], sequence: Int? = nil, rollback: Int? = nil) throws {
            var entry = pack
            if let sequence { entry["release_seq"] = sequence }
            if let rollback { entry["rollback_from_seq"] = rollback }
            let payload: [String: Any] = ["schema_version": 1, "generated_at": "2027-01-01T00:00:00Z", "packs": [entry]]
            let data = try JSONSerialization.data(withJSONObject: payload, options: [.sortedKeys, .prettyPrinted, .withoutEscapingSlashes])
            // The wire tests mutate exact numeric tokens in the publisher's JSON spacing.
            let wire = String(decoding: data, as: UTF8.self).replacingOccurrences(of: "\" : ", with: "\": ")
            let folder = label == "legacy-B" ? transport.appendingPathComponent("B") : catalogs.appendingPathComponent(label)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try Data(wire.utf8).write(to: folder.appendingPathComponent("catalog.json"))
        }
        try catalog("legacy", a)
        try catalog("legacy-B", b)
        for label in ["A10", "A10-retry", "stale-A10"] { try catalog(label, a, sequence: 10) }
        try catalog("B11", b, sequence: 11)
        try catalog("conflict-11", a, sequence: 11)
        try catalog("A12", a, sequence: 12, rollback: 11)
    }
}
