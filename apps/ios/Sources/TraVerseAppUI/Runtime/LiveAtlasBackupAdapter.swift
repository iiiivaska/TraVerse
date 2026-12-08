import Foundation
import ZIPFoundation

public struct LiveAtlasBackupAdapter: TraVerseAtlasBackupPort {
    private let storage: any AtlasRideStorage

    public init(storage: any AtlasRideStorage) { self.storage = storage }

    public func exportAtlasZip(mainSqliteURL: URL, destinationDirectoryURL: URL) async throws -> AtlasBackupExportResult {
        try AtlasBackupPreconditionValidator.assertNotHealthKitPath(mainSqliteURL)
        try AtlasBackupPreconditionValidator.assertNotHealthKitPath(destinationDirectoryURL)
        let entries = try await storage.exportAtlasEntries(from: mainSqliteURL)
        try FileManager.default.createDirectory(at: destinationDirectoryURL, withIntermediateDirectories: true)
        let archiveURL = destinationDirectoryURL.appendingPathComponent("atlas-" + UUID().uuidString + ".zip")
        let temporary = destinationDirectoryURL.appendingPathComponent("." + archiveURL.lastPathComponent)
        defer { try? FileManager.default.removeItem(at: temporary) }
        let archive = try Archive(url: temporary, accessMode: .create)
        for (name, json) in entries.sorted(by: { $0.key < $1.key }) {
            let bytes = Data(json.utf8)
            try archive.addEntry(with: name, type: .file, uncompressedSize: Int64(bytes.count)) { offset, count in
                bytes.subdata(in: Int(offset)..<(Int(offset) + count))
            }
        }
        let (sha, count) = try AtlasBackupPreconditionValidator.validateZipArchiveForRestore(at: temporary, mainSqliteURL: mainSqliteURL)
        let sidecar = archiveURL.appendingPathExtension("sha256")
        try Data(sha.utf8).write(to: sidecar, options: .atomic)
        do { try FileManager.default.moveItem(at: temporary, to: archiveURL) }
        catch { try? FileManager.default.removeItem(at: sidecar); throw error }
        return AtlasBackupExportResult(archiveURL: archiveURL, sha256Hex: sha, byteCount: count)
    }

    public func restoreAtlasZip(archiveURL: URL, mainSqliteURL: URL) async throws -> AtlasBackupRestoreResult {
        let input = try AtlasBackupPreconditionValidator.verifiedArchive(at: archiveURL, mainSqliteURL: mainSqliteURL)
        let archive = try Archive(data: input.payload, accessMode: .read)
        var entries: [String: String] = [:]
        var total = 0
        for entry in archive {
            guard entries.count < 256, entry.type == .file, entries[entry.path] == nil,
                  entry.path.hasSuffix(".json"), entry.uncompressedSize <= 64 * 1024 * 1024 else { throw CocoaError(.fileReadCorruptFile) }
            total += Int(entry.uncompressedSize)
            guard total <= AtlasBackupPreconditionValidator.maxArchiveBytes else { throw CocoaError(.fileReadTooLarge) }
            var json = Data()
            let crc = try archive.extract(entry) { chunk in
                guard json.count + chunk.count <= entry.uncompressedSize else { throw CocoaError(.fileReadCorruptFile) }
                json.append(chunk)
            }
            guard json.count == entry.uncompressedSize, crc == entry.checksum,
                  let string = String(data: json, encoding: .utf8) else { throw CocoaError(.fileReadCorruptFile) }
            entries[entry.path] = string
        }
        let restored = try await storage.restoreAtlasEntries(entries, into: mainSqliteURL)
        return AtlasBackupRestoreResult(sha256Hex: input.sha256Hex, byteCount: input.payload.count, restoredRideCount: restored, sidecarVerified: input.sidecarVerified)
    }
}
